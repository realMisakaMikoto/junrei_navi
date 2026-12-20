package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.security.KeyService
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

private const val COORDINATE_DECIMALS = 6
private val COORDINATE_TEXT = Regex("""-?(?:0|[1-9]\d{0,2})(?:\.\d{1,12})?""")
private val AMOUNT_TEXT = Regex("""\d+(?:\.\d+)?""")

/** AMap writes a place as longitude, then latitude, and takes six decimals at most. */
internal fun GeoPoint.amapPair(): String = "${longitude.amapText()},${latitude.amapText()}"

private fun Double.amapText(): String = BigDecimal(this)
    .setScale(COORDINATE_DECIMALS, RoundingMode.HALF_UP)
    .takeIf { it.signum() != 0 }
    ?.stripTrailingZeros()
    ?.toPlainString()
    ?: "0"

internal fun parseAmapPair(text: String): GeoPoint {
    val pieces = text.split(",")
    if (pieces.size != 2 || pieces.any { !COORDINATE_TEXT.matches(it) }) throw unexpectedAnswer()
    return runCatching { GeoPoint(latitude = pieces[1].toDouble(), longitude = pieces[0].toDouble()) }
        .getOrElse { throw unexpectedAnswer() }
}

/** AMap writes numbers in quotes. Missing and empty mean none; any other text is a broken answer. */
internal fun JsonElement?.amapAmountOrNull(): Double? {
    if (this == null || this is JsonNull || stringOrNull()?.isEmpty() == true) return null
    return positiveNumberOrNull() ?: throw unexpectedAnswer()
}

internal fun JsonElement?.requireAmapAmount(): Double = amapAmountOrNull() ?: throw unexpectedAnswer()

/** Where AMap cannot measure a walk it answers in several shapes; none of them is above zero. */
internal fun JsonElement?.amapMeasuredOrNull(): Double? = positiveNumberOrNull()?.takeIf { it > 0.0 }

private fun JsonElement?.positiveNumberOrNull(): Double? = (this as? JsonPrimitive)
    ?.takeIf { it !is JsonNull && AMOUNT_TEXT.matches(it.content) }
    ?.content
    ?.toDoubleOrNull()
    ?.takeIf(Double::isFinite)

/** AMap refused the call only because too many started in the same second. */
internal val AMAP_RUSHED_CODES = setOf("10019", "10020", "10021")

/** The codes of lbs.amap.com/api/webservice/guide/tools/info, by what can be done about them. */
internal fun amapFailure(code: String?): ApiException = when (code) {
    "10003", "10029", "10044", "10045", "40000", "40003" -> ApiException.QuotaExhausted(MapProvider.AMAP)
    "10004", "10014", "10015", in AMAP_RUSHED_CODES -> ApiException.RateLimited()
    "20800", "20801", "20802", "20803" -> ApiException.NoRoute()
    "10001", "10013" -> ApiException.KeyRejected(KeyService.AMAP, KeyProblem.INVALID)
    "10007", "10008" -> ApiException.KeyRejected(KeyService.AMAP, KeyProblem.SIGNATURE)
    "10009" -> ApiException.KeyRejected(KeyService.AMAP, KeyProblem.WRONG_KIND)
    "10002", "10012" -> ApiException.KeyRejected(KeyService.AMAP, KeyProblem.NOT_ENABLED)
    "10005", "10006" -> ApiException.KeyRejected(KeyService.AMAP, KeyProblem.RESTRICTED)
    else -> ApiException.UpstreamUnavailable()
}
