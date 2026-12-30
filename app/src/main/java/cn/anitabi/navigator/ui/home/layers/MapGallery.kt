package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.discovery.DiscoveryImage
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.home.HomeNearby
import cn.anitabi.navigator.ui.home.AreaWork
import cn.anitabi.navigator.ui.home.sceneBadge

/** Panning changes only the works and counts below the search field. */
@Composable
internal fun MapWorks(
    works: List<AreaWork>, covers: Boolean, open: (Long) -> Unit, modifier: Modifier = Modifier,
) {
    if (works.isEmpty()) return
    val c = LocalAppColors.current
    key(works.first().subject.id) {
        LazyRow(modifier.fillMaxWidth().padding(top = Space.xxs).testTag("map_works"),
            horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            items(works, key = { it.subject.id }) { item ->
                val work = item.subject
                val tint = workColor(work.color, work.id)
                Surface(Modifier.heightIn(min = Size.touch),
                    shape = Shapes.pill, color = c.surface, shadowElevation = 3.dp) {
                    Row(Modifier.testTag("map_work_${work.id}").heightIn(min = Size.touch)
                        .clickable(role = Role.Button) { open(work.id) }.padding(Space.xs),
                        horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                        val image = work.anime.imageUrl
                        if (covers && image != null) {
                            DiscoveryImage(image, AnitabiImageVariant.THUMBNAIL,
                                Modifier.size(36.dp).clip(CircleShape).border(1.dp, tint, CircleShape), compact = true)
                        } else WorkDot(tint)
                        Text(work.name, Modifier.widthIn(max = 140.dp), color = c.ink,
                            style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Box(Modifier.defaultMinSize(32.dp, 32.dp).background(tint.copy(alpha = .18f), Shapes.pill)
                            .padding(horizontal = Space.s), contentAlignment = Alignment.Center) {
                            Text(item.count.toString(), style = MaterialTheme.typography.labelLarge, color = c.ink)
                        }
                    }
                }
            }
        }
    }
}

/** Prefer the map view. The nearby list already respects pinned works and location consent. */
internal fun areaPhotos(discovery: DiscoveryUiState, nearby: HomeNearby?): List<DiscoveryPoint> {
    val ids = if (discovery.areaIds.isNotEmpty()) discovery.areaIds.asSequence()
        else (nearby as? HomeNearby.Found)?.entries.orEmpty().asSequence().map { it.pointId }
    return ids.mapNotNull(discovery.pointsById::get).filter { !it.imageUrl.isNullOrBlank() }
        .distinctBy { it.imageUrl }.take(12).toList()
}

@Composable
internal fun PhotoStrip(
    points: List<DiscoveryPoint>, subjects: Map<Long, DiscoverySubject>, open: (String, Boolean) -> Unit, modifier: Modifier = Modifier,
) {
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth().padding(bottom = Space.m)) {
        SectionTitle("这一带的取景")
        LazyRow(Modifier.fillMaxWidth().testTag("area_photos"), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            items(points, key = { it.id }) { point ->
                Column(Modifier.width(if (isLargeText()) 192.dp else 164.dp).clip(Shapes.thumb)
                    .clickable(role = Role.Button) { open(point.id, false) }.testTag("area_photo_${point.id}")) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1.55f).clip(Shapes.thumb)) {
                        DiscoveryImage(point.imageUrl, AnitabiImageVariant.THUMBNAIL,
                            Modifier.matchParentSize(), compact = true, background = c.surfaceStrong)
                        sceneBadge(point)?.let { PhotoCaption(it, Modifier.align(Alignment.BottomStart)) }
                    }
                    Text(point.displayName, Modifier.padding(top = Space.xs), color = c.ink,
                        style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    subjects[point.subjectId]?.let {
                        Text(it.name, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PhotoCaption(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(Space.xs).background(Color.Black.copy(alpha = .76f), Shapes.badge)
        .padding(horizontal = Space.s, vertical = Space.xxs), color = Color.White,
        style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
}
