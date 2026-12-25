package cn.anitabi.navigator.ui.sheet

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.movableContentWithReceiverOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder

private typealias Part = @Composable ColumnScope.() -> Unit
private typealias MovablePart = @Composable ColumnScope.(Part) -> Unit

private const val HEADER = "header"
private const val BODY = "body"
private const val FOOTER = "footer"

/**
 * The parts of the layer [key] with all they remember: where a list stands, which group is folded,
 * a photo in full size, a question that waits for its answer.
 *
 * The card below the map and the one beside it draw the parts at two places of the page, and what
 * a composable remembers or saves belongs to its place, so every turn of the phone would lose it.
 * A part is therefore movable content: that is a place of its own, and what was saved there is found
 * wherever it is drawn. The list of a folded card is not drawn at all; what it saves waits in [holder],
 * which also keeps two layers apart while one gives way to the other.
 */
internal class KeptLayer(private val key: Any, private val holder: SaveableStateHolder) {
    private val header = movable(HEADER)
    private val body = movable(BODY)
    private val footer = movable(FOOTER)

    /** [layer], which is this one as it looks now, with parts that remember what they did before. */
    fun of(layer: SheetLayer) = SheetLayer(
        header = placed(header, layer.header),
        body = placed(body, layer.body),
        footer = layer.footer?.let { placed(footer, it) },
        leastBody = layer.leastBody,
    )

    fun forget() = listOf(HEADER, BODY, FOOTER).forEach { holder.removeState(idOf(it)) }

    private fun movable(name: String): MovablePart = movableContentWithReceiverOf<ColumnScope, Part> { part ->
        holder.SaveableStateProvider(idOf(name)) { part() }
    }

    private fun placed(movable: MovablePart, part: Part): Part = { movable(part) }

    private fun idOf(name: String) = "$key:$name"
}

/** Draws [part] of the layer [key], and tells [memory] when it is there and when it is gone. */
@Composable
internal fun KeptPart(memory: LayerMemory, key: Any, current: SheetLayer, part: @Composable (SheetLayer) -> Unit) {
    val kept = remember { memory.kept(key) }
    DisposableEffect(kept) {
        memory.drawn(key)
        onDispose { memory.drawnNoMore(key) }
    }
    memory.layerFor(key, current)?.let { part(kept.of(it)) }
}
