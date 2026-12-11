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
    const val AMAP_PRIVACY = "高德地图隐私政策"
    const val AMAP_AGREED = "已同意"
    const val AMAP_NOT_AGREED = "未同意"
    const val REVOKE = "撤回同意"
    const val REVOKE_TITLE = "撤回高德隐私政策同意？"
    const val REVOKE_BODY = "撤回后，中国大陆的地图不再显示"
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
    const val AGREE = "同意"
    const val AGREE_TITLE = "同意高德隐私政策？"
    const val OPEN_FAILED = "没能打开系统设置"
    const val SOURCES_VALUE = "anitabi · Bangumi"
    const val SOURCE_ANITABI = "anitabi · CC BY-NC-SA 4.0"
    const val SOURCE_BANGUMI = "Bangumi"
    const val SOURCE_GOOGLE = "Google 地图与路线"
    const val SOURCE_AMAP = "高德地图"
    const val SOURCE_FIREBASE = "Firebase"

    /** About page only; the copy style check leaves this one out on purpose. */
    fun version(name: String) = "版本 $name"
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
    const val HANDOFF_BOTH = "需要精确定位，还要打开悬浮窗或导航通知"
    const val HANDOFF_FINE_AMAP = "高德地图分段导航需要精确定位"
    const val HANDOFF_FINE_JAPAN = "日本公交分段导航需要精确定位"
    const val HANDOFF_FINE = "分段导航需要精确定位"
    const val HANDOFF_CONTROL = "请打开悬浮窗或导航通知"
    const val CONTROL_AMAP = "通知现在看不到，请允许悬浮窗来控制高德地图分段导航"
    const val CONTROL_JAPAN = "通知现在看不到，请允许悬浮窗来控制日本公交导航"
    const val CONTROL = "通知现在看不到，请允许悬浮窗来控制分段导航"
    const val START_FAILED_AMAP = "高德地图分段导航没能开始"
    const val START_FAILED_JAPAN = "日本公交分段导航没能开始"
    const val START_FAILED = "分段导航没能开始"
    const val NOT_NOW = "以后再说"
}
