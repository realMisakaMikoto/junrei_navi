package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.components.JournalSectionHeading
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun PlannerRouteOptions(
    state: PlannerUiState,
    today: LocalDate,
    zoneId: ZoneId,
    onObjectiveChange: (RouteObjective) -> Unit,
    onShowSchedule: () -> Unit,
    onShowTransitOptions: () -> Unit,
    onDwellChange: (String) -> Unit,
) {
    val transitPresentation = plannerTransitPresentation(
        mode = state.mode,
        executionStrategy = state.transitExecutionStrategy,
    )
    if (state.mode != TravelMode.TRANSIT) {
        SettingsSection(
            title = "路线偏好",
            subtitle = "选择时间或距离作为优先目标",
        ) {
            SettingsSelectionRow(
                title = "预计最快",
                subtitle = "优先缩短总行程时间",
                selected = state.objective == RouteObjective.FASTEST,
                enabled = !state.isLoading,
                onClick = { onObjectiveChange(RouteObjective.FASTEST) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingsSelectionRow(
                title = "距离最短",
                subtitle = "优先减少总行程距离",
                selected = state.objective == RouteObjective.SHORTEST,
                enabled = !state.isLoading,
                onClick = { onObjectiveChange(RouteObjective.SHORTEST) },
            )
        }
    } else if (transitPresentation.showExternalProviderMessage) {
        SettingsSection(
            title = "日本公交分段导航",
            subtitle = EXTERNAL_JAPAN_TRANSIT_PROVIDER_MESSAGE,
        ) {
            Text(
                "应用只安排巡礼点访问顺序；每一段都由你手动打开 Google 地图。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            )
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
            OutlinedTextField(
                value = state.dwellMinutesInput,
                onValueChange = onDwellChange,
                enabled = !state.isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                label = { Text("每个景点停留（分钟）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
    } else {
        SettingsSection(
            title = "公交行程",
            subtitle = "设置出发时间、路线偏好与景点停留时间",
        ) {
            if (transitPresentation.showTransitSchedule) {
                TransitSettingRow(
                    icon = Icons.Rounded.Schedule,
                    label = "行程时间",
                    value = transitScheduleLabel(
                        mode = state.transitTimeMode,
                        date = state.transitDate,
                        time = state.transitTime,
                        today = today,
                    ),
                    enabled = !state.isLoading,
                    onClick = onShowSchedule,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (transitPresentation.showTransitFilters) {
                TransitSettingRow(
                    icon = Icons.Rounded.Tune,
                    label = "路线选项",
                    value = transitOptionsSummaryLabel(
                        state.transitRoutingPreference,
                        state.transitTravelModes,
                    ),
                    enabled = !state.isLoading,
                    onClick = onShowTransitOptions,
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
            }
            OutlinedTextField(
                value = state.dwellMinutesInput,
                onValueChange = onDwellChange,
                enabled = !state.isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                label = { Text("每个景点停留（分钟）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Text(
                "时间以设备时区 ${zoneId.id} 为准",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            )
        }
    }
}

@Composable
internal fun SettingsSection(
    title: String,
    subtitle: String,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Column {
        JournalSectionHeading(title, Modifier.padding(bottom = 12.dp), subtitle)
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            content = { Column(content = content) },
        )
    }

}

@Composable
internal fun SettingsSelectionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    leadingIcon: ImageVector? = null,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                role = Role.RadioButton
                this.selected = selected
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                Icon(
                    leadingIcon,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(24.dp)
                        .padding(end = 2.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            SelectionIndicator(selected = selected)
        }
    }
}

@Composable
internal fun SelectionIndicator(selected: Boolean) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        border = BorderStroke(
            2.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        ),
        modifier = Modifier.size(24.dp),
    ) {
        if (selected) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
internal fun PointSelectionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    inset: Boolean = false,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f) else Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                stateDescription = if (selected) "已选择" else "未选择"
            },
    ) {
        Row(
            modifier = Modifier.padding(
                start = if (inset) 28.dp else 14.dp,
                end = 14.dp,
                top = 12.dp,
                bottom = 12.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.Place,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                Text(
                    title,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Icon(
                Icons.Rounded.ArrowDropDown,
                contentDescription = "展开巡礼点选择",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
