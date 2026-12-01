package app.veil.data

import app.veil.protocol.Limits
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt

/** The size a photo must shrink to before the other phone will accept it. */
object ImageFit {
    fun within(
        width: Int,
        height: Int,
        maxPixels: Long = Limits.MAX_IMAGE_PIXELS,
        maxSide: Int = Limits.MAX_IMAGE_DIMENSION
    ): Pair<Int, Int> {
        require(width > 0 && height > 0) { "Invalid image dimensions" }
        val scale = min(
            1.0,
            min(
                sqrt(maxPixels.toDouble() / (width.toLong() * height)),
                maxSide.toDouble() / maxOf(width, height)
            )
        )
        // Rounded down, so the result can never creep back over a limit.
        return floor(width * scale).toInt().coerceAtLeast(1) to floor(height * scale).toInt().coerceAtLeast(1)
    }
}
