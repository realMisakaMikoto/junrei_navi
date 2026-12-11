package cn.anitabi.navigator.ui.copy

/** Messages the home card and search show when loading goes wrong. One sentence each. */
object MessageCopy {
    const val NO_LOCATION = "暂时拿不到位置，可以走到窗边或室外再试"
    const val LOCATION_OFF = "系统定位已关闭，请在系统设置里打开"
    const val NEED_LOCATION_PERMISSION = "需要定位权限才能显示你的位置"
    const val ENTER_NAME = "请输入作品名"
    const val TWO_STOPS = "至少选 2 个地点才能规划路线"
    const val NO_PLACES = "这部作品还没有巡礼地点"
    const val RATE_LIMITED = "访问太频繁，请稍后再试"
    const val FORBIDDEN = "当前网络被拒绝访问，请换个网络再试"
    const val OFFLINE = "没有网络，只能看打开过的作品"
    const val SERVER = "地点服务暂时不可用，请稍后再试"
    const val BAD_DATA = "地点服务返回的内容读不出来，请稍后再试"
    const val HTTP = "地点没能加载，请稍后再试"
    const val FAILED = "加载失败，请稍后再试"
}

/** Why a route could not be planned, and what still works or what to try next. */
object RouteErrorCopy {
    const val SIGN_IN = "没能连上路线服务，请检查网络后重试"
    const val BAD_REQUEST = "时间或地点有问题，请检查后重试"

    /** The allowance is shared by everyone who uses the app; it is not a per-person limit. */
    const val QUOTA = "这个月大家共用的路线查询次数用完了，下个月恢复，不会产生费用"
    const val RATE_LIMITED = "查询太频繁，请稍后再试"
    const val UPSTREAM = "地图服务暂时不可用，请稍后再试"
    const val MIXED_MAPS = "起点和所有地点要在同一张地图的范围里"
    const val MIXED_TRANSIT = "日本和日本以外的地点不能放进同一个公交行程"
    const val REGION_UNKNOWN = "没能判断这些地点所在的地区，路线没有查询"
    const val REGION_OUTDATED = "地区资料需要更新，请更新应用后重试"
    const val AMAP_CONSENT = "先在设置里同意高德隐私政策，再规划中国大陆的路线"
    const val GOOGLE_UNAVAILABLE = "Google 地图暂时不可用"
    const val UPGRADE = "请更新应用后再查询路线"
    const val SERVICE_DOWN = "路线服务暂时不可用，行程和导航进度都还在"
    const val BAD_RESPONSE = "路线服务返回的内容读不出来，请稍后再试"
    const val FAILED = "路线查询失败，请稍后再试"

    /** A transport failure: name the route service and a network that may be blocked. */
    const val NETWORK = "连不上路线服务，当前网络可能被拦截，请换个网络再试"
    const val NO_TRANSIT_RIDE = "公交查询没有返回乘车路线，不会把全程步行当作公交；日本的部分公交不在 Google 路线服务里"
    const val TIME_WINDOW = "请选择现在到 100 天内的时间"
    const val UNREACHABLE = "有一段路走不通"
    const val NEED_LOCATION = "从当前位置出发需要定位权限"
    const val NO_LOCATION = "暂时拿不到当前位置，请检查系统定位开关"
    const val TRANSIT_PAST = "公交最多只能查过去 7 天"
    const val TRANSIT_FUTURE = "公交最多只能查未来 100 天"
    const val TERMS_FAILED = "打不开 Google 导航条款，请重新打开应用后再试"
    const val DETAILS = "详情"
    const val AMAP_FALLBACK_BODY = "也可以按现在的顺序在高德地图里逐段打开，这里不会显示路线、距离和时间"
    const val AMAP_FALLBACK = "按现在的顺序在高德地图打开"
    const val NO_DETAILS = "没有路线详情"
    const val START = "起点"
    const val END = "终点"
    const val OPEN_GOOGLE_BODY = "会用公交模式打开 Google 地图，起点和终点填这两个坐标"
    const val OPEN_GOOGLE_FAILED = "打不开 Google 地图，请先安装能打开地图链接的应用"
    const val OPEN_GOOGLE = "在 Google 地图查看"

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
    const val LINK_FAILED = "行程已保存，但这份设置没能关联上，请清理存储空间后重试"
    const val HAS_PROGRESS = "这个行程已经开始导航，请到行程页继续"
    const val SAVED_BODY = "地点、顺序和设置不变，重新查询路线"
    const val BACK_TRIPS = "返回行程"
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
    const val AMAP_DOWN = "高德地图暂时无法加载"
    const val GOOGLE_DOWN = "Google 地图暂时无法加载"
    const val KEPT = "地点、行程和导航进度都还在，请稍后重试"
    const val AMAP_NOT_READY = "高德地图还没准备好，所以没有显示"
}

/** The transit timeline in the route preview. */
object TransitCopy {
    const val TITLE = "公交路线"
    const val WHOLE_TRIP = "步行和换乘"
    const val TOTAL_TIME = "总用时"
    const val STOPS = "地点"
    const val RIDES = "乘车"
    const val NEXT_STOP = "下一个地点"
    const val BACK_TO_START = "回到起点"
    const val WALK = "步行"
    const val WALK_LINK = "步行接驳"
    const val REALTIME = "实时"
    const val TRANSIT = "公共交通"
    const val CANCELLED = "这班车取消了，请重新查询"
    const val SHOW_DETAILS = "查看详情"
    const val HIDE_DETAILS = "收起详情"
    const val SUBWAY = "地铁"
    const val TRAM = "有轨电车"
    const val RAIL = "铁路"
    const val BUS = "公交"
    const val FERRY = "轮渡"

    /** Google asks apps to say that its walking and cycling routes are still in beta. */
    const val BETA_NOTICE = "Google 地图的步行和骑行路线仍是测试版，请以现场道路和交通规则为准"

    fun count(n: Int) = "$n 个"
    fun towards(direction: String) = "开往 $direction"
    fun rides(n: Int) = "$n 段"
    fun via(lines: String) = "途经 $lines"
    fun moreLines(n: Int) = "等 $n 条线路"
    fun goTo(destination: String) = "前往 $destination"
    fun about(duration: String, distance: String) = "约 $duration · $distance"
    fun viaStops(n: Int) = "途经 $n 站"
    fun boardPlatform(platform: String) = "上车站台 $platform"
    fun alightPlatform(platform: String) = "下车站台 $platform"
    fun passing(stops: String) = "经过 $stops"
}
