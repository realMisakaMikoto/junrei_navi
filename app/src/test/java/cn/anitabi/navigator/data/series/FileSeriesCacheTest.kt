package cn.anitabi.navigator.data.series

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileSeriesCacheTest {
    @get:Rule val folder = TemporaryFolder()

    private val group = SeriesGroup(listOf(1, 2), listOf(9), 1_000)
    private val nothing = emptyList<SeriesGroup>()

    private fun put(text: String) {
        val directory = File(folder.root, "series").apply { mkdirs() }
        File(directory, "groups.json").writeText(text)
    }

    @Test fun whatIsWrittenIsReadBack() {
        val groups = listOf(group, SeriesGroup(listOf(5), checkedAtMillis = 2_000))
        FileSeriesCache(folder.root).write(groups)
        assertEquals(groups, FileSeriesCache(folder.root).read())
        assertFalse(File(folder.root, "series/pending.json").exists())
    }

    @Test fun aSecondWriteReplacesTheFirst() {
        val cache = FileSeriesCache(folder.root)
        cache.write(listOf(group))
        cache.write(nothing)
        assertEquals(nothing, cache.read())
    }

    @Test fun nothingIsReadFromAMissingOrBrokenFile() {
        val cache = FileSeriesCache(folder.root)
        assertEquals(nothing, cache.read())
        for (text in listOf("", "{", "[]", """{"format":1,"groups":[{"members":"x"}]}""")) {
            put(text)
            assertEquals(text, nothing, cache.read())
        }
        cache.write(listOf(group))
        assertEquals(listOf(group), cache.read())
    }

    @Test fun anotherFormatIsNotReused() {
        put("""{"format":99,"groups":[{"members":[1],"checkedAtMillis":5}]}""")
        assertEquals(nothing, FileSeriesCache(folder.root).read())
    }

    @Test fun recordsThatMakeNoSenseAreLeftOut() {
        put(
            """{"format":1,"groups":[{"members":[],"checkedAtMillis":5},{"members":[-1],"checkedAtMillis":5},""" +
                """{"members":[3]},{"members":[4],"checkedAtMillis":5}]}""",
        )
        assertEquals(listOf(SeriesGroup(listOf(4), checkedAtMillis = 5)), FileSeriesCache(folder.root).read())
    }

    @Test fun aFileFarTooLargeIsNotRead() {
        put(" ".repeat(4 * 1024 * 1024) + """{"format":1,"groups":[{"members":[4],"checkedAtMillis":5}]}""")
        assertEquals(nothing, FileSeriesCache(folder.root).read())
    }

    @Test fun aFolderThatCannotBeMadeIsReported() {
        folder.newFile("series")
        assertThrows(IOException::class.java) { FileSeriesCache(folder.root).write(listOf(group)) }
    }
}
