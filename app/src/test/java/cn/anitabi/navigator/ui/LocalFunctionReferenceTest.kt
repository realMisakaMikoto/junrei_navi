package cn.anitabi.navigator.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `::name` of a function inside another one is equal to every other such reference, whatever each has
 * captured. Compose compares what it is handed, so it keeps the very first and goes on with the values
 * of that time: 开始导航 once did nothing after a permission question, because there had been no trip
 * when the page appeared. A lambda is told apart from the next one.
 */
class LocalFunctionReferenceTest {
    @Test
    fun `no local function is handed on by its name in the user interface`() {
        val sources = File("src/main/java/cn/anitabi/navigator/ui").walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue("the sources were not found", sources.size > 100)

        val found = sources.flatMap { file -> localReferences(file.readLines()).map { "${file.name}: $it" } }
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun `it tells a local function from others`() {
        val source = """
            fun page() {
                fun finish() = Unit
                remember(::finish)
                remember { finish() }
                remember(viewModel::finish)
            }

            class Model {
                fun load() = Unit
                fun start() = run(::load)
            }
        """.trimIndent()
        assertEquals(listOf("remember(::finish)"), localReferences(source.lines()))
    }

    /** The lines that hand on a function declared inside a top-level one. Members of a class are bound to their object. */
    private fun localReferences(lines: List<String>): List<String> {
        val starts = lines.indices.filter { lines[it].isNotEmpty() && lines[it].first().isLetter() }
        return starts.zip(starts.drop(1) + lines.size).flatMap { (start, end) ->
            val block = lines.subList(start, end)
            if (!TOP_LEVEL_FUNCTION.containsMatchIn(block.first())) return@flatMap emptyList()
            val names = block.drop(1).mapNotNull { LOCAL_FUNCTION.find(it)?.groupValues?.get(1) }.toSet()
            block.filter { line -> REFERENCE.findAll(line).any { it.groupValues[1] in names } }.map(String::trim)
        }
    }

    private companion object {
        val TOP_LEVEL_FUNCTION = Regex("""^(?:(?:private|internal|public|suspend|inline) )*fun """)
        val LOCAL_FUNCTION = Regex("""^\s+(?:suspend )?fun (?:<[^>]+> )?(\w+)\(""")
        val REFERENCE = Regex("""(?<![\w>\])?])::(\w+)""")
    }
}
