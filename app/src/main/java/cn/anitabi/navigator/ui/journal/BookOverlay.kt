package cn.anitabi.navigator.ui.journal

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.journal.Journal
import cn.anitabi.navigator.ui.design.*

@Composable
internal fun BookOverlay(book: Book, onHome: Boolean = true) {
    val pages = book.pages
    val page = book.active
    val c = LocalAppColors.current
    val saved = rememberSaveableStateHolder()
    val retained = remember { mutableSetOf<String>() }
    val current = (pages.stack + pages.roots).mapTo(mutableSetOf()) { it.key }
    SideEffect {
        (retained - current).forEach(saved::removeState)
        retained.retainAll(current)
        retained.addAll(current)
    }
    if (pages.pinning || page == null && (pages.onMap != null || pages.offline != null)) {
        val place = pages.onMap
        val offline = pages.offline
        fun close() {
            if (pages.pinning) pages.pinning = false else {
                pages.onMap = null
                pages.offline = null
            }
        }
        BackHandler { close() }
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(Space.m), contentAlignment = Alignment.TopCenter) {
            Surface(shape = Shapes.card, color = c.surface, shadowElevation = 4.dp, modifier = Modifier.widthIn(max = 440.dp)) {
                Row(Modifier.padding(horizontal = Space.m), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (pages.pinning) "轻点地图，选取这个位置" else offline?.name ?: place?.name.orEmpty(), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium, color = c.ink)
                    if (place != null && !pages.pinning) TextAction("手账", { book.open(Page.View(place)) })
                    if (offline != null && !pages.pinning) TextAction("离线资料", {
                        book.open(Page.Offline(offline.scenes, offline.name))
                    })
                    TextAction(if (pages.pinning) "取消" else "关闭", { close() })
                }
            }
        }
        return
    }
    if (page == null || onHome && (page is Page.Day || page is Page.Pick)) return
    val journal by book.store.state.collectAsStateWithLifecycle()
    val error by book.store.error.collectAsStateWithLifecycle()
    val ready by book.store.ready.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val root = pages.stack.firstOrNull()?.takeIf { it in pages.roots && book.mapPage == null }
    if (root != null) {
        val visible = root === page
        BackHandler(visible) { book.back() }
        val semantics = if (visible) Modifier else Modifier.clearAndSetSemantics {}
        Surface(Modifier.fillMaxSize().then(semantics).testTag("journal_root"), color = c.surfaceMuted) {
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val title = when (root) {
                    pages.library -> "巡礼手帳"
                    pages.plans -> "行程"
                    else -> "收藏"
                }
                Box(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = Space.l, vertical = Space.xs)) {
                    HeaderLine(
                        title = { Text(title, Modifier.semantics { heading() },
                            style = MaterialTheme.typography.headlineLarge, color = c.ink) },
                        actions = {
                            if (root === pages.library) TextAction("全部记录", { book.open(Page.History()) },
                                Modifier.testTag("journal_history"), icon = Icons.Rounded.History)
                        },
                        close = { IconAction(Icons.Rounded.Settings, "设置", book.openSettings) },
                    )
                }
                Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().weight(1f).padding(horizontal = Space.l)) {
                    if (visible) {
                        (error ?: pages.message)?.let { Notice(it, warning = true) }
                        BookFeedbackRow(book)
                    }
                    saved.SaveableStateProvider(root.key) {
                        if (ready) BookBody(book, root, journal, onHome) else if (error == null) Notice("正在打开手帳…")
                    }
                }
                if (visible && !cn.anitabi.navigator.ui.home.isKeyboardUp()) MainTabs(book)
            }
        }
        if (visible) return
    }
    Dialog(
        onDismissRequest = { if (page is Page.Camera) page.leaving = true else book.back() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
            windowTitle = page.label),
    ) {
        if (page is Page.Camera) {
            CameraPage(book, page)
            return@Dialog
        }
        if (page is Page.Photo) {
            PhotoPage(book, page)
            return@Dialog
        }
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            val wide = maxWidth >= 640.dp
            val shape = if (wide) Shapes.card else androidx.compose.foundation.shape.RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            val frame = if (wide) Modifier.align(Alignment.CenterEnd).padding(Space.m).width(450.dp).fillMaxHeight()
                else Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(if (maxHeight < 440.dp) 1f else .88f)
            Surface(frame.testTag("journal_card"), color = c.surface, shape = shape) {
                AnimatedContent(targetState = page, transitionSpec = { Motion.layerChange(density, pages.goingForward) }, label = "手帳") { open ->
                    saved.SaveableStateProvider(open.key) {
                        Column(Modifier.fillMaxSize().padding(horizontal = Space.l).padding(top = Space.m)) {
                            val form = open is Page.Suggest || open is Page.Favorites || open is Page.NewTrip ||
                                open is Page.DaySetup || open is Page.History || open is Page.Stop
                            val heading = if (form && open === page) Modifier.formTitleFocus() else Modifier
                            if (book.inJournal && open !is Page.Adjust) {
                                val title = if (open is Page.ManageStops && open.choosingDate) "选择新日期" else open.label
                                JournalHeader(title, book, modifier = heading)
                            } else {
                                SheetHeader(open.label, heading, closeLabel = "返回", onClose = book::back,
                                    actions = { if (pages.stack.size > 1) TextAction("收起", book::close) })
                            }
                            (error ?: pages.message)?.let { Notice(it, warning = true) }
                            if (open === book.active) BookFeedbackRow(book)
                            if (ready) BookBody(book, open, journal, onHome) else if (error == null) Notice("正在打开手账…")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BookBody(book: Book, page: Page, journal: Journal, onHome: Boolean) {
    when (page) {
        is Page.Home -> LibraryPage(book, journal)
        is Page.Plans -> PlansPage(book, journal)
        is Page.Suggest -> SuggestPage(book, journal, page)
        is Page.Record -> RecordPage(book, journal, page)
        is Page.Note -> NotePage(book, journal, page)
        is Page.ReadNote -> ReadNotePage(book, journal, page)
        is Page.Album -> AlbumPage(book, journal, page)
        is Page.Footprints -> FootprintsPage(book, journal)
        is Page.Favorites -> FavoritesPage(book, journal, page, onHome)
        is Page.Overlap -> BookList {
            items(page.scenes.size) { index ->
                val site = page.scenes[index]
                SceneRow(site, { book.back(); book.open(Page.View(site, page.dayId.takeIf { it.isNotBlank() })) })
            }
        }
        is Page.Pick -> Unit // Handled in the home map slot.
        is Page.Add -> AddPage(book, journal, page)
        is Page.NewTrip -> NewTripPage(book, page)
        is Page.Repeat -> RepeatPage(book, page.plan)
        is Page.Trip -> TripPage(book, journal, page)
        is Page.Day -> DayPage(book, journal, page)
        is Page.DaySetup -> DaySetupPage(book, journal, page)
        is Page.Pin -> PinPage(book, journal, page)
        is Page.Stop -> StopPage(book, journal, page)
        is Page.ManageStops -> ManageStopsPage(book, journal, page)
        is Page.View -> ScenePage(book, journal, page)
        is Page.History -> HistoryPage(book, journal, page)
        is Page.Write -> WritePage(book, journal, page)
        is Page.Review -> ReviewPage(book, journal, page)
        is Page.Offline -> OfflinePage(book, journal, page)
        is Page.Files -> FilesPage(book, journal, page)
        is Page.Share -> SharePage(book, journal, page)
        is Page.Import -> ImportPage(book, page)
        is Page.Adjust -> AdjustmentPage(book, page)
        is Page.Camera, is Page.Photo -> Unit
    }
}

@Composable
internal fun BookFeedbackRow(book: Book) {
    val feedback = book.pages.feedback ?: return
    // Switching tabs within a trip should not offer to undo an edit on the wrong date.
    val day = book.active as? Page.Day
    if (day != null && feedback.dayId != null && feedback.dayId != day.id) return
    Row(Modifier.fillMaxWidth().clip(Shapes.row).background(LocalAppColors.current.surfaceStrong)
        .semantics { liveRegion = LiveRegionMode.Polite }.padding(horizontal = Space.m),
        verticalAlignment = Alignment.CenterVertically) {
        Text(feedback.message, Modifier.weight(1f), color = LocalAppColors.current.ink,
            style = MaterialTheme.typography.bodyMedium)
        TextAction(feedback.action, {
            if (book.pages.feedback === feedback) {
                book.pages.feedback = null
                feedback.run.invoke(book)
            }
        }, Modifier.testTag("journal_feedback_action"))
    }
}

@Composable
internal fun BookList(state: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) {
    LazyColumn(Modifier.fillMaxSize().testTag("journal_list"), state, contentPadding = PaddingValues(bottom = Space.xl), content = content)
}

@Composable
internal fun PaperField(
    name: String,
    text: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    multiline: Boolean = false,
    numbers: Boolean = false,
    limit: Int = 128,
    unit: String? = null,
) {
    val c = LocalAppColors.current
    Column(Modifier.padding(vertical = Space.s)) {
        Text(name, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
        BasicTextField(
            value = text,
            onValueChange = { value -> onChange((if (numbers) value.filter(Char::isDigit) else value).take(limit)) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.ink),
            singleLine = !multiline,
            minLines = if (multiline) 3 else 1,
            maxLines = if (multiline) 8 else 1,
            keyboardOptions = KeyboardOptions(keyboardType = if (numbers) KeyboardType.Number else KeyboardType.Text),
            cursorBrush = SolidColor(c.ink),
            modifier = modifier.fillMaxWidth().padding(top = Space.xs).clip(Shapes.row).background(c.surfaceMuted)
                .border(1.dp, c.actionOutline, Shapes.row)
                .heightIn(min = 50.dp).semantics { contentDescription = name }.padding(horizontal = Space.m, vertical = Space.s),
            decorationBox = { inner ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (text.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = c.inkMuted)
                        inner()
                    }
                    if (unit != null) Text(unit, style = MaterialTheme.typography.labelLarge, color = c.inkMuted)
                }
            },
        )
    }
}
