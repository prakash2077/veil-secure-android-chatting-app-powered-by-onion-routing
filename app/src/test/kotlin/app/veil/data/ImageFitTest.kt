package app.veil.data

import app.veil.protocol.Limits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageFitTest {
    @Test
    fun `an image inside the limits is untouched`() {
        assertEquals(1_920 to 1_080, ImageFit.within(1_920, 1_080))
    }

    @Test
    fun `camera photos and panoramas are shrunk under both limits`() {
        listOf(4_000 to 3_000, 8_160 to 6_120, 3_000 to 4_000, 20_000 to 1_000).forEach { (w, h) ->
            val (width, height) = ImageFit.within(w, h)
            assertTrue(width.toLong() * height <= Limits.MAX_IMAGE_PIXELS)
            assertTrue(width <= Limits.MAX_IMAGE_DIMENSION && height <= Limits.MAX_IMAGE_DIMENSION)
            assertEquals(w.toDouble() / h, width.toDouble() / height, 0.01 * w / h)
        }
    }
}
