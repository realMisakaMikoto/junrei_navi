package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.home.withExpandedVenues
import cn.anitabi.navigator.ui.design.ChipRow
import cn.anitabi.navigator.ui.design.EmptyNote
import cn.anitabi.navigator.ui.design.ListRow
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.NoticeAction
import cn.anitabi.navigator.ui.design.PlainChip
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.bleed
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.home.BANGUMI_TITLE_KEY
import cn.anitabi.navigator.ui.home.SearchGroup
import cn.anitabi.navigator.ui.home.SearchPage
import cn.anitabi.navigator.ui.home.SearchRetry
import cn.anitabi.navigator.ui.home.SearchRow
import cn.anitabi.navigator.ui.home.searchResultPage
import cn.anitabi.navigator.ui.home.searchStartPage
import cn.anitabi.navigator.ui.home.workLine
import cn.anitabi.navigator.ui.journal.LocalBook
import cn.anitabi.navigator.ui.journal.OriginChooser
import cn.anitabi.navigator.ui.journal.suggestOuting
import cn.anitabi.navigator.ui.search.BangumiSearch
import cn.anitabi.navigator.ui.search.BangumiStatus
import kotlinx.coroutines.delay

/** The first answer that takes longer than this is said to be on its way. To find nothing takes most of it. */
private const val OVERDUE_MILLIS = 1_000L

/** How far an action in words reaches left, so its words start on the card's edge line like the titles. */
private val ACTION_BLEED = Space.m

internal fun searchLayer(ctx: LayerContext) = LayerSlots(
    header = { SearchHeader(ctx) },
    body = { SearchBody(ctx) },
)

@Composable
private fun SearchHeader(ctx: LayerContext) {
    val selection = ctx.ui.selection
    Row(Modifier.fillMaxWidth().padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        SearchField(selection.searchOpening, selection.query, ctx.actions.onQuery, Modifier.weight(1f))
        Spacer(Modifier.width(Space.xs))
        TextAction(CommonCopy.CANCEL, ctx.actions.onBack)
    }
}

@Composable
private fun SearchBody(ctx: LayerContext) {
    val d = ctx.discovery
    val actions = ctx.actions
    val keyboard = LocalSoftwareKeyboardController.current
    // A group is kept together with the text it was found for, so the results of another text start short again.
    var shownInFull by rememberSaveable { mutableStateOf(listOf<String>()) }
    val page = rememberSearchPage(ctx, shownInFull)
    var venues by rememberSaveable(page.query) { mutableStateOf(emptyList<String>()) }
    val rows = remember(page.rows, venues, ctx.subjects) { page.rows.withExpandedVenues(venues, ctx.subjects) }
    val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, actions.onPanelPresentation)
    StartAtTheTop(page.query, listState)
    val book = LocalBook.current
    val term = ctx.ui.selection.query.trim()
    val canFindAddress = book != null && term.isNotEmpty()
    var findingAddress by rememberSaveable { mutableStateOf(false) }
    if (findingAddress && book != null) {
        OriginChooser(book, book.here ?: book.at, initialQuery = term, dismiss = { findingAddress = false }) { site ->
            findingAddress = false
            book.suggestOuting(origin = site)
        }
    }
    ShowBangumiAnswer(ctx.ui.selection.bangumi, rows, listState, canFindAddress)
    // Whoever moves the list is done typing, and the keyboard covers half of it.
    LaunchedEffect(listState, keyboard) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) keyboard?.hide() }
    }
    val askBangumi = {
        keyboard?.hide()
        actions.onSearchBangumi()
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST),
            state = listState,
            contentPadding = PaddingValues(bottom = Space.l),
        ) {
            if (canFindAddress) item(key = "address") {
                TextAction("搜索地址或店名，从这里出发", {
                    keyboard?.hide()
                    findingAddress = true
                }, Modifier.fillMaxWidth().testTag("home_search_address"))
            }
            items(rows, key = { it.key }, contentType = { it::class }) { row ->
                val expanded = row.key in venues
                SearchRowItem(row, ctx, askBangumi, expanded, {
                    venues = if (expanded) venues - row.key else venues + row.key
                }, onShowAll = { shownInFull = shownInFull + it.keyFor(page.query) })
            }
        }
        // It lies over the list, which would hide it from a screen reader otherwise.
        Announcement(page.spoken)
    }
}

/** The page for what is typed; it is made anew only when something on it has changed. */
@Composable
internal fun rememberSearchPage(ctx: LayerContext, shownInFull: List<String>): SearchPage {
    val d = ctx.discovery
    val found = ctx.ui.search
    val bangumi = ctx.ui.selection.bangumi
    val typed = ctx.ui.selection.query.trim()
    val overdue = isOverdue(isWaiting = typed.isNotEmpty() && found.query.isEmpty())
    return remember(typed, d.data, d.areas, d.listMode, d.recentSubjectIds, ctx.subjects, found, bangumi, shownInFull, overdue) {
        if (typed.isEmpty()) return@remember searchStartPage(d, ctx.subjects)
        val unfolded = SearchGroup.entries.filterTo(HashSet()) { it.keyFor(found.query) in shownInFull }
        searchResultPage(typed, d, found, bangumi, ctx.subjects, unfolded, overdue)
    }
}

/** Names a group of the results for [query], and not that of any other text. */
internal fun SearchGroup.keyFor(query: String): String = "$name:$query"

/** Whether someone has been waiting for so long that it is time to say that an answer is coming. */
@Composable
private fun isOverdue(isWaiting: Boolean): Boolean {
    var overdue by remember(isWaiting) { mutableStateOf(false) }
    LaunchedEffect(isWaiting) {
        if (!isWaiting) return@LaunchedEffect
        delay(OVERDUE_MILLIS)
        overdue = true
    }
    return overdue
}

/** Results for another text are read from the first one on; those of the same text stay where they were left. */
@Composable
internal fun StartAtTheTop(query: String, list: LazyListState) {
    var shown by remember { mutableStateOf(query) }
    SideEffect {
        if (shown == query) return@SideEffect
        shown = query
        list.requestScrollToItem(0)
    }
}

/**
 * Bangumi's works come below everything else, where whoever asked for them would not see them. So
 * the list goes to their title when they arrive, unless it was moved away from there meanwhile.
 */
@Composable
private fun ShowBangumiAnswer(bangumi: BangumiSearch?, rows: List<SearchRow>, list: LazyListState, hasAddress: Boolean) {
    var isAwaited by remember { mutableStateOf(false) }
    LaunchedEffect(bangumi) {
        val hasAnswer = isAwaited && bangumi?.status != BangumiStatus.ASKING
        isAwaited = bangumi?.status == BangumiStatus.ASKING
        val title = rows.indexOfFirst { it.key == BANGUMI_TITLE_KEY }
        val isInView = list.layoutInfo.visibleItemsInfo.any { it.key == BANGUMI_TITLE_KEY }
        if (hasAnswer && isInView && title >= 0) list.animateScrollToItem(if (hasAddress) title + 1 else title)
    }
}

/** Tells a screen reader [text] when it changes. Nothing is drawn, but what has no size at all is not read. */
@Composable
private fun Announcement(text: String) {
    Box(
        Modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            if (text.isNotEmpty()) contentDescription = text
        },
    )
}

/** One row of the page, drawn as the other cards draw it. */
@Composable
private fun LazyItemScope.SearchRowItem(
    row: SearchRow, ctx: LayerContext, askBangumi: () -> Unit, expanded: Boolean,
    toggleVenue: () -> Unit, onShowAll: (SearchGroup) -> Unit,
) {
    val actions = ctx.actions
    when (row) {
        is SearchRow.Title -> SectionTitle(row.text, rowMotion())
        is SearchRow.Note -> {
            val retry = when (row.retry) {
                SearchRetry.PLACES -> actions.onRefresh
                SearchRetry.BANGUMI -> askBangumi
                null -> null
            }
            if (retry == null) Notice(row.text, rowMotion(), row.warning)
            else NoticeAction(row.text, CommonCopy.RETRY, retry, rowMotion(), row.warning)
        }
        is SearchRow.NotFound -> EmptyNote(row.text, rowMotion())
        is SearchRow.Work -> WorkRow(row.subject, workLine(row.subject, row.subject.id in ctx.discovery.data.snapshot?.currentSubjectIds.orEmpty()), rowMotion()) { actions.onSubject(row.subject.id) }
        is SearchRow.City -> ListRow(
            row.city.name, { actions.onCity(row.city) }, rowMotion(), subtitle = CommonCopy.works(row.city.workCount),
        )
        is SearchRow.CityChips -> ChipRow(rowMotion()) {
            row.cities.forEach { city -> PlainChip(city.name, { actions.onCity(city.toDiscoveryCity()) }, count = city.workCount) }
        }
        is SearchRow.Place -> {
            if (row.frames.size < 2) PlaceRow(row, ctx, rowMotion())
            else {
                val point = row.point
                val area = ctx.discovery.areas?.byId?.get(point.id)
                val stable = cn.anitabi.navigator.ui.design.hasSettledOn(expanded)
                ListRow(point.displayName, { if (stable) toggleVenue() }, rowMotion(),
                    subtitle = listOfNotNull(area, "${row.frames.size} 个镜头", if (expanded) "收起" else "展开查看").joinToString(" · "),
                    leading = { Thumb(point.imageUrl) })
            }
        }
        is SearchRow.More -> TextAction(row.text, { onShowAll(row.group) }, rowMotion().bleed(ACTION_BLEED))
        is SearchRow.AskBangumi -> ListRow(
            title = row.text,
            onClick = askBangumi,
            leading = { Icon(Icons.Rounded.Search, contentDescription = null, tint = LocalAppColors.current.inkMuted) },
            modifier = rowMotion().padding(top = Space.s).testTag(TestTags.BANGUMI_SEARCH),
        )
        is SearchRow.BangumiWork -> WorkRow(
            row.anime.nameCn ?: row.anime.name, row.subtitle, row.anime.imageUrl, { actions.onBangumiWork(row.anime) }, rowMotion(),
        )
    }
}

@Composable
private fun PlaceRow(row: SearchRow.Place, ctx: LayerContext, modifier: Modifier) {
    val point = row.point
    SpotRow(
        id = point.id,
        title = point.displayName,
        subtitle = listOfNotNull(row.subtitle, ctx.discovery.areas?.byId?.get(point.id)).joinToString(" · ").ifBlank { null },
        imageUrl = point.imageUrl,
        selected = point.id in ctx.selectedIds,
        color = workColor(ctx.subjects[point.subjectId]?.color, point.subjectId),
        onOpen = { ctx.actions.onPoint(point.id, false) },
        onToggle = { ctx.actions.onTogglePoint(point) },
        modifier = modifier,
    )
}
