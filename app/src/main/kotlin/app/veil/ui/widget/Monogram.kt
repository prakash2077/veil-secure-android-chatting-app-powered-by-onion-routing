package app.veil.ui.widget

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.veil.ui.art.ArtworkView
import app.veil.ui.art.CrewPortrait
import app.veil.ui.art.GogglePortrait
import app.veil.ui.art.MaskPortrait
import app.veil.ui.art.UnknownPortrait

enum class PortraitKind { Person, Group, Unverified }

/**
 * Illustrated avatar. A person keeps the same mask for as long as they keep their name; groups and
 * unverified contacts have their own drawing. Decorative, because the name is always beside it.
 */
@Composable
fun Portrait(
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    kind: PortraitKind = PortraitKind.Person
) {
    val art = when (kind) {
        PortraitKind.Group -> CrewPortrait
        PortraitKind.Unverified -> UnknownPortrait
        PortraitKind.Person -> if (name.trim().hashCode() % 2 == 0) MaskPortrait else GogglePortrait
    }
    ArtworkView(
        art,
        modifier.size(size).clip(CutCornerShape(topStart = size / 6, bottomEnd = size / 6))
    )
}
