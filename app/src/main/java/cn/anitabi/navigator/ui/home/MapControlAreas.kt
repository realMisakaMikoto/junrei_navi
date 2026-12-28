package cn.anitabi.navigator.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import cn.anitabi.navigator.ui.discovery.map.ScreenRect

/** Pills change width with the count, font scale and side panel. Measure the actual touch areas. */
@Stable
internal class MapControlAreas {
    private var origin by mutableStateOf(Offset.Zero)
    private val controls = mutableStateMapOf<String, Rect>()

    val mapOrigin = Modifier.onGloballyPositioned { origin = it.positionInRoot() }

    @Composable
    fun reserve(key: String): (LayoutCoordinates) -> Unit {
        DisposableEffect(this, key) { onDispose { controls.remove(key) } }
        return { controls[key] = it.boundsInRoot() }
    }

    fun onMap(): List<ScreenRect> = controls.values.mapNotNull { rect ->
        if (rect.isEmpty) null else ScreenRect(
            rect.left - origin.x, rect.top - origin.y, rect.right - origin.x, rect.bottom - origin.y,
        )
    }
}
