package cn.anitabi.navigator.security

/** What is wrong with a pasted key, as far as can be told without asking its service. */
enum class KeyFormatProblem { NOT_A_KEY, SECRET_MAPBOX_TOKEN, NOT_A_MAPBOX_TOKEN, OTHER_SERVICE, NOT_A_CONNECTION_CODE }

/** Either the key to store or why the pasted text is not one. */
sealed interface PastedKey {
    data class Usable(val key: ApiKey) : PastedKey
    data class Refused(val problem: KeyFormatProblem) : PastedKey
}

private val KEY_TEXT = Regex("[A-Za-z0-9._-]{16,512}")
private const val MAPBOX_PUBLIC_PREFIX = "pk."
private const val MAPBOX_SECRET_PREFIX = "sk."
private val MAPBOX_TOKEN = Regex("[pst]k\\..*")
private val GOOGLE_KEY = Regex("AIza.*")
private val AMAP_KEY = Regex("[0-9a-fA-F]{32}")

/**
 * Only the plain mix-ups are caught here: text that is no key at all, a Mapbox token that is secret
 * or of another kind, and the key of another service, which would otherwise be sent to the wrong
 * company. Whether a key works is for the service to say.
 */
fun parsePastedKey(service: KeyService, text: String): PastedKey {
    val trimmed = text.trim()
    if (service == KeyService.OWN_SERVER) return parseConnectionCode(trimmed)
    return when {
        service == KeyService.MAPBOX && trimmed.startsWith(MAPBOX_SECRET_PREFIX) ->
            PastedKey.Refused(KeyFormatProblem.SECRET_MAPBOX_TOKEN)
        !KEY_TEXT.matches(trimmed) -> PastedKey.Refused(KeyFormatProblem.NOT_A_KEY)
        service == KeyService.MAPBOX && !trimmed.startsWith(MAPBOX_PUBLIC_PREFIX) ->
            PastedKey.Refused(KeyFormatProblem.NOT_A_MAPBOX_TOKEN)
        AMAP_KEY.matches(trimmed) -> PastedKey.Refused(KeyFormatProblem.OTHER_SERVICE)
        ownerOf(trimmed).let { it != null && it != service } -> PastedKey.Refused(KeyFormatProblem.OTHER_SERVICE)
        else -> PastedKey.Usable(ApiKey(trimmed))
    }
}

private fun parseConnectionCode(text: String): PastedKey =
    ConnectionCode.parse(text)?.let { PastedKey.Usable(ApiKey(it.text)) }
        ?: PastedKey.Refused(KeyFormatProblem.NOT_A_CONNECTION_CODE)

/** The service whose keys look like this; null when it cannot be told. */
private fun ownerOf(key: String): KeyService? = when {
    MAPBOX_TOKEN.matches(key) -> KeyService.MAPBOX
    GOOGLE_KEY.matches(key) -> KeyService.GOOGLE
    else -> null
}
