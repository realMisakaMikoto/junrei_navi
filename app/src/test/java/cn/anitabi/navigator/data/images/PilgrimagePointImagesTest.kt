package cn.anitabi.navigator.data.images

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.ui.copy.CommonCopy
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a place takes over from the same place as another trip or the draft knows it. */
class PilgrimagePointImagesTest {
    @Test
    fun `a place gets its name, and says the work only where its own trip does`() {
        val nameless = place(CommonCopy.NAME_NOT_LOADED)
        val namelessOfSeveral = place("《作品》· ${CommonCopy.NAME_NOT_LOADED}")

        for (known in listOf(place("海港站"), place("《作品》· 海港站"))) {
            assertEquals("a trip of one work", "海港站", nameless.withMissingLooksOf(known).name)
            assertEquals("a trip of several", "《作品》· 海港站", namelessOfSeveral.withMissingLooksOf(known).name)
        }
    }

    @Test
    fun `what a place has already stays, and one that nobody knows stays as it is`() {
        val picture = "https://image.anitabi.cn/points/synthetic/image.jpg"
        val own = place("灯塔").copy(imageUrl = picture)

        assertEquals(own, own.withMissingLooksOf(place("海港站").copy(imageUrl = "https://image.anitabi.cn/points/synthetic/other.jpg")))
        assertEquals(own, own.withMissingLooksOf(null))
        assertEquals("the picture alone", place("灯塔").copy(imageUrl = picture), place("灯塔").withMissingLooksOf(own))
    }

    private fun place(name: String) = PilgrimagePoint("1::a", name, GeoPoint(35.0, 139.0))
}
