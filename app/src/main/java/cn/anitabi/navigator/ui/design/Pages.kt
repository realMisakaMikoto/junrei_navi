package cn.anitabi.navigator.ui.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private val PAGE_BAR_HEIGHT = 56.dp

/** The top of a full page: only the way back. The page's name is the first thing in what scrolls below. */
@Composable
fun PageBar(backLabel: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().statusBarsPadding().heightIn(min = PAGE_BAR_HEIGHT).padding(horizontal = Space.xs),
        contentAlignment = Alignment.CenterStart,
    ) {
        IconAction(Icons.AutoMirrored.Rounded.ArrowBack, backLabel, onBack)
    }
}

/** The name of a full page, in the largest type the app has. */
@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.headlineLarge,
        color = LocalAppColors.current.ink,
        modifier = modifier.padding(top = Space.xs, bottom = Space.xs).semantics { heading() },
    )
}
