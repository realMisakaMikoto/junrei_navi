package cn.anitabi.navigator.ui.journal

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.home.isKeyboardUp
import coil3.compose.AsyncImage
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The page, not the current Activity, owns files while a capture/import or save is in flight. */
internal class CaptureDraft {
    var imported by mutableStateOf(false)
        private set
    var original by mutableStateOf<File?>(null)
        private set
    var comparison by mutableStateOf<File?>(null)
        private set
    var error by mutableStateOf<String?>(null)
    private var discarded = false

    fun replace(file: File?, fromPicker: Boolean = false) {
        original?.delete()
        imported = fromPicker
        original = if (discarded) null else file
        if (discarded) file?.delete()
        compare(null)
        error = null
    }

    fun compare(file: File?) {
        comparison?.delete()
        comparison = if (discarded) null else file
        if (discarded) file?.delete()
    }

    fun discard() {
        discarded = true
        replace(null)
    }
}

@Composable
internal fun CameraPage(book: Book, page: Page.Camera) {
    val context = LocalContext.current
    val app = context.applicationContext
    val preferences = remember(app) { app.getSharedPreferences("journal_camera", Context.MODE_PRIVATE) }
    var gallery by rememberSaveable { mutableStateOf(preferences.getBoolean("copy_original", false)) }
    val directExport = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val view = LocalView.current
    val draft = page.capture
    val busy = page.busy
    val file = draft.original
    val c = LocalAppColors.current
    val route = page.route
    val nearby = nearbyShots(book, page.site, route)
    val journal by book.store.state.collectAsStateWithLifecycle()
    val retakes = remember(journal.visits) { journal.visits.retakeIds() }
    val sites = remember(nearby, page.selected, retakes, route) {
        (nearby + page.selected).distinctBy { it.id }
            .sortedWith(compareBy<Scene> { route?.number(it) ?: Int.MAX_VALUE }
                .thenBy { it.id != page.site.id }.thenBy { it.id !in retakes })
    }
    // Never switch the captured image to a different shot when the index refreshes.
    val scene = if (file != null || busy) page.selected else sites.first { it.id == page.selected.id }
    val day = journal.recordingDay(scene, page.day)
    val stop = day?.stops?.find { it.scene.id == scene.id }?.id ?: route?.fallbackStop(scene)
    val today = LocalDate.now(day?.zone?.let(ZoneId::of) ?: ZoneId.systemDefault())
    val latest = remember(journal.visits, scene.id, stop, today) { journal.latestAtStop(scene, stop, today) }
    var separate by rememberSaveable(scene.id, stop) { mutableStateOf(false) }
    val url = AnitabiImageReference.request(scene.point.imageUrl, AnitabiImageVariant.DISPLAY)
    fun canShoot() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(canShoot()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = canShoot() }
    var requested by rememberSaveable { mutableStateOf(false) }
    var referenceUnavailable by remember(url) { mutableStateOf(false) }
    var opacity by rememberSaveable { mutableFloatStateOf(.42f) }
    var showFrame by rememberSaveable { mutableStateOf(true) }
    var peeking by remember(url) { mutableStateOf(false) }
    var aspect by remember(url) { mutableFloatStateOf(16f / 9f) }
    var camera by remember { mutableStateOf<ImageCapture?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    var generating by remember(file, scene.id, url) { mutableStateOf(file != null && url != null && draft.comparison == null && !busy) }
    var pairEnabled by rememberSaveable { mutableStateOf(true) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { accepted ->
        granted = accepted
        draft.error = null
    }
    LaunchedEffect(Unit) {
        if (!requested && !granted && file == null) {
            requested = true
            permission.launch(Manifest.permission.CAMERA)
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && !page.busy && book.active === page) {
            page.selected = scene
            page.busy = true
            draft.error = null
            book.pages.work.launch {
                try {
                    draft.replace(copyPhoto(app, uri), fromPicker = true)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    draft.error = "照片无法读取或空间不足，请换一张照片。"
                } finally {
                    page.busy = false
                }
            }
        }
    }
    LaunchedEffect(file, scene.id, url) {
        if (file != null && url != null && generating) {
            val pair = try {
                makeComparison(context, scene, file, listOfNotNull(route?.label(scene), scene.badge, scene.name, scene.workName).joinToString(" · "))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (draft.original == file) draft.compare(pair) else pair?.delete()
        }
        generating = false
    }
    val preview = draft.comparison
    val copyOriginal = gallery && !draft.imported
    fun save(document: Uri? = null) {
        if (file == null || book.active !== page || draft.original != file) return
        book.pages.work.launch {
            try {
                val dayId = book.store.state.value.recordingDay(scene, day?.id)?.id
                val saved = book.store.savePhoto(scene, dayId, file, preview.takeIf { pairEnabled }, note,
                    routeStop = route?.fallbackStop(scene), separate = separate)
                // A failed or cancelled public copy must never retry the private save or lose the original.
                val result = when {
                    !copyOriginal -> "已存入手帳 · 相册"
                    !directExport && document == null -> "已存入手帳 · 已取消另存"
                    else -> try {
                        book.store.exportPhoto(app, requireNotNull(saved.photo), document)
                        if (directExport) "已存入手帳和手机相册「$PHOTO_ALBUM」" else "已存入手帳和所选位置"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        "已存入手帳，手机另存失败，可在照片详情重试"
                    }
                }
                if (book.active === page) {
                    val source = book.pages.stack.getOrNull(book.pages.stack.lastIndex - 1)
                    if (source is Page.View) source.site = scene
                    book.recordSaved(saved, result)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                draft.error = "未能保存，请检查手机空间后重试。"
            } finally {
                page.busy = false
            }
        }
    }
    val destination = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { save(it) }
    if (page.leaving && !busy) {
        if (file == null && note.isBlank()) {
            LaunchedEffect(page) { if (book.active === page) book.back() }
        } else {
            InkDialog(
                onDismissRequest = { page.leaving = false },
                title = { Text("放弃这次拍摄？") },
                text = { Text(if (draft.imported) "这次的照片和笔记还没存入手帳。手机相册里的原图会保留。"
                    else "这次的实拍和笔记还没保存，放弃后将无法找回。") },
                confirmButton = { DialogAction("放弃", book::back, warning = true) },
                dismissButton = { DialogAction("继续编辑", { page.leaving = false }) },
            )
        }
    }
    Column(Modifier.fillMaxSize().background(c.surface).safeDrawingPadding().imePadding().padding(Space.m)) {
        if (file == null || !isKeyboardUp()) {
            SheetHeader(route?.title(scene) ?: scene.name, subtitle = listOfNotNull(scene.badge, scene.workName).joinToString(" · "),
                closeLabel = "返回", onClose = { if (!busy) page.leaving = true })
        }
        val scroll = rememberScrollState()
        LaunchedEffect(file) { scroll.scrollTo(0) }
        Column(Modifier.weight(1f).verticalScroll(scroll)) {
            if (day != null) Notice("${journal.journey(day.id)?.title} · ${day.date}")
            else if (page.day != null) Notice("这个镜头不在当天行程中，将单独存入手帳。")
            if (scene.id in retakes) Notice("待补拍 · 上次的照片和记录会保留")
            if (file == null) FramePicker(sites, scene, enabled = !busy, retakes = retakes, route = route) {
                if (!page.busy && scene.id != it.id) {
                    page.selected = it
                    draft.error = null
                }
            }
            Box(Modifier.fillMaxWidth().heightIn(max = 520.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.aspectRatio(aspect).clipToBounds().background(Color.Black)
                    .testTag("camera_frame")
                    .pointerInput(url) {
                        if (url != null) detectTapGestures(onPress = {
                            peeking = true
                            try { tryAwaitRelease() } finally { peeking = false }
                        })
                    }, contentAlignment = Alignment.Center) {
                    when {
                        file != null -> AsyncImage(file, "实拍照片", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        granted -> LiveCamera(Modifier.fillMaxSize(), { camera = it }) { draft.error = "相机暂时不可用，请从相册选择照片或写手记。" }
                        else -> Text("相机未开启", color = Color.White)
                    }
                    if (url != null) key(url) {
                        AsyncImage(cn.anitabi.navigator.ui.discovery.previewRequest(url), "动画参考图",
                            Modifier.fillMaxSize().alpha(if (showFrame && !peeking) opacity else 0f), contentScale = ContentScale.Fit,
                            onSuccess = {
                                val image = it.result.image
                                if (image.width > 0 && image.height > 0) aspect = frameRatio(image.width, image.height)
                            },
                            onError = { referenceUnavailable = true })
                    }
                }
            }
            if (url != null && !referenceUnavailable) {
                SwitchRow("显示参考图 · 按住画面看实景", showFrame, { showFrame = it })
                if (showFrame) OpacityControl(opacity) { opacity = it }
            } else if (file == null) Notice("暂无参考图，仍可保存实拍照片。")
            if (file == null) {
                if ((!granted || camera == null) && note.isBlank()) {
                    OutlineButton("记一笔", {
                        book.back()
                        book.open(Page.Write(scene, day?.id, route = route))
                    }, Modifier.fillMaxWidth().padding(top = Space.s), enabled = !busy, icon = Icons.Rounded.Edit)
                } else Notice("原照单独保留，叠图透明度只影响取景。")
            } else {
                if (!draft.imported) {
                    SwitchRow(if (directExport) "同时保存实拍原图到手机相册" else "同时另存实拍原图到手机",
                        gallery, { enabled ->
                            if (!page.busy) {
                                gallery = enabled
                                preferences.edit { putBoolean("copy_original", enabled) }
                            }
                        }, Modifier.testTag("camera_gallery"))
                    if (gallery) Notice(if (directExport) "手机相册 · $PHOTO_ALBUM（记住本次选择）" else "保存时选择位置，取消仍会存入手帳。")
                }
                if (latest != null) VisitChoice(latest, separate) { if (!page.busy) separate = it }
                if (preview != null || generating) {
                    SwitchRow("同时保存对比图", pairEnabled, { if (!page.busy) pairEnabled = it })
                    if (pairEnabled && preview != null) AsyncImage(preview, "上下对比预览",
                        Modifier.fillMaxWidth().heightIn(max = 320.dp), contentScale = ContentScale.Fit)
                } else Notice("没有可用的对比图，这次仅保存实拍原图。")
                PaperField("拍摄笔记", note, { if (!page.busy) note = it }, "可留空", multiline = true, limit = 6000)
            }
        }
        draft.error?.let { Notice(it, warning = true) }
        if (file == null) {
            ButtonRow {
                if (granted) InkButton("拍照", {
                    if (page.busy) return@InkButton
                    val ready = camera ?: return@InkButton
                    page.selected = scene
                    page.busy = true
                    draft.error = null
                    ready.shoot(context, view.display?.rotation ?: 0) { result ->
                        page.busy = false
                        if (result == null) draft.error = "照片未能保存，请重试。" else draft.replace(result)
                    }
                }, enabled = !busy && camera != null, icon = Icons.Rounded.CameraAlt)
                else InkButton("允许相机", { permission.launch(Manifest.permission.CAMERA) }, enabled = !busy,
                    icon = Icons.Rounded.CameraAlt)
                OutlineButton("从相册选择", {
                    runCatching { picker.launch("image/*") }.onFailure { draft.error = "无法打开手机相册，请稍后重试。" }
                }, enabled = !busy, icon = Icons.Rounded.PhotoLibrary)
            }
        } else {
            if (pairEnabled && generating) {
                NoticeAction("正在生成对比图", "只存实拍", { pairEnabled = false })
            } else Notice(if (copyOriginal && directExport) "手帳 → 相册  ·  手机相册 → $PHOTO_ALBUM"
                else "保存后可在「手帳 → 相册」查看")
            ButtonRow {
                OutlineButton("重选", { if (!page.busy) draft.replace(null) }, enabled = !busy)
                val label = when {
                    busy -> "保存中"
                    pairEnabled && generating -> "生成对比图中"
                    copyOriginal -> "保存到两处"
                    else -> "存入手帳"
                }
                InkButton(label, {
                    if (page.busy || book.active !== page || draft.original != file) return@InkButton
                    page.busy = true
                    draft.error = null
                    if (copyOriginal && !directExport) {
                        runCatching { destination.launch(photoExportName("image/jpeg")) }.onFailure {
                            page.busy = false
                            draft.error = "无法打开保存位置，请关闭另存开关后先存入手帳。"
                        }
                    } else save()
                }, Modifier.testTag("save_comparison"), enabled = !busy && (!pairEnabled || !generating))
            }
        }
    }
}

@Composable
private fun OpacityControl(value: Float, change: (Float) -> Unit) {
    val c = LocalAppColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("参考图 ${(value * 100).roundToInt()}%", color = c.ink, style = MaterialTheme.typography.bodyMedium)
        Canvas(
            Modifier.padding(start = Space.l).height(56.dp).weight(1f)
                .semantics {
                    contentDescription = "参考图不透明度"
                    progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
                    setProgress { change(it.coerceIn(0f, 1f)); true }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        fun move(x: Float) = change(((x - 12.dp.toPx()) / (size.width - 24.dp.toPx()).coerceAtLeast(1f)).coerceIn(0f, 1f))
                        move(down.position.x)
                        do {
                            val event = awaitPointerEvent()
                            val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                            pointer.consume()
                            move(pointer.position.x)
                        } while (pointer.pressed)
                    }
                },
        ) {
            val begin = Offset(12.dp.toPx(), center.y)
            val end = Offset(size.width - begin.x, center.y)
            val thumb = Offset(begin.x + (end.x - begin.x) * value, center.y)
            drawLine(c.surfaceStrong, begin, end, 4.dp.toPx(), StrokeCap.Round)
            drawLine(c.ink, begin, thumb, 4.dp.toPx(), StrokeCap.Round)
            drawCircle(c.ink, 10.dp.toPx(), thumb)
        }
    }
}
