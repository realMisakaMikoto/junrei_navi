package cn.anitabi.navigator.ui.journal

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
    val current = pages.stack.mapTo(mutableSetOf()) { it.key }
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
                            if (book.inJournal && open !is Page.Adjust) {
                                JournalHeader(open.label, book)
                            } else {
                                SheetHeader(open.label, closeLabel = "返回", onClose = book::back,
                                    actions = { if (pages.stack.size > 1) TextAction("收起", book::close) })
                            }
                            (error ?: pages.message)?.let { Notice(it, warning = true) }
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
        is Page.Record -> RecordPage(book, journal)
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
internal fun BookList(content: LazyListScope.() -> Unit) {
    LazyColumn(Modifier.fillMaxSize().testTag("journal_list"), contentPadding = PaddingValues(bottom = Space.xl), content = content)
}

@Composable
internal fun PaperField(
    name: String,
    text: String,
    onChange: (String) -> Unit,
    hint: String = "",
    multiline: Boolean = false,
    numbers: Boolean = false,
    limit: Int = 128,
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
            modifier = Modifier.fillMaxWidth().padding(top = Space.xs).clip(Shapes.card).background(c.surfaceMuted)
                .heightIn(min = 50.dp).semantics { contentDescription = name }.padding(horizontal = Space.m, vertical = Space.s),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = c.inkMuted)
                    inner()
                }
            },
        )
    }
}
