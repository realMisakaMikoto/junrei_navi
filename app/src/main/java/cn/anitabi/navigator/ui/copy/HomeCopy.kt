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
    const val NEARBY_LOOKING = "正在查找"
    const val NEARBY_NONE = "附近没有地点"
    const val NEARBY_NONE_PINNED = "固定显示的作品在附近没有地点"
    const val RECENT = "最近看过"
    const val CITIES = "城市"
    const val TRIPS = "我的行程"
    const val ONGOING = "正在巡礼"
    const val PAUSED = "已暂停"
    const val BACK_TO_NAV = "回到导航"
    const val PARTIAL = "还有地点在加载，结果可能不全"
    const val OFFLINE = "没连上，地点可能不是最新的"
    const val STALE = "没能更新，地点可能不是最新的"
    const val PLACES_LOADING = "正在加载地点…"
    const val MAP_FAILED = "地图没加载出来"
    const val LOCATE = "定位"
    const val LOCATING = "正在定位"
    const val LOCATION_REFUSED = "没有定位权限"
    const val LOCATION_REFUSED_HELP = "在系统设置的权限里允许定位，就能看到自己的位置和附近的地点"
    const val LOCATION_OFF = "系统定位已关闭"
    const val LOCATION_OFF_HELP = "在系统设置里打开定位，就能看到自己的位置和附近的地点"
    const val LAYERS = "图层"
    const val SHOW_SCREENSHOTS = "地图上显示作品封面"
    const val COMPASS = "朝北"
}

object SearchCopy {
    const val CLEAR = "清空"
    const val OFFLINE = "没连上，结果可能不全"
    const val INCOMPLETE = "有些地点没加载出来，结果可能不全"
    const val BANGUMI_RESULTS = "Bangumi 结果"
    const val BANGUMI_FAILED = "Bangumi 暂时连不上"
    const val BANGUMI_OFFLINE = "没有网络，连不上 Bangumi"
    fun works(n: Int) = "作品 · $n"
    fun cities(n: Int) = "城市 · $n"
    fun points(n: Int) = "地点 · $n"
    fun allWorks(n: Int) = "显示全部 $n 部作品"
    fun allCities(n: Int) = "显示全部 $n 个城市"
    fun allPoints(n: Int) = "显示全部 $n 个地点"
    fun searchBangumi(query: String) = "在 Bangumi 搜索“$query”"
    fun empty(query: String) = "没找到“$query”"
    fun bangumiWorks(n: Int) = "$BANGUMI_RESULTS · $n"
    fun bangumiEmpty(query: String) = "Bangumi 上没找到“$query”"

    /** What TalkBack says when the results are there, as "找到 2 部作品，12 个地点". */
    fun found(works: Int, cities: Int, points: Int, frames: Int = points): String = "找到 " + listOfNotNull(
        CommonCopy.works(works).takeIf { works > 0 },
        "$cities 个城市".takeIf { cities > 0 },
        CommonCopy.points(points).takeIf { points > 0 },
        CommonCopy.frames(frames).takeIf { frames > points },
    ).joinToString("，")
    fun bangumiFound(works: Int) = "Bangumi 找到 ${CommonCopy.works(works)}"
}

object WorkCopy {
    const val ALL_POINTS = "地图总览"
    fun addAll(count: Int) = "加入全作 ${CommonCopy.frames(count)}"
    fun addArea(area: String, count: Int) = "加入$area ${CommonCopy.frames(count)}"
    const val REMOVE_ALL = "全部移出"
    const val BY_GROUP = "按分组"
    const val BY_EPISODE = "按话数"
    const val LIST_ONLY = "这部作品的地点只在列表里显示"
    const val NO_POINTS = "这部作品还没有地点"
    const val UNGROUPED = "其他"
    const val COULD_NOT_LOAD = "地点没加载出来"
    fun addedAll(n: Int) = "已加入 ${CommonCopy.frames(n)}"
    fun removedAll(n: Int) = "已移出 ${CommonCopy.frames(n)}"
}

/** Which works the map shows: the ones kept on it and a work's series. */
object ScopeCopy {
    const val PIN = "固定显示"
    const val UNPIN = "取消固定"
    const val PIN_ALL = "全部固定"
    const val RELATED = "相关作品"
    const val SERIES_FAILED = "没查到同系列的作品"
    const val TITLE = "显示的作品"
    const val PINNED = "已固定"
    const val UNPINNED = "刚取消固定"
    const val SHOW_ALL = "显示全部"
    const val EMPTY = "这里还没有作品，移动地图或搜一部作品"
    const val AUTO_SERIES = "同系列作品一起显示"
    const val CHOOSE = "选择显示的作品"
    fun series(n: Int) = "同系列 · $n"
    fun pill(n: Int) = "固定显示 · $n"
}

object PointCopy {
    const val ADD = "放入选点草稿"
    const val ADDED = "已在草稿中"
    const val OPEN_LINK = "打开链接"
    const val LINK_FAILED = "没能打开链接"
    const val NO_IMAGE = "没有截图"
    const val VIEW_IMAGE = "看大图"
    const val STRAIGHT = "直线距离"
    fun source(name: String) = "来源：$name"
    fun overlap(n: Int) = "这里有 ${CommonCopy.frames(n)}"
}

object TripCopy {
    const val TITLE = "选点草稿"
    fun title(linked: Boolean) = if (linked) "当天路线" else TITLE
    const val CLEAR = "清空"
    const val PLAN = "规划路线"

    /** A single place is no order to plan, so the way leads there from where the user is. */
    const val ONE_PLACE = "只有 1 个地点，从当前位置直接过去"
    const val MIXED_REGIONS = "中国大陆和其他地区的地点不能排进同一条路线"
    const val CLEAR_TITLE = "清空选点草稿？"
    const val EMPTY = "还没有地点，在地图或作品里点加号加入"
    const val FIND = "去找地点"

    /** Heads the places of a work that none of them names. */
    const val OTHER_WORK = "其他作品"
    fun count(total: Int, personal: Int = 0): String = when (personal) {
        0 -> CommonCopy.frames(total)
        total -> "$personal 个自选地点"
        else -> "${CommonCopy.frames(total - personal)}，另有 $personal 个自选地点"
    }

    fun clearBody(n: Int, personal: Int = 0, linked: Boolean = false) =
        "仅从地图的${title(linked)}中移除 ${count(n, personal)}。已保存的行程仍可在「行程」中查看"

    fun pill(n: Int, personal: Int = 0, linked: Boolean = false): String {
        val summary = when (personal) {
            0 -> "$n 镜头"
            n -> "$n 自选"
            else -> "${n - personal} 镜头 + $personal 自选"
        }
        return "${title(linked)} · $summary"
    }
}

object TripsCopy {
    const val TITLE = "我的行程"
    const val DRAFT = "选点草稿"
    const val CONTINUE = "继续"
    const val EMPTY = "还没有保存的行程"
    const val FAILED = "行程没加载出来"

    /** How far a trip got: planned and never begun, walked to the end, or ended on the way. */
    const val READY = "待出发"
    const val FINISHED = "走完了"
    const val ENDED = "已结束"

    /** On the first card, before how far it got: stopped on the way and waiting to go on. */
    const val UNFINISHED = "没走完"
    fun progress(done: Int, total: Int) = "已到 $done / $total"
    fun unreadable(n: Int) = "还有 $n 个行程读不出来，记录都留着"
}
