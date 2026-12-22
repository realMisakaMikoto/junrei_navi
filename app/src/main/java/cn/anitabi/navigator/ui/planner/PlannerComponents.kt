package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.theme.NumericTextStyle

/** One number of a short row of numbers, with the word for it underneath. */
@Composable
internal fun SummaryValue(value: String, label: String, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    Column(modifier) {
        Text(value, color = c.ink, style = MaterialTheme.typography.titleMedium.merge(NumericTextStyle), maxLines = 2)
        Text(label, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
    }
}
