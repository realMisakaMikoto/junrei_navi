package cn.anitabi.navigator.ui.basemap

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.baidu.BaiduPurposeConsent
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.baidu.BaiduConsentDetails
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.discovery.map.LocalDiscoveryMapHost
import cn.anitabi.navigator.ui.journal.Book
import cn.anitabi.navigator.ui.journal.BookOverlay
import cn.anitabi.navigator.ui.journal.LocalBook
import cn.anitabi.navigator.ui.map.LocalMapStyleJson
import cn.anitabi.navigator.ui.map.LocalRouteMapHost
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import cn.anitabi.navigator.ui.theme.SystemBars

internal enum class StudyPage(val title: String, val mode: TravelMode = TravelMode.WALK) {
    PREVIEW("步行预览"), SAVED("已保存行程"), DAY("日程"), FOLLOW("步行跟随"), DISCOVERY("发现"),
    CYCLE("骑行跟随", TravelMode.BIKE), DRIVE("驾车跟随", TravelMode.DRIVE), TRANSIT("公交换乘", TravelMode.TRANSIT),
}

internal val sceneLabels = linkedMapOf(
    Scene.WALK_PREVIEW to "路线预览和日程", Scene.WALK_FOLLOW to "步行导航", Scene.DISCOVERY to "发现页",
    Scene.CYCLE to "骑行平视", Scene.DRIVE to "驾车平视", Scene.TRANSIT to "公交换乘",
)

@Composable
internal fun StudyPages(
    onExit: () -> Unit,
    initial: StudyPage = StudyPage.PREVIEW,
    testConsent: BaiduPurposeConsent? = null,
    walkSource: (suspend () -> TourPlan)? = null,
    observe: (PageControls, Book) -> Unit = { _, _ -> },
) {
    val book = rememberStudyBook()
    val switch = LocalLiveSwitch.current
    val controls = rememberSaveable(saver = PageControls.saver(StudyMap)) {
        PageControls(StudyMap).also { if (switch?.value == true) it.switch(true) }
    }
    var page by rememberSaveable { mutableStateOf(initial) }
    val scope = rememberCoroutineScope()
    val walk = remember(controls, book) {
        if (isLiveMap) TrialWalk(scope, controls, walkSource ?: { book.app.requestTrialWalk() }) else null
    }
    LifecycleResumeEffect(walk) { onPauseOrDispose { walk?.cancel() } }
    var step by rememberSaveable { mutableIntStateOf(0) }
    var heading by rememberSaveable { mutableStateOf(false) }
    var appearance by rememberSaveable { mutableStateOf(AppAppearance.SYSTEM) }
    var saveError by remember { mutableStateOf(false) }
    val consent = testConsent ?: book.app.baiduStreetConsent
    // Read in composition even while the dialog is absent. Reading only in SideEffect would
    // leave the page using an old decision after closing the dialog or resuming the activity.
    val agreed = consent.agreed.collectAsStateWithLifecycle().value
    SideEffect {
        val current = consent.agreed.value
        if (controls.consent != current) controls.agree(current)
        observe(controls, book)
    }
    fun decide(allow: Boolean) {
        if (!allow) walk?.cancel()
        if (!allow) controls.agree(false)
        saveError = !consent.change(allow)
        controls.agree(consent.agreed.value)
        controls.privacy = false
    }
    fun open(next: StudyPage) {
        if (next == page) return
        walk?.cancel()
        if (next != StudyPage.PREVIEW && next != StudyPage.FOLLOW) walk?.clear()
        while (book.active != null) book.back()
        page = next
        step = 0
        heading = false
    }
    val exit = { controls.switch(false); onExit() }
    BackHandler { exit() }
    AnitabiTheme(appearance) {
        val dark = LocalAppColors.current.isDark
        (LocalActivity.current as? ComponentActivity)?.SystemBars(dark)
        val style = remember(dark) { if (isLiveMap) null else localStreetStyle(dark) }
        CompositionLocalProvider(
            LocalPageControls provides controls, LocalRouteMapHost provides RoutePages,
            LocalDiscoveryMapHost provides DiscoveryPages, LocalMapStyleJson provides style, LocalBook provides book,
        ) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.statusBarsPadding()) {
                    StudyBar(page, controls, ::open, exit, step, { step = (step + 1) % 7 }, heading, { heading = !heading }, book)
                    if (page == StudyPage.PREVIEW && walk != null) WalkBar(walk, controls.status)
                    if (saveError) Text("隐私选择未保存，请重试", color = LocalAppColors.current.warning)
                    HorizontalDivider()
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        SharedMapWindow {
                            val example = remember(page.mode) { StudyData.plan(page.mode) }
                            val plan = if (page == StudyPage.PREVIEW || page == StudyPage.FOLLOW) walk?.plan ?: example
                                else example
                            val follow = { open(StudyPage.FOLLOW) }
                            val home = page == StudyPage.DAY || page == StudyPage.DISCOVERY
                            key(page) {
                                when (page) {
                                    StudyPage.PREVIEW -> StudyPlanner(plan, exit, follow)
                                    StudyPage.SAVED -> StudySavedTrip(plan, exit, follow)
                                    StudyPage.DAY, StudyPage.DISCOVERY -> StudyHome(book, page, ::open)
                                    else -> StudyGuidance(plan, step, heading, { heading = it }) { open(StudyPage.PREVIEW) }
                                }
                            }
                            BookOverlay(book, onHome = home)
                        }
                    }
                }
            }
            if (controls.options) StudyOptions(controls, dark) {
                appearance = if (dark) AppAppearance.LIGHT else AppAppearance.DARK
            }
            if (controls.sources) InkDialog(
                onDismissRequest = { controls.sources = false },
                title = { Text("地图来源") },
                text = { if (isLiveMap) LiveSources(controls.status) else Text("全球概览由 MapLibre 绘制。街道、线路、参考图和位置由本机生成，仅供离线验证。") },
                confirmButton = { DialogAction("关闭", { controls.sources = false }, primary = true) },
            )
            if (controls.privacy) InkDialog(
                onDismissRequest = { if (agreed == null) decide(false) else controls.privacy = false },
                title = { Text("大陆街道底图") },
                text = { BaiduConsentDetails(
                    if (isLiveMap) STREET_QUESTION else "允许用自建数据演示街道切换吗？这个独立包不能联网。此选择不授权算路或定位，可随时撤回。") },
                confirmButton = { DialogAction(if (agreed == true) "保留同意" else if (isLiveMap) "同意使用" else "同意演示", { decide(true) },
                    Modifier.testTag("page-agree"), primary = true) },
                dismissButton = { DialogAction(if (agreed == true) "撤回" else "拒绝", { decide(false) },
                    Modifier.testTag("page-deny")) },
            )
        }
    }
}

@Composable
private fun StudyBar(
    page: StudyPage, controls: PageControls, open: (StudyPage) -> Unit, exit: () -> Unit, step: Int,
    advance: () -> Unit, heading: Boolean, turn: () -> Unit, book: Book,
) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            TextButton({ menu = true }, Modifier.testTag("page-menu")) { Text(page.title + " ▾") }
            DropdownMenu(menu, { menu = false }) {
                for (choice in StudyPage.entries) DropdownMenuItem(
                    text = { Text(choice.title) }, onClick = { menu = false; open(choice) },
                    modifier = Modifier.testTag("page-" + choice.name),
                )
                HorizontalDivider()
                DropdownMenuItem(text = { Text("回到单点样例") }, onClick = { menu = false; exit() })
            }
        }
        val status = controls.status
        val failed = status.reason == Reason.TIMEOUT || status.reason == Reason.FAILED || status.reason == Reason.ALIGNMENT
        val retry = if (failed) Modifier.clickable(onClickLabel = "重试地图") { controls.current?.retry() } else Modifier
        Column(Modifier.weight(1f).then(retry)) {
            // A different mix of CJK and Latin glyphs can change text height by a pixel. Feedback
            // from a map state label must never resize that map or invalidate a pending tap.
            val label = MaterialTheme.typography.labelSmall
            val height = with(LocalDensity.current) { label.lineHeight.toDp() * 2 } + 4.dp
            Text(status.label(), Modifier.height(height).testTag("page-status"), style = label, maxLines = 2)
            if (isLiveMap) TrialAttribution(status) { controls.sources = true }
            else Text(if (failed) "离线 · 点此重试" else "自建示意 · 离线", style = label, color = LocalAppColors.current.inkMuted)
        }
        val switch = LocalLiveSwitch.current
        Switch(controls.master, { on ->
            controls.switch(on)
            switch?.value = on
        }, Modifier.testTag("page-master"))
        TextButton({ controls.options = true }, Modifier.testTag("page-options")) { Text("选项") }
    }
    if (page == StudyPage.DISCOVERY) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            val labels = listOf("田子坊", "下北泽", "沼津", "香港", "台北", "东亚") +
                if (isLiveMap) SampleScene.cities.keys else emptySet()
            for (name in labels) {
                TextButton({
                    if (name == "东亚") book.discovery.fitAll()
                    else book.discovery.showAt(requireNotNull(SampleScene.find(name)).center)
                }, Modifier.testTag("go-$name")) { Text(name) }
            }
        }
    } else if (page in listOf(StudyPage.FOLLOW, StudyPage.DRIVE, StudyPage.CYCLE, StudyPage.TRANSIT)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("模拟位置 ${step + 1} / 7", Modifier.testTag("page-step"), style = MaterialTheme.typography.labelMedium)
            TextButton(advance, Modifier.testTag("page-next")) { Text("前进一段") }
            TextButton(turn, Modifier.testTag("page-turn")) { Text(if (heading) "正北朝上" else "朝向跟随") }
        }
    }
}

@Composable
private fun StudyOptions(controls: PageControls, dark: Boolean, theme: () -> Unit) {
    val close = { controls.options = false }
    InkDialog(
        onDismissRequest = close,
        title = { Text(if (isLiveMap) "大陆街道自动切换" else "离线切换实验") },
        text = {
            Column {
                Text(if (isLiveMap) "启用后，大陆街区使用百度地图。倾斜、空白取点和未经验证的出行模式保持全球图。"
                    else "顶部总开关默认关闭。仅模拟街道切换，倾斜与空白选点使用全球图。")
                for ((scene, label) in sceneLabels) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f))
                        Switch(scene in controls.scenes, { controls.toggle(scene) }, Modifier.testTag("gate-" + scene.name),
                            enabled = scene in controls.allowed)
                    }
                }
                if (!isLiveMap) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("模拟街道超时", Modifier.weight(1f))
                    Switch(controls.slow, { controls.slow = it }, Modifier.testTag("page-slow"))
                }
                Row {
                    TextButton({ close(); controls.privacy = true }, Modifier.testTag("page-privacy")) { Text("隐私") }
                    TextButton({ close(); controls.current?.retry() }, Modifier.testTag("page-retry")) { Text("重试") }
                    TextButton({ close(); theme() }, Modifier.testTag("page-theme")) { Text(if (dark) "浅色" else "深色") }
                }
            }
        },
        confirmButton = { DialogAction("完成", close, Modifier.testTag("page-done"), primary = true) },
    )
}
