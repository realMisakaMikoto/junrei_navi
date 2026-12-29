package cn.anitabi.navigator.data.places

import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.core.model.GeoPoint
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

/** Read the actual installed files, including any transformations made by the Android packager. */
class BundledGuideInstrumentedTest {
    @Test fun installedAssetsLocateShotsAndFindStationsWithoutNetwork() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val guide = PlaceGuide { context.assets.open("places/$it") }
        guide.prepare(this)
        val area = withTimeout(20000) { guide.areas.filterNotNull().first() }
        val first = GeoPoint(35.331419, 139.620210)
        assertEquals("横滨市金泽区", area.city(first))
        assertTrue(area.label(GeoPoint(51.507, -0.128))!!.endsWith("附近"))
        assertEquals("金沢八景駅", guide.search("金泽八景", first).first().label)
        assertEquals("新宿駅", guide.search("Shinjuku", first).first().label)
        assertTrue(guide.search("", GeoPoint(51.507, -0.128), DestinationType.STATION).isNotEmpty())
        assertFalse(guide.facts("東京国立博物館", GeoPoint(35.71904, 139.77597))?.hours.isNullOrEmpty())
    }
}
