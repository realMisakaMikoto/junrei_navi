package cn.anitabi.navigator.ui.copy

/** Home card and the layers it opens. Frozen from the v0.3 prototype. */
object HomeCopy {
    const val SEARCH_HINT = "搜作品、地点、城市"
    const val MENU_TRIPS = "我的行程"
    const val MENU_SETTINGS = "设置"
    const val AREA = "这片区域"
    const val NEARBY = "附近"
    const val NEARBY_OFF = "开启定位，看看附近的地点"
    const val NEARBY_ON = "开启"
    const val RECENT = "最近看过"
    const val CITIES = "城市"
    const val TRIPS = "我的行程"
    const val ONGOING = "正在巡礼"
    const val BACK_TO_NAV = "回到导航"
    const val RESUME = "继续上次的规划"
    const val RESUME_ACTION = "继续"
    const val PARTIAL = "还有地点在加载，结果可能不全"
    const val OFFLINE = "没有网络，地点可能不是最新的"
    const val MAP_FAILED = "地图没加载出来"
    const val LOCATE = "定位"
    const val LAYERS = "图层"
    const val SHOW_SCREENSHOTS = "地图上显示截图"
    const val REGION_OTHER = "其他地区"
    const val REGION_CHINA = "中国大陆"
    const val AMAP_CONSENT = "中国大陆的地图由高德提供，需要先同意高德的隐私政策"
    const val AMAP_AGREE = "同意并显示"
    const val AMAP_POLICY = "查看政策"
    const val LOCATION_DENIED = "没有定位权限，可以在系统设置里开启"
    const val COMPASS = "朝北"
}

object SearchCopy {
    const val WORKS = "作品"
    const val POINTS = "地点"
    const val CITIES = "城市"
    const val BANGUMI_RESULTS = "Bangumi 结果"
    fun searchBangumi(query: String) = "在 Bangumi 搜索“$query”"
    fun empty(query: String) = "没找到“$query”"
    const val BANGUMI_FAILED = "Bangumi 暂时连不上"
}

object WorkCopy {
    const val ALL_POINTS = "全部地点"
    const val ADD_ALL = "全部加入"
    const val BY_GROUP = "按分组"
    const val BY_EPISODE = "按话数"
    const val LIST_ONLY = "这部作品的地点只在列表里显示"
    const val NO_POINTS = "这部作品还没有地点"
    const val UNGROUPED = "其他"
    const val COULD_NOT_LOAD = "地点没加载出来"
    fun addedAll(n: Int) = "已加入 $n 个地点"
}

object PointCopy {
    const val ADD = "加入行程"
    const val ADDED = "已加入"
    const val VIEW_ORIGINAL = "查看原图"
    const val OPEN_LINK = "打开链接"
    const val NO_IMAGE = "没有截图"
    const val IMAGE_FAILED = "截图没加载出来"
    const val UNNAMED = "未命名地点"
    fun source(name: String) = "来源：$name"
    fun overlap(n: Int) = "这里有 $n 个地点"
}

object TripCopy {
    const val TITLE = "行程"
    const val CLEAR = "清空"
    const val PLAN = "规划路线"
    const val MIN_TWO = "至少选 2 个地点"
    const val MIXED_REGIONS = "中国大陆和其他地区的地点不能排进同一条路线"
    const val CLEAR_TITLE = "清空行程？"
    const val EMPTY = "还没有地点，在地图或作品里点加号加入"
    fun clearBody(n: Int) = "$n 个地点会从行程里移除"
    fun pill(n: Int) = "行程 · $n"
}

object TripsCopy {
    const val TITLE = "我的行程"
    const val DRAFT = "未完成的规划"
    const val CONTINUE = "继续"
    const val EMPTY = "还没有保存的行程"
    const val FAILED = "行程没加载出来"
    fun meta(points: Int, mode: String) = "$points 个地点 · $mode"
    fun progress(done: Int, total: Int) = "已到 $done / $total"
}
