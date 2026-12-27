package cn.anitabi.navigator.core.model

import kotlinx.serialization.Serializable

/** What the user does at a turn, coarse enough for one arrow each. */
@Serializable
enum class TurnKind {
    STRAIGHT,
    SLIGHT_LEFT, LEFT, SHARP_LEFT, U_TURN_LEFT, KEEP_LEFT,
    SLIGHT_RIGHT, RIGHT, SHARP_RIGHT, U_TURN_RIGHT, KEEP_RIGHT,
    MERGE,
    ROUNDABOUT,
    FERRY,
    ARRIVE,
}

/**
 * The turn behind the maneuver word of a route service, or null when the word is missing or not
 * known. A wrong arrow is worse than none, so nothing is guessed: the instruction itself is never
 * searched, because street names hold 左 and 右 too.
 *
 * Google sends one of the names listed for its Routes API. AMap sends Chinese words and publishes
 * no list of them, so those are told apart by the words they are made of. The official server also
 * normalizes Baidu maneuvers into either those words or the [TurnKind] names themselves.
 */
internal fun turnKindOf(maneuver: String?): TurnKind? {
    val word = maneuver?.trim().orEmpty()
    return if (word.isEmpty()) {
        null
    } else {
        GOOGLE_TURNS[word] ?: TurnKind.entries.firstOrNull { it.name == word } ?: chineseTurn(word)
    }
}

private val GOOGLE_TURNS = mapOf(
    "TURN_SLIGHT_LEFT" to TurnKind.SLIGHT_LEFT,
    "TURN_SHARP_LEFT" to TurnKind.SHARP_LEFT,
    "UTURN_LEFT" to TurnKind.U_TURN_LEFT,
    "TURN_LEFT" to TurnKind.LEFT,
    "TURN_SLIGHT_RIGHT" to TurnKind.SLIGHT_RIGHT,
    "TURN_SHARP_RIGHT" to TurnKind.SHARP_RIGHT,
    "UTURN_RIGHT" to TurnKind.U_TURN_RIGHT,
    "TURN_RIGHT" to TurnKind.RIGHT,
    "STRAIGHT" to TurnKind.STRAIGHT,
    "RAMP_LEFT" to TurnKind.KEEP_LEFT,
    "RAMP_RIGHT" to TurnKind.KEEP_RIGHT,
    "MERGE" to TurnKind.MERGE,
    "FORK_LEFT" to TurnKind.KEEP_LEFT,
    "FORK_RIGHT" to TurnKind.KEEP_RIGHT,
    "FERRY" to TurnKind.FERRY,
    "FERRY_TRAIN" to TurnKind.FERRY,
    "ROUNDABOUT_LEFT" to TurnKind.ROUNDABOUT,
    "ROUNDABOUT_RIGHT" to TurnKind.ROUNDABOUT,
    "DEPART" to TurnKind.STRAIGHT,
    "NAME_CHANGE" to TurnKind.STRAIGHT,
    "DESTINATION" to TurnKind.ARRIVE,
)

/** The more exact words come first: 左前方 also holds 左, and 左转调头 also holds 左转. */
private fun chineseTurn(word: String): TurnKind? {
    val left = '左' in word
    val right = '右' in word
    fun has(vararg parts: String) = parts.any { it in word }
    return when {
        has("到达") -> TurnKind.ARRIVE
        has("环岛") -> TurnKind.ROUNDABOUT
        // Two directions in one word: either arrow could be the wrong one.
        left && right -> null
        has("调头", "掉头") -> if (right) TurnKind.U_TURN_RIGHT else TurnKind.U_TURN_LEFT
        has("前方") && left -> TurnKind.SLIGHT_LEFT
        has("前方") && right -> TurnKind.SLIGHT_RIGHT
        has("后方") && left -> TurnKind.SHARP_LEFT
        has("后方") && right -> TurnKind.SHARP_RIGHT
        has("靠") && left -> TurnKind.KEEP_LEFT
        has("靠") && right -> TurnKind.KEEP_RIGHT
        has("左转") -> TurnKind.LEFT
        has("右转") -> TurnKind.RIGHT
        left || right -> null
        has("直行", "往前走", "向前") -> TurnKind.STRAIGHT
        else -> null
    }
}
