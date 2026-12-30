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
    const val ROUTES = "路线"
    const val PRIVACY = "隐私"
    const val ANALYTICS = "匿名使用统计"
    const val CRASH_REPORTS = "崩溃报告"
    const val NAVIGATION = "导航"
    const val BACKGROUND_NAV = "后台导航"
    const val BACKGROUND_ALLOWED = "已允许"
    const val OPEN_SYSTEM_SETTINGS = "去系统设置"
    const val PLACES = "地点"
    const val UPDATE_PLACES = "更新地点"
    const val PLACES_UPDATING = "正在更新"
    const val PLACES_UNFINISHED = "没更新完，点按继续"
    const val PLACES_NO_NETWORK = "没连上，点按重试"
    const val PLACES_FAILED = "没能更新，点按重试"
    const val PLACES_NOT_KEPT = "没能存下来，请清理存储空间"
    const val ABOUT = "关于"
    const val SOURCES = "数据来源"
    const val LICENSES = "开源许可"
    const val PRIVACY_POLICY = "隐私政策"
    const val OPEN_FAILED = "没能打开系统设置"

    /** Under a change the phone could not keep, beside the old state. */
    const val NOT_KEPT = DraftCopy.SAVE_FAILED
    const val BAIDU_LOCATION = "在中国大陆用百度定位"
    const val BAIDU_LOCATION_TITLE = "用百度定位吗"
    const val BAIDU_LOCATION_BODY = "在中国大陆，百度网络定位会使用位置、附近的 Wi-Fi 和基站信息，以及必要的设备和网络信息，帮助在室内定位。拒绝后仍可用系统定位，可随时在设置中关闭"
    const val BAIDU_LOCATION_AGREE = "同意并使用"
    const val BAIDU_LOCATION_DECLINE = "不用"
    const val LOCATION_CHECK = "定位检查"
    const val LOCATION_CHECK_RUNNING = "正在检查，最多要等 20 秒"
    const val LOCATION_CHECK_FAILED = "检查没能完成，请再试一次"
    const val LOCATION_CHECK_AGAIN = "重新检查"
    const val LOCATION_CHECK_COPY = "复制详情"
    const val LOCATION_CHECK_COPY_FAILED = "没能复制，可以长按详情来选中"
    const val LOCATION_CHECK_DETAILS = "详情"
    const val LOCATION_CHECK_PRIVACY = "结果和最近 3 小时的定位记录都不含经纬度，不会上传"
    const val LOCATION_CHECK_NO_PERMISSION = "还没有定位权限，允许后接着检查"
    const val LOCATION_CHECK_REFUSED = "没有得到定位权限，请在系统设置里允许定位"
    const val LOCATION_CHECK_ALLOW = "允许定位"
    const val LOCATION_CHECK_OFF = "系统定位已关闭，打开后接着检查"
    const val LOCATION_CHECK_NETWORK_WORKS = "这里不靠卫星也能定位"
    const val LOCATION_CHECK_APPROXIMATE = "只允许了模糊定位，卫星定位没有检查，改成精确定位后再试"
    const val LOCATION_CHECK_SATELLITE_ONLY = "这里只有卫星定位有结果，可以在系统设置里打开位置信息精确度和 Wi-Fi 扫描后再试"
    const val LOCATION_CHECK_NOTHING = "这里拿不到位置，可以在系统设置里打开位置信息精确度和 Wi-Fi 扫描后再试"
    const val SOURCES_VALUE = "anitabi · Bangumi"
    const val SOURCE_ANITABI = "anitabi 巡礼地点 · CC BY-NC-SA 4.0"
    const val SOURCE_BANGUMI = "Bangumi 作品资料"
    const val SOURCE_MAPBOX = "© Mapbox 地图"
    const val SOURCE_OSM = "© OpenStreetMap 贡献者"
    const val SOURCE_GOOGLE = "Google 路线"
    const val SOURCE_BAIDU = "百度地图路线"
    const val SOURCE_BAIDU_LOCATION = "百度定位"
    const val SOURCE_TRANSITOUS = "Transitous 日本公交"
    const val SOURCE_FIREBASE = "Firebase 匿名登录和统计"
    const val NO_WEB_APP = "没有能打开网页的应用"

    /** [checkedAt] is a day and a time, as 今天 14:05. */
    fun placesCurrent(checkedAt: String) = "已是最新 · $checkedAt"

    /** About page only: the copy style check lets no other text say this word. */
    fun version(name: String) = "版本 $name"
}

/** The update row under About. The release number says which one; the word for version stays out of copy. */
object UpdateCopy {
    const val CHECK = "检查更新"
    const val CHECKING = "正在检查"
    const val LATEST = "已是最新"
    const val CHECK_FAILED = "更新检查失败，点按重试"
    const val DOWNLOAD_FAILED = "没下完，点按继续"
    const val BROKEN_DOWNLOAD = "文件不完整，点按重下"
    const val NOT_INSTALLABLE = "安装包不能覆盖当前应用"
    const val NO_SPACE = "存储空间不够"
    const val INSTALLER_UNAVAILABLE = "没能打开系统安装程序"

    fun available(release: String, megabytes: Long) = "$release 可下载 · $megabytes MB"
    fun downloading(percent: Int) = "正在下载 $percent%"
    fun transfer(percent: Int, bytes: Long, speed: Long): String {
        fun size(value: Long) = when {
            value < 1000L -> "$value B"
            value < 1_000_000L -> "${value / 1000} KB"
            else -> "${value / 1_000_000}.${value / 100_000 % 10} MB"
        }
        val progress = if (percent == 0) "已下载 ${size(bytes)}" else "$percent% · ${size(bytes)}"
        return if (speed > 0) "$progress · ${size(speed)}/s" else progress
    }
    fun ready(release: String) = "$release 可以安装"
}

object WelcomeCopy {
    /** CI cold-launch checks look for this label; keep it on the first screen. */
    const val LABEL = "初次使用设置"
    const val TITLE = "巡礼手帳"
    const val BODY = "在地图上找到动画里的地方，排好路线再出发"
    const val ALLOW = "允许定位并开始"
    const val SKIP = "先不用定位"
}

object PermissionCopy {
    const val BACKGROUND_TIP = "锁屏后也要继续导航，请在系统设置里允许后台运行"
    const val NAV_LOCATION = "开始导航需要定位权限"
    const val NOT_NOW = "以后再说"
}
