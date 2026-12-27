package cn.anitabi.navigator.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TurnKindTest {
    @Test
    fun `every maneuver Google lists has its arrow, and an unnamed one has none`() {
        val expected = mapOf(
            "TURN_LEFT" to TurnKind.LEFT,
            "TURN_RIGHT" to TurnKind.RIGHT,
            "TURN_SLIGHT_LEFT" to TurnKind.SLIGHT_LEFT,
            "TURN_SLIGHT_RIGHT" to TurnKind.SLIGHT_RIGHT,
            "TURN_SHARP_LEFT" to TurnKind.SHARP_LEFT,
            "TURN_SHARP_RIGHT" to TurnKind.SHARP_RIGHT,
            "UTURN_LEFT" to TurnKind.U_TURN_LEFT,
            "UTURN_RIGHT" to TurnKind.U_TURN_RIGHT,
            "STRAIGHT" to TurnKind.STRAIGHT,
            "NAME_CHANGE" to TurnKind.STRAIGHT,
            "DEPART" to TurnKind.STRAIGHT,
            "RAMP_LEFT" to TurnKind.KEEP_LEFT,
            "FORK_LEFT" to TurnKind.KEEP_LEFT,
            "RAMP_RIGHT" to TurnKind.KEEP_RIGHT,
            "FORK_RIGHT" to TurnKind.KEEP_RIGHT,
            "MERGE" to TurnKind.MERGE,
            "ROUNDABOUT_LEFT" to TurnKind.ROUNDABOUT,
            "ROUNDABOUT_RIGHT" to TurnKind.ROUNDABOUT,
            "FERRY" to TurnKind.FERRY,
            "FERRY_TRAIN" to TurnKind.FERRY,
            "DESTINATION" to TurnKind.ARRIVE,
        )
        expected.forEach { (maneuver, turn) -> assertEquals(maneuver, turn, turnKindOf(maneuver)) }
        assertNull(turnKindOf("MANEUVER_UNSPECIFIED"))
    }

    @Test
    fun `the Chinese words of AMap are told apart by what they are made of`() {
        val expected = mapOf(
            "左转" to TurnKind.LEFT,
            "右转" to TurnKind.RIGHT,
            "向左前方行走" to TurnKind.SLIGHT_LEFT,
            "向右前方行驶" to TurnKind.SLIGHT_RIGHT,
            "向左后方行驶" to TurnKind.SHARP_LEFT,
            "向右后方行走" to TurnKind.SHARP_RIGHT,
            "左转调头" to TurnKind.U_TURN_LEFT,
            "靠左" to TurnKind.KEEP_LEFT,
            "靠右行驶" to TurnKind.KEEP_RIGHT,
            "直行" to TurnKind.STRAIGHT,
            "往前走" to TurnKind.STRAIGHT,
            "进入环岛" to TurnKind.ROUNDABOUT,
            "到达目的地" to TurnKind.ARRIVE,
        )
        expected.forEach { (maneuver, turn) -> assertEquals(maneuver, turn, turnKindOf(maneuver)) }
    }

    @Test
    fun `Baidu maneuvers keep the shared vocabulary and the server's normalized turn names`() {
        val expected = mapOf(
            "左前方转弯" to TurnKind.SLIGHT_LEFT,
            "右前方转弯" to TurnKind.SLIGHT_RIGHT,
            "左后方转弯" to TurnKind.SHARP_LEFT,
            "右后方转弯" to TurnKind.SHARP_RIGHT,
            "向左转弯" to TurnKind.LEFT,
            "向右转弯" to TurnKind.RIGHT,
            "朝左掉头" to TurnKind.U_TURN_LEFT,
            "直行通过路口" to TurnKind.STRAIGHT,
            "LEFT" to TurnKind.LEFT,
            "SLIGHT_RIGHT" to TurnKind.SLIGHT_RIGHT,
            "U_TURN_LEFT" to TurnKind.U_TURN_LEFT,
            "KEEP_RIGHT" to TurnKind.KEEP_RIGHT,
            "ROUNDABOUT" to TurnKind.ROUNDABOUT,
            "ARRIVE" to TurnKind.ARRIVE,
        )
        expected.forEach { (maneuver, turn) -> assertEquals(maneuver, turn, turnKindOf(maneuver)) }
    }

    @Test
    fun `a word that is not known gets no arrow instead of a guessed one`() {
        listOf(null, "", "  ", "通过人行横道", "减速行驶", "左转后右转", "左", "SOMETHING_NEW").forEach { maneuver ->
            assertNull("$maneuver", turnKindOf(maneuver))
        }
    }
}
