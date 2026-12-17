package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Map
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Space

/** The way out under a failure that a map app may get around. */
@Composable
internal fun ExternalMapAction(onClick: () -> Unit, modifier: Modifier = Modifier) = OutlineButton(
    text = ExternalMapCopy.OPEN,
    onClick = onClick,
    modifier = modifier.fillMaxWidth().padding(top = Space.m).testTag("external-map-action"),
    icon = Icons.Rounded.Map,
)
