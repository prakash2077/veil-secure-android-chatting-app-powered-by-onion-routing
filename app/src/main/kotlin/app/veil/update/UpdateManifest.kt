package app.veil.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What a release says about its APK. It is not trusted for authenticity — the APK's signing
 * certificate is — only to decide whether a download is worth starting and arrived intact.
 */
@Serializable
data class UpdateManifest(
    val versionCode: Long,
    val versionName: String,
    val apk: String,
    val size: Long,
    val sha256: String
) {
    companion object {
        const val MAX_APK_BYTES = 400L * 1024 * 1024
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): UpdateManifest = json.decodeFromString(serializer(), text.removePrefix("\uFEFF")).also {
            require(it.versionCode > 0)
            require(Regex("[0-9A-Za-z.+-]{1,32}").matches(it.versionName))
            // A bare file name from the same release: the manifest cannot point anywhere else.
            require(Regex("[0-9A-Za-z][0-9A-Za-z._-]{0,100}\\.apk").matches(it.apk))
            require(it.size in 1..MAX_APK_BYTES)
            require(Regex("[0-9a-f]{64}").matches(it.sha256))
        }
    }
}
