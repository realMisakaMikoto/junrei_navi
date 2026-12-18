package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.SearchCopy
import cn.anitabi.navigator.ui.design.EmptyNote
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.ListRow
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.home.recentWorks

internal fun searchLayer(ctx: LayerContext) = LayerSlots(
    header = { SearchHeader(ctx) },
    body = { SearchBody(ctx) },
)

@Composable
private fun SearchHeader(ctx: LayerContext) {
    val c = LocalAppColors.current
    val query = ctx.ui.selection.query
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // Focus once when search opens; coming back from a result keeps the keyboard closed.
    var focused by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!focused) {
            focused = true
            runCatching { focus.requestFocus() }
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = query,
            onValueChange = ctx.actions.onQuery,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.ink),
            cursorBrush = SolidColor(c.ink),
            // The keyboard key only closes the keyboard; Bangumi is asked only from its own row.
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            modifier = Modifier.weight(1f).focusRequester(focus).testTag(TestTags.SEARCH_FIELD),
            decorationBox = { field ->
                Row(
                    Modifier.clip(Shapes.pill).background(c.surfaceMuted).heightIn(min = Size.touch).padding(start = Space.l, end = Space.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = c.inkMuted, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(Space.s))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Text(HomeCopy.SEARCH_HINT, style = MaterialTheme.typography.bodyLarge, color = c.inkMuted, maxLines = 1)
                        field()
                    }
                    if (query.isNotEmpty()) IconAction(Icons.Rounded.Close, CommonCopy.CLOSE, { ctx.actions.onQuery("") })
                }
            },
        )
        Spacer(Modifier.width(Space.xs))
        TextAction(CommonCopy.CANCEL, ctx.actions.onBack)
    }
}

@Composable
private fun SearchBody(ctx: LayerContext) {
    val d = ctx.discovery
    val actions = ctx.actions
    val selection = ctx.ui.selection
    val query = selection.query.trim()
    val results = ctx.ui.search
    var bangumiAsked by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, actions.onPanelPresentation)
    LazyColumn(Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST), state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
        if (query.isEmpty()) {
            val recent = recentWorks(d.recentSubjectIds, ctx.subjects)
            if (recent.isNotEmpty()) {
                item(key = "recent-title") { SectionTitle(HomeCopy.RECENT, rowMotion()) }
                items(recent, key = { "recent:" + it.id }) { subject ->
                    WorkRow(subject, CommonCopy.points(subject.pointIds.size), rowMotion()) { actions.onSubject(subject.id) }
                }
            }
            return@LazyColumn
        }
        if (!results.complete) item(key = "partial") { Notice(HomeCopy.PARTIAL, rowMotion()) }
        if (results.subjects.isNotEmpty()) {
            item(key = "works-title") { SectionTitle(SearchCopy.WORKS, rowMotion()) }
            items(results.subjects, key = { "work:" + it.id }) { subject ->
                WorkRow(subject, listOfNotNull(subject.city, CommonCopy.points(subject.pointIds.size)).joinToString(" · "), rowMotion()) {
                    actions.onSubject(subject.id)
                }
            }
        }
        if (results.points.isNotEmpty()) {
            item(key = "points-title") { SectionTitle(SearchCopy.POINTS, rowMotion()) }
            items(results.points, key = { "point:" + it.id }) { point ->
                val subject = ctx.subjects[point.subjectId]
                SpotRow(
                    id = point.id,
                    title = point.displayName,
                    subtitle = subject?.name,
                    imageUrl = point.imageUrl,
                    selected = point.id in ctx.selectedIds,
                    color = workColor(subject?.color, point.subjectId),
                    onOpen = { actions.onPoint(point.id, false) },
                    onToggle = { actions.onTogglePoint(point) },
                    modifier = rowMotion(),
                )
            }
        }
        if (results.cities.isNotEmpty()) {
            item(key = "cities-title") { SectionTitle(SearchCopy.CITIES, rowMotion()) }
            items(results.cities, key = { "city:" + it.name }) { city ->
                ListRow(title = city.name, subtitle = CommonCopy.points(city.pointIds.size), onClick = { actions.onCity(city) }, modifier = rowMotion())
            }
        }
        if (results.subjects.isEmpty() && results.points.isEmpty() && results.cities.isEmpty()) {
            item(key = "empty") { EmptyNote(SearchCopy.empty(query), rowMotion()) }
        }
        item(key = "bangumi") {
            ListRow(
                title = SearchCopy.searchBangumi(query),
                onClick = { bangumiAsked = query; actions.onSearchBangumi() },
                leading = { Icon(Icons.Rounded.Search, contentDescription = null, tint = LocalAppColors.current.inkMuted) },
                modifier = rowMotion().padding(top = Space.s).testTag(TestTags.BANGUMI_SEARCH),
            )
        }
        val asked = bangumiAsked == query
        when {
            asked && selection.isLoading -> item(key = "bangumi-status") { Notice(CommonCopy.LOADING, rowMotion()) }
            asked && selection.errorMessage != null -> item(key = "bangumi-status") { Notice(SearchCopy.BANGUMI_FAILED, rowMotion(), warning = true) }
            asked && selection.bangumiQuery == query -> {
                if (selection.searchResults.isEmpty()) item(key = "bangumi-status") { Notice(SearchCopy.empty(query), rowMotion()) }
                else {
                    item(key = "bangumi-title") { SectionTitle(SearchCopy.BANGUMI_RESULTS, rowMotion()) }
                    items(selection.searchResults, key = { "bangumi:" + it.subjectId }) { anime ->
                        WorkRow(anime.nameCn ?: anime.name, null, anime.imageUrl, { actions.onBangumiWork(anime) }, rowMotion())
                    }
                }
            }
        }
    }
}
