package cn.anitabi.navigator.ui.copy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

/** Keeps UI copy plain: no jargon, no exclamation, no emoji, no chatty particles. */
class CopyStyleTest {
    private val objects: List<Any> = listOf(
        CommonCopy, HomeCopy, SearchCopy, WorkCopy, PointCopy, TripCopy, TripsCopy,
        PlannerCopy, PreviewCopy, RouteMapCopy, NavigationCopy, FutureStopsCopy, SavedTripCopy, SettingsCopy, WelcomeCopy, PermissionCopy,
    )

    private fun constants(): Map<String, String> = objects.flatMap { obj ->
        obj.javaClass.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
            .map { field -> field.isAccessible = true; "${obj.javaClass.simpleName}.${field.name}" to field.get(null) as String }
    }.toMap()

    private fun formatted(): Map<String, String> = mapOf(
        "points" to CommonCopy.points(12),
        "works" to CommonCopy.works(3),
        "episode" to CommonCopy.episode(3),
        "stopOf" to CommonCopy.stopOf(3, 7),
        "straight" to CommonCopy.straightDistance(1_234.0),
        "duration" to CommonCopy.duration(130),
        "bangumi" to SearchCopy.searchBangumi("海街"),
        "empty" to SearchCopy.empty("海街"),
        "addedAll" to WorkCopy.addedAll(9),
        "source" to PointCopy.source("anitabi"),
        "overlap" to PointCopy.overlap(2),
        "clearBody" to TripCopy.clearBody(3),
        "pill" to TripCopy.pill(3),
        "tripsMeta" to TripsCopy.meta(7, PlannerCopy.WALK),
        "tripsProgress" to TripsCopy.progress(3, 7),
        "stay" to PlannerCopy.stay(15),
        "leg" to PreviewCopy.leg(PlannerCopy.WALK, 8, 600.0),
        "navLeg" to NavigationCopy.leg(2, 5),
        "navRemaining" to NavigationCopy.remaining(CommonCopy.distance(850.0)),
        "navTowards" to NavigationCopy.towards("海港站"),
        "navStops" to NavigationCopy.stopCount(4),
        "navPlatform" to NavigationCopy.platform("A"),
        "navProgress" to NavigationCopy.progress(1, 3),
    )

    private val banned = listOf(
        "索引", "核对", "发现数据", "提供方", "数据源", "缓存", "版本", "SDK",
        "智能", "一键", "轻松", "您", "哦", "呢", "啦", "成功", "!", "！",
    )

    @Test
    fun copyIsNotEmpty() {
        assertTrue(constants().size > 100)
    }

    @Test
    fun noBannedWordsOrPunctuation() {
        for ((key, text) in constants() + formatted()) {
            for (word in banned) assertTrue("$key contains '$word': $text", !text.contains(word))
            assertTrue("$key ends with a period: $text", !text.endsWith("。") && !text.endsWith("."))
            assertTrue("$key has surrounding spaces: '$text'", text == text.trim())
        }
    }

    @Test
    fun noEmoji() {
        for ((key, text) in constants() + formatted()) {
            val emoji = text.codePoints().anyMatch { it >= 0x1F000 || it in 0x2600..0x27BF }
            assertTrue("$key contains emoji: $text", !emoji)
        }
    }

    @Test
    fun unitsReadNaturally() {
        assertEquals("800 米", CommonCopy.distance(796.0))
        assertEquals("1.2 公里", CommonCopy.distance(1_234.0))
        assertEquals("120 公里", CommonCopy.distance(120_400.0))
        assertEquals("直线 1.2 公里", CommonCopy.straightDistance(1_234.0))
        assertEquals("8 分", CommonCopy.duration(8))
        assertEquals("2 小时", CommonCopy.duration(120))
        assertEquals("2 小时 10 分", CommonCopy.duration(130))
        assertEquals("EP03 08:12", CommonCopy.episodeBadge(3, 492))
        assertEquals("EP03", CommonCopy.episodeBadge(3, null))
        assertEquals(null, CommonCopy.episodeBadge(null, null))
        assertEquals("1:02:03", CommonCopy.timecode(3_723))
    }

    @Test
    fun welcomeKeepsTheLabelCiLooksFor() {
        assertEquals("初次使用设置", WelcomeCopy.LABEL)
        assertEquals("路线来自 Google Routes", NavigationCopy.SOURCE)
    }
}
