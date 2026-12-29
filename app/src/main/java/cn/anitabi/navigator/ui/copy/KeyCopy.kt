package cn.anitabi.navigator.ui.copy

import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.data.network.OwnServerProblem
import cn.anitabi.navigator.data.network.QuotaStop
import cn.anitabi.navigator.security.KeyFormatProblem
import cn.anitabi.navigator.security.KeyService
import java.time.ZonedDateTime

/** The page that picks who is asked for routes, and everything the app says when a key, a server or an allowance stops one. */
object KeyCopy {
    const val TITLE = "路线服务"

    /** Leads here from a route that could not be planned. */
    const val OPEN = "去设置路线服务"

    /** The label above the three ways to have routes looked up. */
    const val CHOICE = "查询方式"
    const val INTRO = "选了哪一种就只用哪一种，查不到时不会换成别的"
    const val OFFICIAL = "官方服务器"
    const val OFFICIAL_USE = "不用填写，查询次数由大家共用"
    const val OWN_KEYS = "自己的 Key"
    const val OWN_KEYS_USE = "日本公交直连 Transitous，无需 Key。国内路线需高德 Key，其他境外路线需 Google Key"
    const val OWN_SERVER = "自己的服务器"
    const val OWN_SERVER_USE = "向你或朋友搭建的服务器查询"
    const val PRIVACY = "Key 加密后只存在这台手机，只会发给它所属的服务"
    const val SERVER_PRIVACY = "连接码加密后只存在这台手机，路线的地点会发给这台服务器"
    const val TRANSITOUS = "Transitous"
    const val TRANSITOUS_USE = "日本的公交，不用填 Key"

    const val KEY = "Key"
    const val SERVER = "服务器"
    const val READING = "正在读取"
    const val EMPTY = "没有填写"
    const val PASTE = "粘贴 Key"
    const val REPLACE = "粘贴新的 Key"
    const val TEST = "测试"
    const val TESTING = "正在测试"
    const val DELETE = "删除"
    const val HOW_TO = "怎么申请"
    const val HOW_TO_SERVER = "怎么搭建"
    const val PASTE_CODE = "粘贴连接码"
    const val REPLACE_CODE = "粘贴新的连接码"

    const val SAVED = "已保存，可以测试一下"
    const val WORKS = "这把 Key 可以用"
    const val SAVE_FAILED = "这台手机没能保存 Key，请再试一次"
    const val NOTHING_COPIED = "还没有复制 Key，请先在申请页面复制"
    const val NOT_A_KEY = "复制的内容不像 Key，请重新复制"
    const val SECRET_TOKEN = "这是 sk. 开头的私密令牌，请改用 pk. 开头的公开令牌"
    const val OTHER_SERVICE = "这是另一家服务的 Key，请粘贴到它自己的位置"
    const val NOT_A_TOKEN = "Mapbox 令牌以 pk. 开头，请重新复制"
    const val NO_CODE_COPIED = "还没有复制连接码，搭建完成时会显示它"
    const val NOT_A_CODE = "这不是完整的连接码，它以 https:// 开头，中间有一个 # 号"
    const val CODE_REFUSED = "服务器不认这个访问码，请重新复制连接码"
    const val CODE_MISSING = "还没有粘贴连接码，请到设置的“$TITLE”里粘贴"

    const val ROUTES_USED = "本月路线"
    const val MATRIX_USED = "本月排序"
    const val TRANSITOUS_USED = "今天查询"
    const val USAGE_NOTE = "到了上限就停，不会自动继续；重装应用后从零算起，建议同时在 Google 控制台设上限"

    const val DELETE_BODY = "删除后这里的服务就不能用了，再用时要重新粘贴"
    const val DELETE_MAP_BODY = "删除后改用应用自带的地图"
    const val KEEP = "保留"

    /** Google itself refused. Its day ends at midnight in California, in the afternoon of East Asia. */
    const val QUOTA_GOOGLE = "你在 Google 控制台设的每日上限用完了，最晚第二天下午恢复"
    const val QUOTA_AMAP = "高德 Key 的免费次数用完了，恢复时间请看高德控制台"
    const val NOT_COUNTED = "没能记下查询次数，所以没有查询，请清理存储空间后再试"

    fun name(service: KeyService): String = when (service) {
        KeyService.GOOGLE -> "Google"
        KeyService.AMAP -> "高德"
        KeyService.MAPBOX -> "Mapbox"
        KeyService.OWN_SERVER -> OWN_SERVER
    }

    fun name(provider: MapProvider): String = when (provider) {
        MapProvider.GOOGLE -> "Google"
        MapProvider.AMAP -> "高德"
        MapProvider.BAIDU -> "百度地图"
        MapProvider.TRANSITOUS -> TRANSITOUS
    }

    fun name(source: RouteSource): String = when (source) {
        RouteSource.OFFICIAL -> OFFICIAL
        RouteSource.OWN_KEYS -> OWN_KEYS
        RouteSource.OWN_SERVER -> OWN_SERVER
    }

    fun use(source: RouteSource): String = when (source) {
        RouteSource.OFFICIAL -> OFFICIAL_USE
        RouteSource.OWN_KEYS -> OWN_KEYS_USE
        RouteSource.OWN_SERVER -> OWN_SERVER_USE
    }

    /** Latin names keep a space from the Chinese words before them. */
    private fun inSentence(service: KeyService): String = when (service) {
        KeyService.GOOGLE, KeyService.MAPBOX -> " ${name(service)}"
        KeyService.AMAP, KeyService.OWN_SERVER -> name(service)
    }

    fun use(service: KeyService): String = when (service) {
        KeyService.GOOGLE -> "中国大陆以外的路线，日本的公交除外"
        KeyService.AMAP -> "中国大陆的路线"
        KeyService.MAPBOX -> "可以不填，不填就用应用自带的地图；要填的话，用 pk. 开头的公开令牌"
        KeyService.OWN_SERVER -> SERVER_PRIVACY
    }

    fun filled(tail: String) = "已填写，末尾 $tail"
    fun used(count: Int, limit: Int) = "$count/$limit 次"

    /** This phone stops by itself; [back] is a day and a time, as 明天 09:00. */
    fun googleMonthUsed(back: String) = "这台手机本月查 Google 的次数到了应用的上限，$back 恢复"
    fun transitousDayUsed(back: String) = "这台手机今天查日本公交的次数用完了，$back 恢复"
    fun deleteTitle(service: KeyService) = if (service == KeyService.OWN_SERVER) "删除连接码吗" else "删除${inSentence(service)} Key 吗"
    fun deleteBody(service: KeyService) = if (service == KeyService.MAPBOX) DELETE_MAP_BODY else DELETE_BODY
    fun unreachable(service: KeyService) = "连不上${inSentence(service)}，请检查网络后再试"
    fun missing(service: KeyService) =
        if (service == KeyService.OWN_SERVER) CODE_MISSING else "还没有填写${inSentence(service)} Key，请到设置的“$TITLE”里填写"

    fun rejected(service: KeyService, problem: KeyProblem): String =
        if (service == KeyService.OWN_SERVER) CODE_REFUSED else keyRejected(service, problem)

    private fun keyRejected(service: KeyService, problem: KeyProblem): String = when (problem) {
        KeyProblem.INVALID -> "${name(service)} Key 不对或已作废，请重新粘贴"
        KeyProblem.SIGNATURE -> "${name(service)} Key 开了数字签名，请在控制台关掉"
        KeyProblem.WRONG_KIND -> "这把${inSentence(service)} Key 的类型不对，请重新添加一把，选“Web服务”，不要选“Web端(JS API)”"
        KeyProblem.NOT_ENABLED -> when (service) {
            KeyService.GOOGLE -> "这把 Google Key 还不能用 Routes API，请在控制台开通，并检查 Key 的 API 限制"
            KeyService.MAPBOX -> "这个令牌打不开地图，请在 Mapbox 勾选 styles:read 和 fonts:read，并去掉 URL 限制"
            else -> "这把${inSentence(service)} Key 没有这项服务的权限，请在控制台检查"
        }
        KeyProblem.RESTRICTED -> when (service) {
            KeyService.AMAP -> "高德 Key 设了 IP 白名单，请在控制台清空"
            else -> "${name(service)} Key 限制了来源，请在控制台把应用限制改成“无”"
        }
        KeyProblem.BILLING -> "${name(service)} 项目还没有开通结算，请在控制台开通"
    }

    fun refused(problem: KeyFormatProblem): String = when (problem) {
        KeyFormatProblem.NOT_A_KEY -> NOT_A_KEY
        KeyFormatProblem.SECRET_MAPBOX_TOKEN -> SECRET_TOKEN
        KeyFormatProblem.NOT_A_MAPBOX_TOKEN -> NOT_A_TOKEN
        KeyFormatProblem.OTHER_SERVICE -> OTHER_SERVICE
        KeyFormatProblem.NOT_A_CONNECTION_CODE -> NOT_A_CODE
    }

    /** What the test of a server says: which routes it can plan and which it has no key for. */
    fun serverWorks(offers: Set<MapProvider>): String {
        // Baidu is queried on the phone only when using the official service.
        val ownServerProviders = MapProvider.entries.filterNot { it == MapProvider.BAIDU }
        val (on, off) = ownServerProviders.partition(offers::contains).toList().map { part -> part.joinToString("、") { name(it) } }
        return when {
            off.isEmpty() -> "连上了，$on 都能用"
            on.isEmpty() -> "连上了，但服务器上还没有填任何 Key"
            else -> "连上了，能用：$on；没开通：$off"
        }
    }

    /** [provider] is null when the server was only being tested. */
    internal fun ownServer(problem: OwnServerProblem, provider: MapProvider?, resets: QuotaResets): String = when (problem) {
        OwnServerProblem.UNREACHABLE -> "连不上你的服务器，请检查网络和服务器是否在运行"
        OwnServerProblem.NOT_WORKING -> "你的服务器没有正常回答，请检查地址，或把服务器更新后再试"
        OwnServerProblem.PROVIDER_OFF -> "你的服务器没有开通${named(provider).trimEnd()}，请在服务器上填好 Key"
        OwnServerProblem.UPSTREAM -> "你的服务器没能从${named(provider)}拿到路线，请稍后再试，或检查服务器上的 Key"
        OwnServerProblem.QUOTA -> "你的服务器到了它设置的查询上限，${resets.either("最早", "最晚")}"
    }

    private fun named(provider: MapProvider?): String = when (provider) {
        null -> "地图服务"
        MapProvider.AMAP -> name(provider)
        MapProvider.GOOGLE, MapProvider.BAIDU, MapProvider.TRANSITOUS -> " ${name(provider)} "
    }
}

/** What to say when a key, the user's own server or an allowance stopped a request; null when it was something else. */
internal fun keyFailureMessage(throwable: Throwable, now: ZonedDateTime = ZonedDateTime.now()): String? = when (throwable) {
    is ApiException.KeyMissing -> KeyCopy.missing(throwable.service)
    is ApiException.KeyRejected -> KeyCopy.rejected(throwable.service, throwable.problem)
    is ApiException.OwnServer -> KeyCopy.ownServer(throwable.problem, throwable.provider, quotaResets(now))
    is ApiException.QuotaExhausted -> quotaMessage(throwable, quotaResets(now))
    else -> null
}

/** Whose allowance it is and when it is back, as far as the one that stopped the request says so. */
private fun quotaMessage(failure: ApiException.QuotaExhausted, resets: QuotaResets): String = when {
    failure.stop == QuotaStop.NOT_COUNTED -> KeyCopy.NOT_COUNTED
    failure.provider == null -> RouteErrorCopy.quota(failure.asked, resets)
    failure.provider == MapProvider.TRANSITOUS -> KeyCopy.transitousDayUsed(resets.day)
    failure.stop == QuotaStop.OWN_COUNT -> KeyCopy.googleMonthUsed(resets.googleMonth)
    failure.provider == MapProvider.GOOGLE -> KeyCopy.QUOTA_GOOGLE
    failure.provider == MapProvider.BAIDU -> KeyCopy.QUOTA_AMAP
    else -> KeyCopy.QUOTA_AMAP
}

/** What the test of a key says when it did not pass. */
internal fun keyTestMessage(service: KeyService, throwable: Throwable): String = keyFailureMessage(throwable) ?: when (throwable) {
    is ApiException.Network -> KeyCopy.unreachable(service)
    is ApiException.RateLimited -> RouteErrorCopy.RATE_LIMITED
    is ApiException.ClientUpgradeRequired -> RouteErrorCopy.UPGRADE
    else -> RouteErrorCopy.UPSTREAM
}
