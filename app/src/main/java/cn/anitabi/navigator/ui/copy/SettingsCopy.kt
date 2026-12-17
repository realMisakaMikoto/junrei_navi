package cn.anitabi.navigator.ui.copy

/** Settings, first run and permission prompts. */
object SettingsCopy {
    const val TITLE = "设置"
    const val LOOK = "外观"
    const val FOLLOW_SYSTEM = "跟随系统"
    const val LIGHT = "浅色"
    const val DARK = "深色"
    const val MAP = "地图"
    const val SHOW_SCREENSHOTS = "地图上显示作品封面"
    const val PRIVACY = "隐私"
    const val ANALYTICS = "匿名使用统计"
    const val CRASH_REPORTS = "崩溃报告"
    const val NAVIGATION = "导航"
    const val BACKGROUND_NAV = "后台导航"
    const val OPEN_SYSTEM_SETTINGS = "去系统设置"
    const val PLACES = "地点"
    const val UPDATE_PLACES = "更新地点"
    const val ABOUT = "关于"
    const val SOURCES = "数据来源"
    const val LICENSES = "开源许可"
    const val PRIVACY_POLICY = "隐私政策"
    const val OPEN_FAILED = "没能打开系统设置"
    const val SOURCES_VALUE = "anitabi · Bangumi"
    const val SOURCE_ANITABI = "anitabi · CC BY-NC-SA 4.0"
    const val SOURCE_BANGUMI = "Bangumi"
    const val SOURCE_MAPBOX = "© Mapbox 地图"
    const val SOURCE_OSM = "© OpenStreetMap 贡献者"
    const val SOURCE_GOOGLE = "Google 路线"
    const val SOURCE_AMAP = "高德路线"
    const val SOURCE_TRANSITOUS = "Transitous 日本公交"
    const val SOURCE_FIREBASE = "Firebase"

    /** About page only; the copy style check leaves this one out on purpose. */
    fun version(name: String) = "版本 $name"
}

/** The update row under About. The release number says which one; the word for version stays out of copy. */
object UpdateCopy {
    const val CHECK = "检查更新"
    const val CHECKING = "正在检查"
    const val LATEST = "已是最新"
    const val CHECK_FAILED = "没能连上 GitHub"
    const val DOWNLOAD_FAILED = "没下完，点按继续"
    const val BROKEN_DOWNLOAD = "文件不完整，点按重下"
    const val NOT_INSTALLABLE = "安装包不能覆盖当前应用"
    const val NO_SPACE = "存储空间不够"
    const val INSTALLER_UNAVAILABLE = "没能打开系统安装程序"

    fun available(release: String, megabytes: Long) = "$release 可下载 · $megabytes MB"
    fun downloading(percent: Int) = "正在下载 $percent%"
    fun ready(release: String) = "$release 可以安装"
}

object WelcomeCopy {
    /** CI cold-launch checks look for this label; keep it on the first screen. */
    const val LABEL = "初次使用设置"
    const val TITLE = "巡礼手帳"
    const val BODY = "在地图上找到动画里的地方，排好路线再出发"
    const val ALLOW = "允许定位并开始"
    const val SKIP = "先不用定位"
    const val SAVE_FAILED = "没能保存设置，请清理存储空间后重试"
}

object PermissionCopy {
    const val BACKGROUND_TIP = "锁屏后也要继续导航，请在系统设置里允许后台运行"
    const val NAV_LOCATION_AND_NOTIFICATIONS = "开始导航需要定位和通知权限"
    const val NAV_LOCATION = "开始导航需要定位权限"
    const val NAV_NOTIFICATIONS = "锁屏后继续导航需要通知权限"
    const val NOT_NOW = "以后再说"
}
