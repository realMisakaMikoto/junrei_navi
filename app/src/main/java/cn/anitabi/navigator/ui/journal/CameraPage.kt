package cn.anitabi.navigator.ui.journal

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.ui.design.*
import coil3.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun CameraPage(book: Book, page: Page.Camera) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val c = LocalAppColors.current
    val nearby = nearbyShots(book, page.site)
    val journal by book.store.state.collectAsStateWithLifecycle()
    val retakes = remember(journal.visits) { journal.visits.retakeIds() }
    val sites = remember(nearby, retakes) { nearby.sortedBy { if (it.id == page.site.id) 0 else if (it.id in retakes) 1 else 2 } }
    var selected by rememberSaveable { mutableStateOf(page.site.id) }
    val scene = sites.find { it.id == selected } ?: sites.first()
    val url = AnitabiImageReference.request(scene.point.imageUrl, AnitabiImageVariant.DISPLAY)
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var opacity by rememberSaveable { mutableFloatStateOf(.42f) }
    var showFrame by rememberSaveable { mutableStateOf(true) }
    var peeking by remember(url) { mutableStateOf(false) }
    var aspect by remember(url) { mutableFloatStateOf(16f / 9f) }
    var camera by remember { mutableStateOf<ImageCapture?>(null) }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val file = remember(picked) { picked?.let(::File)?.takeIf { it.isFile } }
    var paired by remember(file, scene.id, url) { mutableStateOf<File?>(null) }
    var generating by remember(file, scene.id, url) { mutableStateOf(file != null && url != null) }
    var pairEnabled by rememberSaveable { mutableStateOf(true) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { accepted ->
        granted = accepted
        if (!accepted) error = "相机没有开启，仍可从相册选取实拍。"
    }
    LaunchedEffect(Unit) {
        if (!requested && !granted && file == null) {
            requested = true
            permission.launch(Manifest.permission.CAMERA)
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            error = null
            runCatching { copyPhoto(context, uri) }.onSuccess { copy ->
                file?.delete()
                picked = copy.absolutePath
            }.onFailure { error = "照片无法读取或空间不足，请换一张照片。" }
            busy = false
        }
    }
    DisposableEffect(file, scene.id, url) {
        onDispose { paired?.delete() }
    }
    LaunchedEffect(file, scene.id, url) {
        if (file != null && url != null) {
            paired = runCatching {
                makeComparison(context, scene, file, listOfNotNull(scene.workName, scene.name, scene.badge).joinToString(" · "))
            }.getOrNull()
        }
        generating = false
    }
    fun reset() {
        picked = null
        file?.delete()
        paired?.delete()
        paired = null
        error = null
    }
    if (page.leaving && !busy) {
        if (file == null && note.isBlank()) {
            LaunchedEffect(page) { if (book.active === page) book.back() }
        } else {
            InkDialog(
                onDismissRequest = { page.leaving = false },
                title = { Text("放弃这次拍摄？") },
                text = { Text("这次的照片和笔记还没存入手帳。离开后，相册里的原图仍会保留。") },
                confirmButton = { DialogAction("放弃", { reset(); book.back() }, warning = true) },
                dismissButton = { DialogAction("继续编辑", { page.leaving = false }) },
            )
        }
    }
    Column(
        Modifier.fillMaxSize().background(c.surface).safeDrawingPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(Space.m),
    ) {
        SheetHeader(scene.name, subtitle = listOfNotNull(scene.workName, scene.badge).joinToString(" · "),
            closeLabel = "返回", onClose = { if (!busy) page.leaving = true })
        if (scene.id in retakes) Notice("待补拍 · 上次的照片和记录会保留")
        FramePicker(sites, scene, enabled = !busy, retakes = retakes) {
            if (selected != it.id) {
                selected = it.id
                error = null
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
                    granted -> LiveCamera(Modifier.fillMaxSize(), { camera = it }) { error = "相机暂时不可用，请从相册选择照片。" }
                    else -> Text("相机未开启", color = Color.White)
                }
                if (url != null) key(url) {
                    AsyncImage(cn.anitabi.navigator.ui.discovery.previewRequest(url), "动画参考图",
                        Modifier.fillMaxSize().alpha(if (showFrame && !peeking) opacity else 0f), contentScale = ContentScale.Fit,
                        onSuccess = {
                            val image = it.result.image
                            if (image.width > 0 && image.height > 0) aspect = frameRatio(image.width, image.height)
                        },
                        onError = { error = "参考图不可用，可先保留实拍。" })
                }
            }
        }
        if (url != null) {
            SwitchRow("显示参考图 · 按住画面看实景", showFrame, { showFrame = it })
            if (showFrame) OpacityControl(opacity) { opacity = it }
        }
        error?.let { Notice(it, warning = true) }
        if (file == null) {
            ButtonRow {
                if (granted) InkButton("拍照", {
                    val ready = camera ?: return@InkButton
                    busy = true
                    ready.shoot(context, view.display?.rotation ?: 0) { result ->
                        busy = false
                        if (result == null) error = "照片未能保存，请重试。" else picked = result.absolutePath
                    }
                }, enabled = !busy && camera != null)
                else OutlineButton("允许相机", { permission.launch(Manifest.permission.CAMERA) })
                OutlineButton("从相册选择", { picker.launch("image/*") }, enabled = !busy)
            }
            Notice("原照单独保留，叠图透明度只影响取景。")
        } else {
            if (generating) Notice("正在生成对比图…")
            val preview = paired
            if (preview != null) {
                SwitchRow("同时保存对比图", pairEnabled, { pairEnabled = it })
                if (pairEnabled) AsyncImage(preview, "上下对比预览", Modifier.fillMaxWidth().heightIn(max = 320.dp), contentScale = ContentScale.Fit)
            } else if (!generating) Notice("没有可用的对比图，这次仅保存实拍原图。")
            PaperField("拍摄笔记", note, { note = it }, "可留空", multiline = true, limit = 6000)
            ButtonRow {
                OutlineButton("重选", { reset() }, enabled = !busy)
                InkButton(if (busy) "保存中" else "存入手帳", {
                    scope.launch {
                        busy = true
                        runCatching { book.store.savePhoto(scene, page.day, file, preview.takeIf { pairEnabled }, note) }
                            .onSuccess { saved ->
                                reset()
                                if (book.active === page) {
                                    book.back()
                                    book.open(Page.Review(saved.id))
                                }
                            }.onFailure { error = "未能保存，请检查手机空间后重试。" }
                        busy = false
                    }
                }, Modifier.testTag("save_comparison"), enabled = !busy && !generating)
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
