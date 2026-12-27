package cn.anitabi.navigator.ui.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate

/** The arrow of something that folds: it turns half a circle instead of being swapped for another. */
@Composable
internal fun FoldArrow(folded: Boolean) {
    val turn by animateFloatAsState(if (folded) 0f else 180f, Motion.control(), label = "fold")
    Icon(Icons.Rounded.ExpandMore, contentDescription = null, tint = LocalAppColors.current.inkFaint, modifier = Modifier.rotate(turn))
}
