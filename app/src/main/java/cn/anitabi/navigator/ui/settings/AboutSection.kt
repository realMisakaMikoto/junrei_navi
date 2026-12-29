package cn.anitabi.navigator.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.RowGroup
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.SettingRow
import cn.anitabi.navigator.ui.design.ValueRow
import cn.anitabi.navigator.update.UpdateState

internal const val REPOSITORY_URL = "https://github.com/realMisakaMikoto/junrei_navi/blob/main"
private const val LICENSE_URL = "$REPOSITORY_URL/LICENSE"
private const val PRIVACY_URL = "$REPOSITORY_URL/PRIVACY.md"

/** Where each data source's terms live; the anitabi licence needs its attribution kept visible. */
private val Sources = listOf(
    SettingsCopy.SOURCE_ANITABI to "https://github.com/anitabi/anitabi.cn-document/blob/main/api.md",
    SettingsCopy.SOURCE_BANGUMI to "https://bangumi.github.io/api/",
) + MapSources + listOf(
    SettingsCopy.SOURCE_GOOGLE to "https://developers.google.com/maps/documentation/routes",
    SettingsCopy.SOURCE_BAIDU to "https://lbsyun.baidu.com/docs/android/androidsdk/index",
    SettingsCopy.SOURCE_BAIDU_LOCATION to "https://lbsyun.baidu.com/docs/android/android-locsdk/index",
    SettingsCopy.SOURCE_TRANSITOUS to "https://transitous.org/sources/",
    SettingsCopy.SOURCE_FIREBASE to "https://firebase.google.com/",
) + PlaceSources

/** Which release this is, whether there is a newer one, and whose data and terms it stands on. */
@Composable
internal fun AboutSection(update: UpdateState, onUpdate: (() -> Unit)?) {
    var sourcesOpen by rememberSaveable { mutableStateOf(false) }
    SectionTitle(SettingsCopy.ABOUT)
    RowGroup {
        ValueRow(SettingsCopy.version(BuildConfig.VERSION_NAME))
        if (onUpdate != null) UpdateRow(update, onUpdate)
        SettingRow(SettingsCopy.SOURCES, onClick = { sourcesOpen = true }, value = SettingsCopy.SOURCES_VALUE)
        LinkRow(SettingsCopy.LICENSES, LICENSE_URL)
        LinkRow(SettingsCopy.PRIVACY_POLICY, PRIVACY_URL)
    }
    if (sourcesOpen) SourcesDialog(SettingsCopy.SOURCES, Sources, onClose = { sourcesOpen = false })
}
