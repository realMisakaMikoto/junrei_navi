package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.isLargeText

/**
 * The header of a layer with one [action] in words. In large text the action goes down to the
 * subtitle's line, because beside the title it takes the room the title needs.
 */
@Composable
internal fun ActionHeader(
    title: String,
    onClose: () -> Unit,
    subtitle: String? = null,
    color: Color? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val isBelow = action != null && isLargeText()
    Column {
        SheetHeader(
            title = title,
            subtitle = subtitle.takeUnless { isBelow },
            closeLabel = CommonCopy.CLOSE,
            onClose = onClose,
            color = color,
            actions = { if (!isBelow) action?.invoke() },
        )
        if (isBelow) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (subtitle != null) {
                        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = LocalAppColors.current.inkMuted)
                    }
                }
                action()
            }
        }
    }
}
