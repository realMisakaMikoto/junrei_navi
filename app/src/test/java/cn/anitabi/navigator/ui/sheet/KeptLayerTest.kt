package cn.anitabi.navigator.ui.sheet

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Measured
import androidx.compose.ui.layout.VerticalAlignmentLine
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.effectsTest
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Test

/** The parts of a card with a counter in each, drawn below the map or beside it. */
class KeptLayerTest {
    private var layer by mutableStateOf("home")

    /** The layers on the card: two while one gives way to the other. */
    private var drawn by mutableStateOf(listOf("home"))
    private var wide by mutableStateOf(false)
    private var folded by mutableStateOf(false)

    /** The home page keeps what a layer saves once more, for when the user comes back to it. */
    private var isHome = false
    private val counters = mutableMapOf<String, Counter>()

    @Test
    fun whatAPartRemembersGoesWithItToTheOtherSideOfTheWindow() {
        val parts = listOf("home:header", "home:body", "home:footer")
        onScreen { frame ->
            parts.forEach { counters.getValue(it).count(3) }
            wide = true
            frame()
            assertEquals(listOf(3, 3, 3), parts.map { counters.getValue(it).saved })
            assertEquals("also what is not saved", 3, counters.getValue("home:body").remembered)
            wide = false
            frame()
            assertEquals(3, counters.getValue("home:body").saved)
        }
    }

    @Test
    fun aTurnedPhoneFindsWhatWasSavedAtTheOtherPlace() {
        val saved = onScreen { counters.getValue("home:body").count(4) }
        wide = true
        onScreen(saved) { assertEquals(4, counters.getValue("home:body").saved) }
        wide = false
        onScreen(saved) { assertEquals(4, counters.getValue("home:body").saved) }
    }

    @Test
    fun aPhoneTurnedWhileLayersChangeDoesNotMixThemUp() {
        val saved = onScreen { frame ->
            counters.getValue("home:body").count(5)
            changeTo("work", frame)
            counters.getValue("work:body").count(2)
        }
        wide = true
        drawn = listOf("work")
        onScreen(saved) { assertEquals(2, counters.getValue("work:body").saved) }
    }

    @Test
    fun aFoldedCardIsFoundAsItWasLeft() {
        val saved = onScreen { frame ->
            counters.getValue("home:body").count(6)
            folded = true
            frame()
            folded = false
            frame()
            assertEquals(6, counters.getValue("home:body").saved)
            folded = true
            frame()
        }
        folded = false
        onScreen(saved) { assertEquals("and so it is after the phone was turned", 6, counters.getValue("home:body").saved) }
    }

    @Test
    fun aLayerThatWasLeftBeginsAnew() {
        onScreen { frame ->
            counters.getValue("home:header").count(7)
            counters.getValue("home:body").count(7)
            folded = true
            frame()
            changeTo("work", frame)
            drawn = listOf("work")
            frame()
            folded = false
            changeTo("home", frame)
            assertEquals(0, counters.getValue("home:header").saved)
            assertEquals("nothing is left of the list that was folded away", 0, counters.getValue("home:body").saved)
        }
    }

    @Test
    fun goingStraightBackFindsTheLayerThatWasStillLeaving() {
        val saved = onScreen { frame ->
            counters.getValue("home:body").count(8)
            changeTo("work", frame)
            layer = "home"
            frame()
            drawn = listOf("home")
            frame()
            assertEquals(8, counters.getValue("home:body").saved)
        }
        onScreen(saved) { assertEquals(8, counters.getValue("home:body").saved) }
    }

    /** The card is folded while its new layer comes in, and the layer that had half gone is called back. */
    @Test
    fun aLayerThatComesBackBeforeItsTitleHasGoneIsStillOneLayer() {
        isHome = true
        onScreen { frame ->
            changeTo("work", frame)
            folded = true
            frame()
            layer = "home"
            frame()
            folded = false
            drawn = listOf("home")
            frame()
            counters.getValue("home:header").count(9)
            frame()
            wide = true
            frame()
            assertEquals(9, counters.getValue("home:header").saved)
        }
    }

    private fun changeTo(next: String, frame: () -> Unit) {
        drawn = listOf(layer, next)
        layer = next
        frame()
    }

    /** Shows the card as a screen that starts with what was [saved], and gives back what there is to save at the end. */
    private fun onScreen(
        saved: Map<String, List<Any?>> = emptyMap(),
        body: TestScope.(frame: () -> Unit) -> Unit,
    ): Map<String, List<Any?>> {
        val registry = SaveableStateRegistry(saved) { true }
        var kept = emptyMap<String, List<Any?>>()
        effectsTest(content = { CompositionLocalProvider(LocalSaveableStateRegistry provides registry) { Card() } }) { frame ->
            body(frame)
            kept = registry.performSave()
        }
        return kept
    }

    @Composable
    private fun Card() {
        val memory = rememberLayerMemory()
        val holder = rememberSaveableStateHolder()
        val current = if (isHome) layerOf(layer).keptIn(holder, layer) else layerOf(layer)
        memory.show(layer, 0, current)
        if (wide) Parts(memory, current, showsBody = true) else Parts(memory, current, showsBody = !folded)
    }

    @Composable
    private fun Parts(memory: LayerMemory, current: SheetLayer, showsBody: Boolean) {
        drawn.forEach { key(it) { KeptPart(memory, it, current) { shown -> shown.header(NoColumn) } } }
        if (!showsBody) return
        drawn.forEach {
            key(it) {
                KeptPart(memory, it, current) { shown ->
                    shown.body(NoColumn)
                    shown.footer?.invoke(NoColumn)
                }
            }
        }
    }

    private fun layerOf(name: String) = SheetLayer(
        header = { Counted("$name:header") },
        body = { Counted("$name:body") },
        footer = { Counted("$name:footer") },
        leastBody = 0.dp,
    )

    private fun SheetLayer.keptIn(holder: SaveableStateHolder, name: String) = SheetLayer(
        header = { holder.SaveableStateProvider("$name:title") { header(this) } },
        body = { holder.SaveableStateProvider(name) { body(this) } },
        footer = footer,
        leastBody = leastBody,
    )

    @Composable
    private fun Counted(name: String) {
        var saved by rememberSaveable { mutableIntStateOf(0) }
        var remembered by remember { mutableIntStateOf(0) }
        counters[name] = Counter(saved, remembered) { times ->
            saved += times
            remembered += times
        }
    }

    private class Counter(val saved: Int, val remembered: Int, val count: (Int) -> Unit)

    private object NoColumn : ColumnScope {
        override fun Modifier.weight(weight: Float, fill: Boolean) = this
        override fun Modifier.align(alignment: Alignment.Horizontal) = this
        override fun Modifier.alignBy(alignmentLine: VerticalAlignmentLine) = this
        override fun Modifier.alignBy(alignmentLineBlock: (Measured) -> Int) = this
    }
}
