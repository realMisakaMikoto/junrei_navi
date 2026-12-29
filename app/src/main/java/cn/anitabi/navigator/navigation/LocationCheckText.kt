package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.navigation.location.BaiduAnswer
import cn.anitabi.navigator.navigation.location.traceText
import java.util.Locale

/**
 * A fix this recent was taken where the phone is now. An older one may date from before the
 * tunnel, so it does not show that locating works here.
 */
internal const val LOCATION_CHECK_FRESH_FIX_MILLIS = 10_000L

/** The one thing a check has to say; the screen turns it into a sentence. */
internal enum class LocationCheckConclusion {
    NO_PERMISSION,
    LOCATION_OFF,
    NETWORK_WORKS,
    APPROXIMATE_ONLY,
    SATELLITE_ONLY,
    NOTHING,
}

internal fun LocationCheckReport.conclusion(): LocationCheckConclusion {
    if (!permission.approximate && !permission.precise) return LocationCheckConclusion.NO_PERMISSION
    if (!locationEnabled) return LocationCheckConclusion.LOCATION_OFF
    val fresh = sources.filter { it.answer.isFreshFix() }.map { it.kind }.toSet()
    val satellitesAnswered = LocationSourceKind.GPS in fresh
    val satellitesAsked = sources.any { it.kind == LocationSourceKind.GPS && it.answer !is LocationCheckAnswer.NotAsked }
    return when {
        LocationSourceKind.NETWORK in fresh -> LocationCheckConclusion.NETWORK_WORKS
        // The fused provider blends satellites in, so it speaks for the network only when GPS was asked and found nothing.
        LocationSourceKind.FUSED in fresh && satellitesAsked && !satellitesAnswered -> LocationCheckConclusion.NETWORK_WORKS
        !permission.precise -> LocationCheckConclusion.APPROXIMATE_ONLY
        fresh.isNotEmpty() -> LocationCheckConclusion.SATELLITE_ONLY
        else -> LocationCheckConclusion.NOTHING
    }
}

private fun LocationCheckAnswer.isFreshFix(): Boolean =
    this is LocationCheckAnswer.Fix && ageMillis <= LOCATION_CHECK_FRESH_FIX_MILLIS

/**
 * The report as text to read and paste. Technical on purpose, so it stays out of the copy
 * objects; it holds ages, accuracies and durations, never a coordinate.
 */
internal fun LocationCheckReport.details(): String = buildList {
    add("设备：${device.manufacturer} ${device.model}，Android API ${device.apiLevel}")
    add("系统定位：${if (locationEnabled) "开" else "关"}")
    add("定位权限：${permission.label()}")
    sources.forEach { source ->
        add("")
        add("${source.kind.name}（存在：${yesNo(source.exists)}，开启：${yesNo(source.enabled)}）")
        add("  缓存：${source.cache?.text() ?: "没有"}")
        add("  本次：${source.answer.text()}")
    }
    services?.let { extra ->
        add("")
        add("Google 融合定位：${if (extra.googleAvailable) "可用" else "这台手机没有"}")
        add("百度定位：${extra.baidu.text()}")
    }
    if (trace.isNotEmpty()) {
        add("")
        add("最近的定位记录（每分钟一行）")
        add(trace.traceText())
    }
}.joinToString("\n")

/** Keep SDK status codes, never raw replies or coordinates. */
private fun BaiduLocationCheck.text(): String = when (this) {
    BaiduLocationCheck.NeedsPrecise -> "需要精确位置权限，仍可用系统定位"
    BaiduLocationCheck.NoKey -> "这个安装包没有带"
    BaiduLocationCheck.NotAsked -> "还没有问过是否使用"
    BaiduLocationCheck.Declined -> "已选择不用"
    BaiduLocationCheck.Idle -> "已同意，只在中国大陆运行，现在没有运行"
    BaiduLocationCheck.StartFailed -> "已同意，没能启动"
    is BaiduLocationCheck.Running -> when {
        last == null -> "运行中，还没有结果"
        last.errorCode == 505 -> "百度定位授权未通过（505），仍可使用系统定位"
        last.errorCode == 506 -> "百度网络定位暂不可用（506），仍可使用系统定位"
        last.errorCode == 167 -> "暂时无法通过附近网络定位（167），请检查位置开关和权限"
        last.errorCode == 62 -> "没有可用的网络定位依据（62），请检查附近网络"
        last.errorCode == 63 -> "网络连接失败（63），请稍后重试"
        last.errorCode != 0 -> "运行中，出错 ${last.errorCode}"
        last.discarded -> "位置过期或无效，已忽略"
        last.isRepeated -> "运行中，只有重复的旧位置，${last.text()}"
        else -> "运行中，拿到位置，${last.text()}"
    }
}

private fun BaiduAnswer.text(): String = "${accuracy(accuracyMeters ?: Double.POSITIVE_INFINITY)}，类型 $type"

private fun LocationPermissionState.label(): String = when {
    precise -> "精确"
    approximate -> "模糊"
    else -> "没有"
}

private fun yesNo(value: Boolean): String = if (value) "是" else "否"

private fun LocationCheckCache.text(): String = "${age(ageMillis)}，${accuracy(accuracyMeters)}"

private fun LocationCheckAnswer.text(): String = when (this) {
    is LocationCheckAnswer.NotAsked -> reason.text()
    is LocationCheckAnswer.Fix -> "拿到位置，${accuracy(accuracyMeters)}，${age(ageMillis)}取得，用时 ${seconds(tookMillis)}"
    is LocationCheckAnswer.NoFix -> "没有位置，用时 ${seconds(tookMillis)}"
    is LocationCheckAnswer.TimedOut -> "等了 ${seconds(waitedMillis)}没有结果"
    is LocationCheckAnswer.Failed -> "出错 $error，用时 ${seconds(tookMillis)}"
}

private fun LocationCheckSkip.text(): String = when (this) {
    LocationCheckSkip.CACHE_ONLY -> "不请求，只看缓存"
    LocationCheckSkip.NO_PERMISSION -> "没有请求：没有定位权限"
    LocationCheckSkip.MISSING -> "没有请求：这台手机没有这个来源"
    LocationCheckSkip.SWITCHED_OFF -> "没有请求：这个来源没有开启"
    LocationCheckSkip.NEEDS_PRECISE_PERMISSION -> "没有请求：需要精确定位权限"
}

private fun accuracy(meters: Double): String =
    if (meters.isFinite()) "精度 ${String.format(Locale.ROOT, "%.0f", meters)} 米" else "精度未知"

private fun seconds(millis: Long): String = "${String.format(Locale.ROOT, "%.1f", millis / MILLIS_PER_SECOND.toDouble())} 秒"

private fun age(millis: Long): String = when {
    millis < MILLIS_PER_MINUTE -> "${millis / MILLIS_PER_SECOND} 秒前"
    millis < MILLIS_PER_HOUR -> "${millis / MILLIS_PER_MINUTE} 分钟前"
    millis < AGE_IN_DAYS_FROM_MILLIS -> "${millis / MILLIS_PER_HOUR} 小时前"
    else -> "${millis / MILLIS_PER_DAY} 天前"
}

private const val MILLIS_PER_SECOND = 1_000L
private const val MILLIS_PER_MINUTE = 60 * MILLIS_PER_SECOND
private const val MILLIS_PER_HOUR = 60 * MILLIS_PER_MINUTE
private const val MILLIS_PER_DAY = 24 * MILLIS_PER_HOUR

/** Ages are given in hours up to two days, then in days. */
private const val AGE_IN_DAYS_FROM_MILLIS = 2 * MILLIS_PER_DAY
