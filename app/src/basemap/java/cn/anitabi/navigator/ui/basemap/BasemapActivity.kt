package cn.anitabi.navigator.ui.basemap

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.network.baidu.BaiduPurposeConsent
import cn.anitabi.navigator.ui.baidu.BaiduConsentDetails
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.map.routeColors
import cn.anitabi.navigator.ui.map.stopBitmap
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import cn.anitabi.navigator.ui.theme.SystemBars

class BasemapApplication : AnitabiApplication() {
    override fun initializeContainerOnCreate() = false
    override fun newImageLoader(context: android.content.Context) = studyImages(context)
}

/** Shared only by this activity's sample and pages. Test rules get isolated, default-off state.
 * A remembered preference can never grant the separate Baidu privacy decision. */
internal val LocalLiveSwitch = staticCompositionLocalOf<MutableState<Boolean>?> { null }

/** Isolated launch point. No production journey, traffic or device location is needed. */
class BasemapActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AnitabiTheme {
                SystemBars(LocalAppColors.current.isDark)
                var pages by rememberSaveable { mutableStateOf(false) }
                val switch = remember {
                    if (isLiveMap) mutableStateOf(getPreferences(MODE_PRIVATE).getBoolean("automatic_map", false)) else null
                }
                if (switch != null) LaunchedEffect(switch) {
                    snapshotFlow { switch.value }.collect { enabled ->
                        getPreferences(MODE_PRIVATE).edit { putBoolean("automatic_map", enabled) }
                    }
                }
                CompositionLocalProvider(LocalLiveSwitch provides switch) {
                    if (pages) StudyPages(onExit = { pages = false })
                    else BasemapSample(onPages = { pages = true })
                }
            }
        }
    }
}

private val cameraSaver = listSaver<DiscoveryCameraPosition, Number>(
    save = { listOf(it.center.latitude, it.center.longitude, it.zoom, it.bearing) },
    restore = { DiscoveryCameraPosition(GeoPoint(it[0].toDouble(), it[1].toDouble()), it[2].toFloat(), it[3].toFloat()) },
)

@Composable
internal fun BasemapSample(
    testConsent: BaiduPurposeConsent? = null,
    global: GlobalFactory = GlobalFactory(::GlobalSurface),
    onPages: (() -> Unit)? = null,
    observe: (SampleController) -> Unit = {},
) {
    val context = LocalContext.current
    val container = (context.applicationContext as AnitabiApplication).container
    val consent = testConsent ?: container.baiduStreetConsent
    val choice by consent.agreed.collectAsStateWithLifecycle()
    var sources by rememberSaveable { mutableStateOf(false) }
    var privacy by rememberSaveable { mutableStateOf(false) }
    var consentSaveFailed by remember { mutableStateOf(false) }
    val automatic = LocalLiveSwitch.current ?: rememberSaveable { mutableStateOf(false) }
    val enabled = automatic.value
    var slow by rememberSaveable { mutableStateOf(false) }
    var half by rememberSaveable { mutableStateOf(true) }
    var selected by rememberSaveable { mutableStateOf<String?>(SampleScene.stop.id) }
    var position by rememberSaveable(stateSaver = cameraSaver) { mutableStateOf(SampleScene.overview) }
    var status by remember { mutableStateOf(SampleStatus()) }
    var top by remember { mutableIntStateOf(0) }
    var bottom by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val colors = routeColors()
    val palette = LocalAppColors.current
    val art = remember(density, colors) { SampleArt(colors.isDark, colors, stopBitmap(1, density, colors), example = StudyMap) }
    val host = remember(context, art) {
        SampleController(context, container, art, position, { position = it }, { status = it },
            prompt = { privacy = true }, showSources = { sources = true }, global = global)
    }
    SideEffect { observe(host) }
    LifecycleResumeEffect(host) {
        host.resume()
        onPauseOrDispose { host.pause() }
    }
    DisposableEffect(host) { onDispose { host.close() } }
    val insets = WindowInsets.safeDrawing
    val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
    val padding = DiscoveryMapPadding(insets.getLeft(density, direction), top, insets.getRight(density, direction), bottom)
    val settings = SampleSettings(padding, enabled, choice, slow, anchor = SampleScene.stop.takeIf { selected != null })
    val pick = { selected = SampleScene.stop.id }
    fun decide(allow: Boolean) {
        if (!allow) host.configure(settings.copy(consent = false))
        consentSaveFailed = !consent.change(allow)
        privacy = false
    }

    Box(Modifier.fillMaxSize().background(palette.surfaceMuted)) {
        key(host) {
            AndroidView(
                factory = { host.deck },
                modifier = Modifier.fillMaxSize().testTag("sample-map"),
                update = {
                    it.onPin = pick
                    if (top > 0 && bottom > 0) host.configure(settings)
                },
            )
        }
        Surface(
            color = palette.surface,
            modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter).onSizeChanged { top = it.height },
        ) {
            Row(Modifier.statusBarsPadding().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val font = MaterialTheme.typography.labelMedium
                    Text(status.label(), Modifier.height(with(density) { font.lineHeight.toDp() * 2 } + 3.dp)
                        .testTag("sample-status"), style = font, maxLines = 2)
                    if (isLiveMap) TrialAttribution(status) { sources = true }
                    else Text("自建示意图 · 仅供离线测试", color = palette.inkMuted, style = MaterialTheme.typography.labelSmall)
                }
                if (onPages != null) TextButton(onPages, Modifier.testTag("sample-pages")) { Text("业务页") }
                TextButton({ privacy = true }, Modifier.testTag("sample-privacy")) { Text("隐私") }
            }
        }
        Column(Modifier.align(Alignment.TopEnd).padding(top = with(density) { top.toDp() } + 12.dp, end = 12.dp)) {
            Surface(shape = RoundedCornerShape(18.dp), color = palette.surface, shadowElevation = 2.dp) {
                Column {
                    TextButton({ host.zoom(1f) }, Modifier.testTag("sample-in").size(48.dp), contentPadding = PaddingValues(0.dp)) {
                        Text("＋", style = MaterialTheme.typography.titleLarge)
                    }
                    TextButton({ host.zoom(-1f) }, Modifier.testTag("sample-out").size(48.dp), contentPadding = PaddingValues(0.dp)) {
                        Text("−", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(if (half) .49f else .32f)
                .onSizeChanged { bottom = it.height }.testTag("sample-sheet"),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = palette.surface, shadowElevation = 5.dp,
        ) {
            Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (selected == null) "上海 · 步行样例" else "01   田子坊 · 街角", Modifier.weight(1f).testTag("sample-shot"),
                        fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    TextButton({ half = !half }, Modifier.testTag("sample-resize")) { Text(if (half) "收起" else "半屏") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (isLiveMap) "大陆街道自动切换" else "自动切换实验", Modifier.weight(1f))
                    Switch(enabled, {
                        if (!it) host.configure(settings.copy(enabled = false))
                        automatic.value = it
                    }, Modifier.testTag("sample-enabled"))
                }
                SampleSearch(host)
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ if (selected == null) pick() else selected = null }, Modifier.testTag("sample-select")) {
                        Text(if (selected == null) "选中 01" else "取消选中")
                    }
                    TextButton({ host.retry() }, Modifier.testTag("sample-retry")) { Text("重试") }
                    if (!isLiveMap) {
                        Text("模拟超时", style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.width(6.dp))
                        Switch(slow, { slow = it }, Modifier.testTag("sample-slow"))
                    }
                }
                val message = when {
                    consentSaveFailed -> "未能保存隐私选择。请在隐私中重试。"
                    !enabled -> "开启后，整幅地图进入中国大陆的可用范围时自动切换。"
                    choice == false -> "已拒绝大陆街道底图，可在隐私中修改。"
                    isLiveMap -> status.message()
                    status.reason == Reason.TIMEOUT && status.engine != null -> "切换超时，已保留原图。可关闭模拟超时后重试。"
                    status.engine == null && !status.loading -> "地图暂不可用。仍可保留镜头和搜索内容，或点重试。"
                    status.engine == Engine.MAINLAND -> "街道模拟图 · 拖动几个街区后缩小，或搜索日本地点。"
                    else -> "MapLibre · 可用双指缩放和旋转，点编号查看镜头。"
                }
                Text(message, color = palette.inkMuted, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(12.dp))
            }
        }
    }
    if (sources) InkDialog(
        onDismissRequest = { sources = false },
        title = { Text("地图来源") },
        text = { if (isLiveMap) LiveSources(status) else Text("全球概览由 MapLibre 绘制。街区、路线和镜头均为自建示意数据，仅用于离线测试，不能用于导航。") },
        confirmButton = { DialogAction("关闭", { sources = false }, Modifier.testTag("sample-source-close"), primary = true) },
    )
    if (privacy) InkDialog(
        onDismissRequest = { if (choice == null) decide(false) else privacy = false },
        title = { Text("大陆街道底图") },
        text = { BaiduConsentDetails(
            if (isLiveMap) STREET_QUESTION else "允许在这个独立测试包中演示街道切换吗？当前使用自建街道，不连接百度。此选择只保存在测试包内，不授权算路或定位，可随时撤回。",
        ) },
        confirmButton = { DialogAction(if (choice == true) "保留同意" else if (isLiveMap) "同意使用" else "同意演示", { decide(true) },
            Modifier.testTag("sample-agree"), primary = true) },
        dismissButton = { DialogAction(if (choice == true) "撤回" else "拒绝", { decide(false) },
            Modifier.testTag("sample-deny")) },
    )
}

@Composable
private fun SampleSearch(host: SampleController) {
    var query by rememberSaveable { mutableStateOf("") }
    var missing by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun search(name: String) {
        val target = SampleScene.find(name)
        missing = target == null
        if (target != null) {
            host.search(target)
            focus.clearFocus()
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val labels = listOf("东亚", "田子坊", "下北泽", "沼津") + if (isLiveMap) SampleScene.cities.keys else emptySet()
        for (name in labels) {
            AssistChip({ search(name) }, { Text(name) }, Modifier.testTag("sample-$name"))
        }
    }
    OutlinedTextField(query, { query = it; missing = false }, Modifier.fillMaxWidth().testTag("sample-query"),
        singleLine = true, isError = missing, label = { Text("本地搜索") },
        placeholder = { Text(if (isLiveMap) "北京、成都、东京或纬度,经度" else "上海、东京、宇治、台北、香港、澳门") },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { search(query) }),
        trailingIcon = { TextButton({ search(query) }, Modifier.testTag("sample-go")) { Text("前往") } })
    if (missing) Text(if (isLiveMap) "未找到这个名称，可直接平移或输入纬度,经度" else "样例里没有这个地点", color = LocalAppColors.current.warning)
}

internal fun SampleStatus.label(): String {
    val engineName = when (engine) {
        Engine.GLOBAL -> "MapLibre"
        Engine.MAINLAND -> if (isLiveMap) "百度地图" else "街道模拟"
        null -> "列表"
    }
    val state = when {
        loading -> "准备中"
        ready -> "就绪"
        else -> "等待"
    }
    return listOfNotNull(engineName, state, "v$generation", reason.name, elapsed?.let { "$it ms" }).joinToString(" · ")
}
