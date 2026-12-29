package cn.anitabi.navigator.data.offline

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.ui.map.streetStyle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MapAreaTest {
    private val center = GeoPoint(35.065, 136.691)
    private val area = MapArea(center, 1500)

    @Test fun coldOfflineSearchKeepsDetailedScenesOnceAndNeverIndexesPrivatePlaces() {
        val subject = Anime(15, "作品")
        val scene = Scene(PilgrimagePoint("15::a", "走廊", center), subject, city = "桑名", episode = "3",
            timecodeSeconds = 92.0, description = "参考资料", group = "同地")
        val personal = scene.copy(point = scene.point.copy(id = "15::home", name = "住处"), personal = true)
        val full = OfflineBundle("一", area, listOf(scene, personal), updated = 1)
        val partial = OfflineBundle("二", area, listOf(scene.copy(detailsLoaded = false, episode = null)), updated = 2)
        val result = requireNotNull(offlineSnapshot(listOf(partial, full)))
        assertEquals(listOf(scene.id), result.subjects.single().pointIds)
        assertEquals("桑名", result.subjects.single().city)
        val saved = result.points.single()
        assertEquals("3", saved.episode)
        assertEquals(92.0, saved.timecodeSeconds)
        assertEquals("参考资料", saved.description)
        assertEquals("同地", saved.groupId)
        assertEquals(scene.point, saved.toPilgrimagePoint())
        assertFalse(result.endVersionVerified)
        assertNull(offlineSnapshot(listOf(full.copy(scenes = listOf(personal)))))
    }

    @Test fun activeInspectionsAreNeverCalledFailures() {
        val pack = OfflineBundle("Area", area, emptyList())
        val check = BundleCheck(pack, 1, 2, mapOf("x" to ReferenceReadiness.ERROR, "y" to ReferenceReadiness.READY), 50)
        val task = DownloadStatus(pack.id, "data", sceneId = "x")
        assertEquals("正在下载参考图", check.photoStatus("x", task))
        assertEquals("等待核验", check.photoStatus("x", task.copy(sceneId = "y")))
        assertEquals("可对照", check.photoStatus("y", task))
        assertEquals("参考图下载失败", check.photoStatus("x", null))
        assertEquals("参考图下载失败", check.photoStatus("x", task.copy(id = "other")))
    }

    @Test fun coversAreSavedOnceAndEarlierDownloadsCanShowAFrameInstead() {
        val work = Anime(15, "作品", imageUrl = "https://lain.bgm.tv/pic/cover/l/ab/cd/15_foo.jpg")
        val image = "https://image.anitabi.cn/points/15/frame.jpg"
        val scene = Scene(PilgrimagePoint("15::x", "走廊", center, imageUrl = image), work)
        val nearby = scene.copy(point = scene.point.copy(id = "15::y"))
        val book = OfflineBundle("旅程", area, listOf(scene, nearby))
        val cover = book.covers.single()
        assertTrue(cover in book.images)
        assertEquals(cover, offlineSnapshot(listOf(book))!!.subjects.single().anime.imageUrl)
        assertEquals(image, offlineSnapshot(listOf(book)) { it != cover }!!.subjects.single().anime.imageUrl)
        assertNull(offlineSnapshot(listOf(book)) { false }!!.subjects.single().anime.imageUrl)
    }

    @Test fun actualKuwanaBlockAndEveryParentAreRetained() {
        val keys = area.tiles()
        assertTrue("14/14412/6486.pbf" in keys)
        assertEquals("0/0/0.pbf", keys.last())
        assertEquals(keys.size, keys.distinct().size)
        assertTrue(area.contains(center))
        assertFalse(area.contains(GeoPoint(35.1, 136.69)))
        assertTrue(MapArea(GeoPoint(0.0, 179.998), 1000).contains(GeoPoint(0.0, -179.999)))
        assertTrue(MapArea(GeoPoint(0.0, 179.998), 1000).tiles().any { it.startsWith("14/0/") })
        assertTrue(MapArea(GeoPoint(82.0, 15.0), 50_000).tiles().size > MAP_TILE_LIMIT)
    }

    @Test fun twoStylesHaveNoRemoteDependencies() {
        for (dark in listOf(true, false)) {
            val text = streetStyle(dark)
            val layers = Json.parseToJsonElement(text).jsonObject.getValue("layers").jsonArray
            assertTrue(layers.size >= 15)
            assertTrue(text.contains("https://$ATLAS_HOST/"))
            assertFalse(text.contains("access_token"))
            assertTrue(text.contains("OpenStreetMap"))
        }
    }

    @Test fun unknownEndpointsAndOversizedFilesAreRefused() {
        val real = "https://tiles.openfreemap.org/planet/20261220_080001_pt/"
        fun prefix(value: String) = planetPrefix("""{"tiles":["$value{z}/{x}/{y}.pbf"]}""")
        assertEquals(real, prefix(real))
        assertNull(prefix("https://other.invalid/"))
        assertNull(prefix(real + "../"))
        assertThrows(FileLimit::class.java) { ByteArray(9).inputStream().boundedBytes(8) }
        val dir = Files.createTempDirectory("pack").toFile()
        try {
            val path = File(dir, "data")
            path.replaceBytes(byteArrayOf(1))
            path.replaceBytes(byteArrayOf(2, 3))
            assertArrayEquals(byteArrayOf(2, 3), path.readBytes())
            assertEquals(1, dir.listFiles()!!.size)
        } finally { dir.deleteRecursively() }
    }

    @Test fun coverageAndMissingReferenceAreIndependent() {
        val scene = Scene(PilgrimagePoint("1", "六华苑", center))
        val next = Scene(PilgrimagePoint("2", "另一个街区", GeoPoint(35.15, 136.68)))
        val bundle = OfflineBundle("桑名", area, listOf(scene))
        val good = BundleCheck(bundle, 40, 40, mapOf("1" to ReferenceReadiness.MISSING), 4200)
        assertTrue(good.prepared)
        assertFalse(good.copy(references = mapOf("1" to ReferenceReadiness.SMALL)).prepared)
        assertEquals(listOf(next), good.changesFrom(listOf(scene, next)))
        assertFalse(good.copy(bundle = bundle.copy(scenes = listOf(scene, next))).prepared)
    }
}
