package cn.anitabi.navigator.ui.copy

import cn.anitabi.navigator.core.model.MapProvider

/** Why the map cannot show where the user is. One sentence each. */
object MessageCopy {
    const val NO_LOCATION = "暂时拿不到位置，地下和室内可以在系统设置里打开网络定位"
    const val EARLIER_LOCATION = "现在拿不到新位置，地图上是几分钟前的位置"
    const val LOCATION_OFF = "系统定位已关闭，请在系统设置里打开"
    const val NEED_LOCATION_PERMISSION = "需要定位权限才能显示你的位置"
}

/** Why a route could not be planned, and what still works or what to try next. */
object RouteErrorCopy {
    const val SIGN_IN = "路线服务匿名登录失败，请稍后重试"
    const val BAD_REQUEST = "时间或地点有问题，请检查后重试"
    const val RATE_LIMITED = "查询太频繁，请稍后再试"
    const val UPSTREAM = "地图服务暂时不可用，请稍后再试"
    const val MIXED_MAPS = "起点和所有地点要在同一张地图的范围里"
    const val MIXED_TRANSIT = "日本和日本以外的地点不能放进同一个公交行程"
    const val REGION_UNKNOWN = "没能判断这些地点所在的地区，路线没有查询"
    const val REGION_OUTDATED = "地区资料需要更新，请更新应用后重试"
    const val REGION_DATA = "地区资料读不出来，请重新安装应用后再试"
    const val UPGRADE = "请更新应用后再查询路线"
    const val SERVICE_DOWN = "路线服务暂时不可用，行程和导航进度都还在"
    const val BAD_RESPONSE = "路线服务返回的内容读不出来，请稍后再试"
    const val FAILED = "路线查询失败，请稍后再试"

    /** A transport failure: name the route service and a network that may be blocked. */
    const val NETWORK = "连不上路线服务，当前网络可能被拦截，请换个网络再试"
    const val OFFLINE = "手机没有连上网络，联网后再试"
    const val NO_TRANSIT_RIDE = "公交查询没有返回乘车路线，不会把全程步行当作公交；部分线路可能还没有收录"
    const val UNREACHABLE = "有一段路走不通"
    const val NEED_LOCATION = "从当前位置出发需要定位权限"
    const val NO_LOCATION = "到窗边或室外再试一次"
    const val CHANGED = "这个行程刚刚有变化，请返回后再试"
    const val NOT_SAVED = "路线查到了，但没能存下来，请清理存储空间后再试"
    const val TRANSIT_PAST = "公交最多只能查过去 7 天"
    const val TRANSIT_FUTURE = "公交最多只能查未来 100 天"
    const val DETAILS = "详情"
    const val NO_DETAILS = "没有路线详情"
    const val START = "起点"
    const val END = "终点"

    /**
     * The official server refused, and [asked] was to plan the route. Google routes are limited for
     * each phone by the day and for everyone by the month, AMap's for everyone by the day and by the
     * month. A user's own key or server has its own sentence in [KeyCopy].
     */
    internal fun quota(asked: MapProvider?, resets: QuotaResets): String {
        val back = when (asked) {
            MapProvider.GOOGLE -> resets.either("这台手机每天的次数", "大家每月共用的次数")
            MapProvider.AMAP, MapProvider.BAIDU -> resets.either("大家每天共用的次数", "每月共用的次数")
            else -> resets.either("每天的次数", "每月的次数")
        }
        return "路线查询次数用完了，$back；也可以改用自己的 Key"
    }

    fun segment(number: Int, count: Int) = "第 $number/$count 段在这个时间找不到公交或步行路线，请换个时间、顺序或出行方式"
    fun segmentMissing(number: Int, count: Int) = "第 $number/$count 段找不到公交或步行路线"
    fun latitude(value: String) = "纬度 $value"
    fun longitude(value: String) = "经度 $value"
}

/** Saving and restoring the planner's settings between visits. */
object DraftCopy {
    const val RESTORING_TITLE = "恢复路线设置"

    /** The offline recovery check taps this; keep it in step with the script. */
    const val BACK_HOME = "返回首页"
    const val SAVE_FAILED = "改动没能保存，请清理存储空间后重试"
    const val SELECTION_SAVE_FAILED = "改动没能保存，请清理存储空间后再试一次"
    const val CORRUPT = "路线设置读不出来，请返回首页重新选择，已保存的行程不受影响"
    const val UNSUPPORTED = "这份路线设置来自旧的应用，请返回首页重新选择"
    const val UNREADABLE = "路线设置读不出来，请返回首页并检查存储空间"
    const val MISSING = "没有找到要恢复的路线设置，请返回首页重新选择"
    const val HAS_PROGRESS = "这个行程已经开始导航，请到行程页继续"
    const val SAVED_BODY = "地点、顺序和设置不变，重新查询路线"
}

/** Screenshot states. Failures keep the place on the map; only the picture is missing. */
object ImageCopy {
    const val NONE = "暂无图片"
    const val LOADING = "正在加载图片"
    const val RETRY_ICON = "图片加载失败，重试"
    const val RETRY = "重试图片"
    const val UNAVAILABLE = "这张图片暂时不可用"
    const val REFUSED = "图片暂时打不开，请稍后重试"
    const val NETWORK = "图片连接失败，请检查网络后重试"
    const val DECODE = "这张图片打不开"
    const val UNKNOWN = "图片暂时无法加载"
    const val VIEWER = "地点截图"
    const val CLOSE_VIEWER = "关闭图片"
    const val FULL = "加载原图"
}

/** Shown in place of a map that could not start. */
object MapCopy {
    const val LOADING = "正在加载地图…"
    const val MAP_DOWN = "地图暂时无法加载"
    const val KEPT = "地点、行程和导航进度都还在，请稍后重试"

    /** The mark in the corner of the map and what it opens. */
    const val SOURCES = "地图数据来源"

    /** For screen readers, which need one finger for themselves. */
    const val MAP = "地图，用两个手指拖动来移动，捏合来缩放"
}

/** Rides and the walks between them, in the route preview and while navigating. */
object TransitCopy {
    const val TITLE = "公交路线"

    /** Heads the times of a trip where the phone shows another time than its places do. */
    const val TITLE_THERE = "公交路线 · 当地时间"
    const val WHOLE_TRIP = "步行和换乘"
    const val STOPS = "地点"
    const val RIDES = "乘车"
    const val NEXT_STOP = "下一个地点"
    const val BACK_TO_START = "回到起点"
    const val WALK = "步行"
    const val REALTIME = "实时"

    /** Said only of a ride that is followed on its way. */
    const val ON_TIME = "准点"
    const val TRANSIT = "公共交通"
    const val TAXI = "打车"
    const val CANCELLED = "这班车取消了，请重新查询"
    const val SHOW_DETAILS = "查看详情"
    const val HIDE_DETAILS = "收起详情"
    const val SUBWAY = "地铁"
    const val LIGHT_RAIL = "轻轨"
    const val TRAM = "有轨电车"
    const val MONORAIL = "单轨电车"

    /** Commuter trains and express trains alike, in Japan as on the mainland. */
    const val TRAIN = "列车"
    const val COACH = "长途巴士"
    const val BUS = "公交"
    const val FERRY = "轮渡"
    const val CABLE_CAR = "缆车"

    /** Stands over the stops of a ride where nobody says how many they are. */
    const val STOPS_ON_THE_WAY = "途经各站"

    fun leaves(clock: String) = "$clock 出发"
    fun count(n: Int) = "$n 个"
    fun towards(direction: String) = "开往 $direction"
    fun rides(n: Int) = "$n 段"
    fun moreRides(n: Int) = "另有 $n 段"
    fun goTo(destination: String) = "前往 $destination"
    fun about(duration: String, distance: String?) = listOfNotNull("约 $duration", distance).joinToString(" · ")

    /** The stop to get off at is one of them, as the route services count. */
    fun rideStops(n: Int) = "坐 $n 站"
    fun late(minutes: Int, planned: String) = "晚点 $minutes 分，原定 $planned"
    fun early(minutes: Int, planned: String) = "提早 $minutes 分，原定 $planned"
    fun lateBy(minutes: Int) = "晚 $minutes 分"
    fun earlyBy(minutes: Int) = "早 $minutes 分"

    /** Heads a trip with times that the app has worked out itself. */
    const val ESTIMATED = "带“约”的是估算时间，没算等车"

    /** Mainland trains are booked, and the route service names just one of them. */
    const val EXAMPLE_TRAIN = "这是参考车次，班次请以 12306 为准"

    fun roughly(clock: String) = "约 $clock"
    fun firstRide(clock: String) = "首班 $clock"
    fun lastRide(clock: String) = "末班 $clock"

    /** The next rides of the same line. */
    fun later(clocks: String) = "之后还有 $clocks"
    fun waitAtMost(duration: String) = "最多等 $duration"
    fun entrance(name: String) = "从 $name 进站"
    fun exit(name: String) = "从 $name 出站"

    /** When the railway last changed what it says about a disruption. */
    fun updated(clock: String) = "$clock 更新"
}
