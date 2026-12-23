package cn.anitabi.navigator.data.discovery

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiscoveryCacheTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun atomicVersionSwitchKeepsOnlyCurrentAndPreviousGeneration() {
        val cache = FileDiscoveryCache(temporary.root)
        val first = DiscoveryParser.index(indexFixture())
        val second = DiscoveryParser.index(indexFixture(modified = 200))
        val third = DiscoveryParser.index(indexFixture(modified = 300))
        cache.write(first)
        cache.write(second)
        cache.write(third)
        assertEquals(third, cache.read())
        assertEquals(setOf("current.json", "previous.json"), File(temporary.root, "discovery").list()!!.toSet())
        File(temporary.root, "discovery/current.json").writeText("broken")
        assertEquals(second, cache.read())
    }

    @Test fun corruptedNewFileCannotDestroyLastUsableGeneration() {
        val cache = FileDiscoveryCache(temporary.root)
        val first = DiscoveryParser.index(indexFixture())
        cache.write(first)
        cache.write(DiscoveryParser.index(indexFixture(modified = 200)))
        File(temporary.root, "discovery/current.json").writeText("broken")
        val third = DiscoveryParser.index(indexFixture(modified = 300))
        cache.write(third)
        File(temporary.root, "discovery/current.json").writeText("broken again")
        assertEquals(first, cache.read())
    }

    @Test fun invalidSnapshotCannotReplaceValidCache() {
        val cache = FileDiscoveryCache(temporary.root)
        val original = DiscoveryParser.index(indexFixture())
        cache.write(original)
        assertThrows(IllegalArgumentException::class.java) { cache.write(original.copy(pageSize = 0)) }
        assertEquals(original, cache.read())
    }

    @Test fun previousGenerationFallbackCannotClaimFreshness() {
        val cache = FileDiscoveryCache(temporary.root)
        val index = DiscoveryParser.index(indexFixture())
        val complete = DiscoveryParser.merge(index, DiscoveryParser.page(pageFixture(listOf(1, 2, 3))))
            .copy(loadedPages = setOf(0, 1), endVersionVerified = true)
        cache.write(complete)
        cache.write(DiscoveryParser.index(indexFixture(modified = 200)))
        File(temporary.root, "discovery/current.json").writeText("broken")
        assertTrue(cache.read()!!.detailsComplete)
        assertFalse(cache.read()!!.detailsCurrent)
    }

    /** Half a list would fill the storage, and then no trip and no setting could be kept either. */
    @Test fun aWriteThatFailsHalfWayGivesTheSpaceBack() {
        val cache = FileDiscoveryCache(temporary.root)
        val first = DiscoveryParser.index(indexFixture())
        cache.write(first)
        val next = largeSnapshot()
        val full = next.copy(points = object : AbstractList<DiscoveryPoint>() {
            override val size = next.points.size
            override fun get(index: Int): DiscoveryPoint {
                if (index == size / 2 && pending().length() > 0) throw IOException("Synthetic full storage")
                return next.points[index]
            }
        })
        assertThrows(IOException::class.java) { cache.write(full) }
        assertEquals(listOf("current.json"), File(temporary.root, "discovery").list()!!.toList())
        assertEquals(first, cache.read())
    }

    @Test fun aWriteThatCannotTakeItsPlaceGivesTheSpaceBack() {
        val cache = FileDiscoveryCache(temporary.root)
        val first = DiscoveryParser.index(indexFixture())
        cache.write(first)
        File(temporary.root, "discovery/previous.json/occupied").mkdirs()
        assertThrows(IOException::class.java) { cache.write(DiscoveryParser.index(indexFixture(modified = 200))) }
        assertFalse(pending().exists())
        assertEquals(first, cache.read())
    }

    @Test fun whatAWriteLeftThatEndedWithTheAppIsRemoved() {
        FileDiscoveryCache(temporary.root).write(DiscoveryParser.index(indexFixture()))
        pending().writeText("half a list")
        assertNotNull(FileDiscoveryCache(temporary.root).read())
        assertFalse(pending().exists())
    }

    @Test fun textThatSpansStreamBuffersSurvivesARoundTrip() {
        val cache = FileDiscoveryCache(temporary.root)
        val snapshot = largeSnapshot()
        cache.write(snapshot)
        assertEquals(snapshot, cache.read())
        assertEquals(snapshot, FileDiscoveryCache(temporary.root).read())
    }

    /** The full place list is tens of megabytes; a whole-document copy exhausts a 192 MB heap. */
    @Test fun readingAndWritingNeverHoldTheWholeDocument() {
        val snapshot = largeSnapshot()
        val warmUp = FileDiscoveryCache(temporary.newFolder("warm-up"))
        warmUp.write(snapshot)
        warmUp.read()
        val cache = FileDiscoveryCache(temporary.root)
        val written = allocatedBytes { cache.write(snapshot) }
        val size = File(temporary.root, "discovery/current.json").length()
        val rewritten = allocatedBytes { cache.write(snapshot.copy(checkedAtMillis = 1)) }
        val read = allocatedBytes { cache.read() }
        assertTrue("write allocated $written bytes for a $size byte file", written < size)
        assertTrue("rewrite allocated $rewritten bytes for a $size byte file", rewritten < size)
        // The decoded places are allocated either way: about 3 times the size streamed, 10 times through a string.
        assertTrue("read allocated $read bytes for a $size byte file", read < size * 5)
    }

    private fun pending() = File(temporary.root, "discovery/pending.json")

    private fun largeSnapshot(): DiscoverySnapshot {
        val index = DiscoveryParser.index(indexFixture(count = 2_000, pageSize = 50))
        return index.copy(points = index.points.mapIndexed { position, point ->
            point.copy(description = "\u5723\u5730\uD83D\uDDFE \"$position\"\\\n".repeat(60 + position % 7))
        })
    }

    /** Bytes the current thread allocates in [block]; the JVM-only bean is absent from android.jar. */
    private fun allocatedBytes(block: () -> Unit): Long {
        val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val counter = Class.forName("com.sun.management.ThreadMXBean")
            .getMethod("getCurrentThreadAllocatedBytes")
        val before = counter.invoke(bean) as Long
        block()
        return counter.invoke(bean) as Long - before
    }
}
