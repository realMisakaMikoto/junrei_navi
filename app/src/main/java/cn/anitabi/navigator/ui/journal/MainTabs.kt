package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.design.*

/** The map stays in the home destination. The other tabs each keep their own list and filters. */
@Composable
internal fun MainTabs(book: Book, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val pages = book.pages
    Surface(
        modifier = modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = Space.m, vertical = Space.s)
            .testTag("main_tabs"),
        color = c.surface, shape = Shapes.dialog, shadowElevation = 7.dp,
    ) {
        Row(Modifier.selectableGroup().padding(Space.xxs)) {
            @Composable
            fun RowScope.tab(page: Page?, text: String, icon: ImageVector, tag: String) {
                val selected = book.active === page
                val tint = if (selected) c.onInk else c.ink
                Column(
                    Modifier.weight(1f).heightIn(min = Size.touch).clip(Shapes.pill)
                        .then(if (selected) Modifier.background(c.ink) else Modifier)
                        .selectable(selected, role = Role.Tab) {
                            keyboard?.hide()
                            focus.clearFocus(force = true)
                            book.switchTo(page)
                        }.testTag(tag).padding(vertical = Space.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(icon, null, Modifier.size(26.dp), tint = tint)
                    Text(text, style = MaterialTheme.typography.labelLarge, color = tint)
                }
            }
            tab(null, "地图", Icons.Rounded.Map, "home_map")
            tab(pages.favorites, "收藏", Icons.Rounded.FavoriteBorder, "home_favorites")
            tab(pages.plans, "行程", Icons.Rounded.Route, "journal_plans")
            tab(pages.library, "手帳", Icons.Rounded.AutoStories, "home_journal")
        }
    }
}
