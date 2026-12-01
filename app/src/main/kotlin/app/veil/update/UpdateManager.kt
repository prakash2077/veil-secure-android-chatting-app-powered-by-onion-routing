package app.veil.update

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import app.veil.BuildConfig
import app.veil.MainActivity
import app.veil.R
import app.veil.data.SettingsStore
import app.veil.log.VeilLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Downloading(val versionName: String, val progress: Float) : UpdateState
    /** Downloaded and verified; waiting for a good moment, a permission, or the user. */
    data class Ready(val versionName: String) : UpdateState
    data class Installing(val versionName: String) : UpdateState
    data class Failed(val reason: String) : UpdateState
}

/**
 * Finds, downloads and installs new releases of this app. All traffic goes through Tor, and an APK
 * is installed only if it is signed with the same certificate as the running app and is newer.
 */
class UpdateManager(
    private val application: Application,
    private val settings: SettingsStore,
    socksPort: () -> Int,
    private val torReady: () -> Boolean,
    private val busy: () -> Boolean
) {
    private val https = TorHttps(socksPort)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val directory = File(application.cacheDir, "update")
    private val working = Mutex()
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = mutableState.asStateFlow()

    @Volatile private var ready: Pair<UpdateManifest, File>? = null
    /** The system's confirmation screen, when it insists on asking. */
    @Volatile private var confirmation: Intent? = null
    @Volatile private var visibleActivities = 0
    /** Set once an automatic attempt needed the user, so it is not repeated every minute. */
    @Volatile private var waitingForUser = false

    init {
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { visibleActivities++ }
            override fun onActivityStopped(activity: Activity) { visibleActivities-- }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    val canInstall: Boolean get() = application.packageManager.canRequestPackageInstalls()

    /** The system screen where the user lets Veil install its own updates. */
    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${application.packageName}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Runs while the messaging service does; cancelled with it. */
    suspend fun run() {
        while (true) {
            delay(TICK_MILLIS)
            if (!settings.autoUpdate) continue
            val due = System.currentTimeMillis() - settings.lastUpdateCheck >= CHECK_INTERVAL_MILLIS
            if (torReady() && due && ready == null) check()
            // Installing restarts the app, so never do it under the user or during a transfer.
            if (ready != null && canInstall && !waitingForUser && visibleActivities == 0 && !busy()) install()
        }
    }

    fun checkNow() {
        scope.launch { check() }
    }

    fun installNow() {
        waitingForUser = false
        val pending = confirmation
        if (pending != null) {
            confirmation = null
            runCatching { application.startActivity(pending.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { fail("Could not open the installer", it) }
        } else {
            scope.launch { install() }
        }
    }

    private fun check() {
        if (!working.tryLock()) return
        try {
            if (!torReady()) throw IOException("Connect to Tor to check for updates")
            mutableState.value = UpdateState.Checking
            val manifest = fetchManifest()
            settings.lastUpdateCheck = System.currentTimeMillis()
            if (manifest == null || manifest.versionCode <= BuildConfig.VERSION_CODE) {
                ready = null
                directory.deleteRecursively()
                mutableState.value = UpdateState.UpToDate
                VeilLog.i(VeilLog.UPDATE, "no newer release")
                return
            }
            VeilLog.i(VeilLog.UPDATE, "release ${manifest.versionName} (${manifest.versionCode}) is available")
            val file = download(manifest)
            verify(file, manifest)
            ready = manifest to file
            waitingForUser = false
            mutableState.value = UpdateState.Ready(manifest.versionName)
            if (!canInstall) notifyReady(manifest.versionName)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            fail(error.message ?: "Update check failed", error)
        } finally {
            working.unlock()
        }
    }

    /** Null when the project has not published a release with a manifest yet. */
    private fun fetchManifest(): UpdateManifest? =
        https.get(releaseUrl("update-${BuildConfig.BUILD_TYPE}.json")) { response ->
            when (response.status) {
                404 -> null
                200 -> {
                    val body = ByteArrayOutputStream()
                    response.copyTo(body, MAX_MANIFEST_BYTES)
                    UpdateManifest.parse(body.toString(Charsets.UTF_8.name()))
                }
                else -> throw IOException("Update server answered ${response.status}")
            }
        }

    /** Resumes a partial file, because a large download over Tor is likely to be interrupted. */
    private fun download(manifest: UpdateManifest): File {
        directory.mkdirs()
        val name = "${manifest.sha256}.apk"
        directory.listFiles()?.filterNot { it.name.startsWith(name) }?.forEach { it.delete() }
        val done = File(directory, name)
        if (done.isFile && done.length() == manifest.size) return done
        val part = File(directory, "$name.part")
        if (part.length() > manifest.size) part.delete()
        mutableState.value = UpdateState.Downloading(manifest.versionName, 0f)
        if (part.length() < manifest.size) {
            val from = part.length()
            https.get(releaseUrl(manifest.apk), rangeFrom = from) { response ->
                val resumed = response.status == 206 &&
                    response.header("content-range")?.startsWith("bytes $from-") == true
                if (response.status != 200 && !resumed) throw IOException("Download answered ${response.status}")
                val start = if (resumed) from else 0L
                var shown = -1
                FileOutputStream(part, resumed).use { output ->
                    response.copyTo(output, manifest.size - start) { copied ->
                        val percent = ((start + copied) * 100 / manifest.size).toInt()
                        if (percent != shown) {
                            shown = percent
                            mutableState.value =
                                UpdateState.Downloading(manifest.versionName, percent / 100f)
                        }
                    }
                    output.fd.sync()
                }
            }
        }
        if (part.length() != manifest.size) throw IOException("Download is incomplete; it will resume")
        if (!part.renameTo(done)) throw IOException("Could not store the download")
        return done
    }

    private fun verify(file: File, manifest: UpdateManifest) {
        fun reject(reason: String): Nothing {
            file.delete()
            throw SecurityException(reason)
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != manifest.sha256) {
            reject("The download is damaged")
        }
        val packages = application.packageManager
        val archive = if (android.os.Build.VERSION.SDK_INT >= 33) {
            packages.getPackageArchiveInfo(
                file.path,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            packages.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
        } ?: reject("The download is not an app package")
        if (archive.packageName != application.packageName) reject("The download is a different app")
        if (archive.longVersionCode != manifest.versionCode || archive.longVersionCode <= BuildConfig.VERSION_CODE) {
            reject("The download is not newer than this app")
        }
        @Suppress("DEPRECATION")
        val installed = packages.getPackageInfo(application.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val expected = signers(installed)
        if (expected.isEmpty() || signers(archive) != expected) reject("The download is signed by someone else")
    }

    private fun signers(info: PackageInfo): Set<String> =
        info.signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()

    private fun install() {
        if (!working.tryLock()) return
        try {
            val (manifest, file) = ready ?: return
            if (!canInstall) {
                waitingForUser = true
                return
            }
            // Checked again: the cache is app-private, but the file may have sat there for days.
            verify(file, manifest)
            val installer = application.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(application.packageName)
                setSize(file.length())
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            try {
                installer.openSession(id).use { session ->
                    session.openWrite("veil.apk", 0, file.length()).use { output ->
                        file.inputStream().use { it.copyTo(output) }
                        session.fsync(output)
                    }
                    val result = PendingIntent.getBroadcast(
                        application, id,
                        Intent(application, InstallReceiver::class.java),
                        // The installer fills in the outcome, so this one has to be mutable.
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    )
                    mutableState.value = UpdateState.Installing(manifest.versionName)
                    VeilLog.i(VeilLog.UPDATE, "installing ${manifest.versionName}")
                    session.commit(result.intentSender)
                }
            } catch (error: Exception) {
                runCatching { installer.abandonSession(id) }
                throw error
            }
        } catch (error: Exception) {
            ready = null
            fail(error.message ?: "Installation failed", error)
        } finally {
            working.unlock()
        }
    }

    internal fun installNeedsUser(intent: Intent) {
        waitingForUser = true
        val name = ready?.first?.versionName.orEmpty()
        mutableState.value = UpdateState.Ready(name)
        if (visibleActivities > 0) {
            runCatching { application.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { confirmation = intent }
        } else {
            confirmation = intent
            notifyReady(name)
        }
    }

    internal fun installFailed(reason: String) {
        waitingForUser = true
        confirmation = null
        // The file stays, so the user can try again without downloading it again.
        mutableState.value = ready?.let { UpdateState.Ready(it.first.versionName) } ?: UpdateState.Failed(reason)
        VeilLog.w(VeilLog.UPDATE, "installation did not complete: $reason")
    }

    private fun fail(reason: String, error: Throwable) {
        VeilLog.w(VeilLog.UPDATE, "update failed: $reason", error)
        mutableState.value = UpdateState.Failed(reason)
    }

    private fun notifyReady(versionName: String) {
        runCatching {
            val manager = application.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT)
            )
            val open = PendingIntent.getActivity(
                application, 2, Intent(application, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            manager.notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(application, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_veil)
                    .setContentTitle("Veil $versionName is ready")
                    .setContentText("Open Veil to install it.")
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build()
            )
        }.onFailure { VeilLog.w(VeilLog.UPDATE, "could not post the update notification", it) }
    }

    private fun releaseUrl(asset: String) =
        "https://github.com/${BuildConfig.UPDATE_REPOSITORY}/releases/latest/download/$asset"

    private companion object {
        const val TICK_MILLIS = 60_000L
        const val CHECK_INTERVAL_MILLIS = 6 * 60 * 60 * 1000L
        const val MAX_MANIFEST_BYTES = 8 * 1024L
        const val CHANNEL = "veil_updates_v1"
        const val NOTIFICATION_ID = 7001
    }
}
