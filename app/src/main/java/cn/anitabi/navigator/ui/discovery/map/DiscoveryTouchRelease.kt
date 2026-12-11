package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Records where each finger lifts on the map, without consuming anything: the SDK view below
 * still gets every touch. The map view fills this node, so its pixels are the map's.
 */
internal fun Modifier.observeTouchRelease(state: DiscoveryMapState): Modifier = pointerInput(state) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type != PointerEventType.Release) continue
            event.changes.firstOrNull()?.let { state.lastTouchRelease = ScreenPoint(it.position.x, it.position.y) }
        }
    }
}
