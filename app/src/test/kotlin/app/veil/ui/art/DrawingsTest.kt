package app.veil.ui.art

import androidx.compose.ui.graphics.vector.PathParser
import org.junit.Assert.assertTrue
import org.junit.Test

/** Path data is parsed on first draw, so a malformed drawing would otherwise crash a screen. */
class DrawingsTest {
    @Test
    fun `every drawing has readable path data`() {
        listOf(
            HeroArt, CityMapArt, MaskPortrait, CrewPortrait, GogglePortrait, UnknownPortrait,
            BackdropArt, ScanArt, PairingArt, VaultArt, ScannerArt, RooftopArt, ProfileArt
        ).forEach { art ->
            assertTrue(art.ops.isNotEmpty())
            art.ops.filterIsInstance<Shape>().forEach {
                assertTrue(it.data, PathParser().parsePathString(it.data).toNodes().isNotEmpty())
            }
        }
    }
}
