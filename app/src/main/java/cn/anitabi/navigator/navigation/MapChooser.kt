package cn.anitabi.navigator.navigation

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LifecycleResumeEffect
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.security.writeNow
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.ChoiceRow
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.SettingRow
import cn.anitabi.navigator.ui.design.TextAction

/** Device-local. A provider recorded in a trip never becomes a preference. */
internal class MapPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("external_map", Context.MODE_PRIVATE)
    fun saved(): String? = prefs.getString("default_package", null)
    fun save(pkg: String?): Boolean = prefs.writeNow("default_package", pkg)
}

internal fun Context.launchChoice(target: MapTarget, choice: MapChoice): Boolean {
    if (!openExternalMap(target, choice.option)) return false
    if (choice.remember && !MapPreferences(this).save(choice.option.packageName)) {
        Toast.makeText(this, "没能保存默认地图", Toast.LENGTH_SHORT).show()
    }
    return true
}

/** Mounted only after an explicit open action. Never launch from an error or a restored plan. */
@Composable
internal fun OpenMap(target: MapTarget, close: () -> Unit) {
    val context = LocalContext.current
    var attempt by remember(target) { mutableIntStateOf(0) }
    SelectMap(target, attempt, close) { choice ->
        if (context.launchChoice(target, choice)) close() else attempt++
    }
}

@Composable
internal fun SelectMap(
    target: MapTarget,
    attempt: Int,
    close: () -> Unit,
    choose: (MapChoice) -> Unit,
) {
    val context = LocalContext.current
    val options = remember(target, attempt) { context.availableMaps(target) }
    val saved = remember(target, attempt) { MapPreferences(context).saved() }
    val automatic = defaultMap(options, saved).takeIf { attempt == 0 }
    if (automatic != null) {
        LaunchedEffect(target, automatic) { choose(MapChoice(automatic, false)) }
        return
    }
    MapChooserDialog(
        target, options, close, choose,
        warning = when {
            attempt > 0 -> "打开失败，请重新选择地图"
            saved != null -> "默认地图不可用，请重新选择"
            else -> null
        },
    )
}

@Composable
internal fun MapChooserDialog(
    target: MapTarget,
    options: List<MapOption>,
    close: () -> Unit,
    choose: (MapChoice) -> Unit,
    warning: String? = null,
) {
    val context = LocalContext.current
    var selected by remember(target, options) { mutableStateOf(options.firstOrNull()) }
    val current = selected
    InkDialog(
        onDismissRequest = close,
        title = { Text("选择地图") },
        text = {
            Column {
                if (warning != null) Notice(warning, warning = true)
                if (options.isEmpty()) Text("没有能打开这个地点的地图，可复制后自行搜索")
                options.forEach { option ->
                    ChoiceRow(
                        option.label, option == current, { selected = option },
                        Modifier.testTag("map-option-" + option.packageName), framed = true,
                        subtitle = if (option.viewOnly) "仅查看地点" else null,
                    )
                }
                TextAction(if (target.destination == null) "复制搜索词" else "复制目的地", {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard.setPrimaryClip(ClipData.newPlainText("地点", target.copyText))
                    close()
                }, Modifier.fillMaxWidth())
                if (current != null) TextAction(CommonCopy.CANCEL, close, Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            if (current == null) DialogAction(CommonCopy.CANCEL, close)
            else DialogAction("仅本次", { choose(MapChoice(current, false)) }, primary = true)
        },
        dismissButton = {
            if (current != null) DialogAction("始终使用", { choose(MapChoice(current, true)) })
        },
    )
}

@Composable
internal fun DefaultMapSetting() {
    val context = LocalContext.current
    val prefs = remember(context) { MapPreferences(context) }
    var options by remember { mutableStateOf(emptyList<MapOption>()) }
    var selected by remember { mutableStateOf(prefs.saved()) }
    var open by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        options = context.availableMaps(MapTarget("地图", GeoPoint(0.0, 0.0), TravelMode.WALK))
        selected = prefs.saved()
        onPauseOrDispose { }
    }
    fun change(pkg: String?) {
        failed = !prefs.save(pkg)
        if (!failed) {
            selected = pkg
            open = false
        }
    }
    val current = options.firstOrNull { it.packageName == selected }
    SettingRow("默认地图", { open = true }, value = current?.label ?: "每次询问")
    if (open) InkDialog(
        onDismissRequest = { open = false },
        title = { Text("默认地图") },
        text = {
            Column {
                if (failed) Notice("没能保存默认地图", warning = true)
                ChoiceRow("每次询问", current == null, { change(null) }, Modifier.testTag("map-clear"), framed = true)
                options.forEach { option ->
                    ChoiceRow(option.label, option == current, { change(option.packageName) }, framed = true,
                        subtitle = if (option.viewOnly) "仅查看地点" else null)
                }
                if (options.isEmpty()) Text("没有找到可用的地图")
            }
        },
        confirmButton = { DialogAction(CommonCopy.CANCEL, { open = false }) },
    )
}
