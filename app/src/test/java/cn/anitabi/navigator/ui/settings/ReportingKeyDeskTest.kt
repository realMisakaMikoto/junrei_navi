package cn.anitabi.navigator.ui.settings

import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.direct.UsageCounter
import cn.anitabi.navigator.security.ApiKey
import cn.anitabi.navigator.security.ApiKeys
import cn.anitabi.navigator.security.KeyService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportingKeyDeskTest {
    private val stored = MemoryDesk()
    private var changes = 0
    private val desk = ReportingKeyDesk(stored) { changes++ }

    @Test
    fun `another service is a change, the same one again is not`() {
        desk.choose(RouteSource.OFFICIAL)
        assertEquals(0, changes)
        desk.choose(RouteSource.OWN_KEYS)
        assertEquals(RouteSource.OWN_KEYS, stored.source())
        assertEquals(1, changes)
    }

    @Test
    fun `a key counts once it is stored, and when it is removed`() = runBlocking {
        val key = ApiKey("test-only-google-key")
        stored.canStore = false
        assertFalse(desk.save(KeyService.GOOGLE, key))
        assertEquals("Nothing is different from before", 0, changes)

        stored.canStore = true
        assertTrue(desk.save(KeyService.GOOGLE, key))
        assertEquals(1, changes)

        desk.check(KeyService.GOOGLE)
        assertEquals("A test changes nothing", 1, changes)

        desk.remove(KeyService.GOOGLE)
        assertEquals(2, changes)
    }

    @Test
    fun `a choice and a deletion the phone could not keep are no change`() = runBlocking {
        stored.canStore = false

        assertFalse(desk.choose(RouteSource.OWN_KEYS))
        assertFalse(desk.remove(KeyService.GOOGLE))

        assertEquals(RouteSource.OFFICIAL, desk.source())
        assertEquals("What was wrong with the service still is", 0, changes)
        assertTrue("The one that is in use needs no writing", desk.choose(RouteSource.OFFICIAL))
    }

    @Test
    fun `the key of the map changes nothing for the routes`() = runBlocking {
        assertTrue(desk.save(KeyService.MAPBOX, ApiKey("test-only-map-key")))
        desk.remove(KeyService.MAPBOX)
        assertEquals(0, changes)
    }

    private class MemoryDesk : KeyDesk {
        private val held = MutableStateFlow<Map<KeyService, ApiKey>>(emptyMap())
        private var source = RouteSource.OFFICIAL
        var canStore = true

        override val keys = object : ApiKeys {
            override val keys = held
        }

        override fun source() = source
        override fun choose(source: RouteSource): Boolean {
            if (canStore) this.source = source
            return canStore
        }

        override suspend fun save(service: KeyService, key: ApiKey) = canStore
        override suspend fun remove(service: KeyService) = canStore
        override suspend fun check(service: KeyService) = Unit
        override suspend fun checkServer(): Set<MapProvider> = emptySet()
        override suspend fun used(counter: UsageCounter) = 0
    }
}
