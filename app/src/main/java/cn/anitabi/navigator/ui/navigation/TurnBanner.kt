package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsBoat
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.ForkLeft
import androidx.compose.material.icons.rounded.ForkRight
import androidx.compose.material.icons.rounded.Merge
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Signpost
import androidx.compose.material.icons.rounded.Straight
import androidx.compose.material.icons.rounded.TripOrigin
import androidx.compose.material.icons.rounded.TurnLeft
import androidx.compose.material.icons.rounded.TurnRight
import androidx.compose.material.icons.rounded.TurnSharpLeft
import androidx.compose.material.icons.rounded.TurnSharpRight
import androidx.compose.material.icons.rounded.TurnSlightLeft
import androidx.compose.material.icons.rounded.TurnSlightRight
import androidx.compose.material.icons.rounded.UTurnLeft
import androidx.compose.material.icons.rounded.UTurnRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.design.Figure
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.isLargeText
import cn.anitabi.navigator.ui.design.paperShadow

private val SIGN_SIZE = 56.dp
private val THEN_SIGN_SIZE = 24.dp
private const val QUIET_ALPHA = 0.72f

/**
 * Two lines hold nearly every turn at the usual text size. Large text, and a turn that names two
 * roads, take more; an instruction that is cut off is none.
 */
private const val MAX_WORD_LINES = 5

/** What comes with the turn is worth a look, but not the room of the map that is ahead. */
private const val MAX_MORE_LINES = 2
private const val NOTE_LINES = 3

/** Ink by day, so it stands out from any map; by night a pale plate would blind, so it is dark paper. */
private data class BannerColors(val plate: Color, val ink: Color, val quiet: Color)

@Composable
private fun bannerColors(): BannerColors {
    val c = LocalAppColors.current
    return if (c.isDark) {
        BannerColors(c.surfaceStrong, c.ink, c.inkMuted)
    } else {
        BannerColors(c.ink, c.onInk, c.onInk.copy(alpha = QUIET_ALPHA))
    }
}

/** The next thing to do, to be read at a glance: the sign, how far, and where to. */
@Composable
internal fun TurnBanner(banner: NavigationBanner, modifier: Modifier = Modifier) {
    val colors = bannerColors()
    Column(
        modifier
            .paperShadow(Shapes.card, 10.dp)
            .clip(Shapes.card)
            .background(colors.plate)
            .fillMaxWidth()
            .padding(horizontal = Space.l, vertical = Space.m)
            // One sentence however many pieces draw it. Only a remark is announced by itself: the
            // distance changes every second, and the voice already tells the turns.
            .clearAndSetSemantics {
                testTag = TestTags.NAVIGATION_BANNER
                contentDescription = banner.description
                if (banner.note != null || banner.sign == BannerSign.Wait) liveRegion = LiveRegionMode.Polite
            },
    ) {
        // Beside the sign large text has room for a few characters a line, so the words go on below it.
        val hasWordsBelow = isLargeText() && banner.figure != null
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(banner.sign.picture(), contentDescription = null, tint = colors.ink, modifier = Modifier.size(SIGN_SIZE))
            Spacer(Modifier.width(Space.l))
            Column(Modifier.weight(1f)) {
                BannerFigure(banner, colors)
                if (!hasWordsBelow) BannerWords(banner, colors)
            }
        }
        if (hasWordsBelow) BannerWords(banner, colors)
        banner.then?.let { turn -> ThenRow(turn, colors) }
        banner.note?.let { note ->
            Text(
                note.text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (note.isWarning) colors.ink else colors.quiet,
                // What a railway announces can be long; the card below has all of it.
                maxLines = NOTE_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = Space.s),
            )
        }
    }
}

@Composable
private fun BannerFigure(banner: NavigationBanner, colors: BannerColors) {
    val figure = banner.figure ?: return
    if (banner.sign is BannerSign.Ride) {
        // A line can be named by a number, which is no distance to be drawn large.
        Text(
            figure,
            style = MaterialTheme.typography.titleLarge,
            color = colors.ink,
            maxLines = MAX_WORD_LINES,
            overflow = TextOverflow.Ellipsis,
        )
    } else {
        Figure(figure, color = colors.ink, unitColor = colors.quiet)
    }
}

@Composable
private fun BannerWords(banner: NavigationBanner, colors: BannerColors) {
    Text(
        banner.text,
        style = MaterialTheme.typography.titleMedium,
        color = colors.ink,
        maxLines = MAX_WORD_LINES,
        overflow = TextOverflow.Ellipsis,
    )
    if (banner.more.isEmpty()) return
    Text(
        banner.more.joinToString(" · "),
        style = MaterialTheme.typography.bodyMedium,
        color = colors.quiet,
        maxLines = MAX_MORE_LINES,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ThenRow(turn: TurnKind, colors: BannerColors) {
    Row(Modifier.padding(top = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        // Under the middle of the large sign, so the two read from top to bottom.
        val side = (SIGN_SIZE - THEN_SIGN_SIZE) / 2
        Spacer(Modifier.width(side))
        Icon(turnPicture(turn), contentDescription = null, tint = colors.quiet, modifier = Modifier.size(THEN_SIGN_SIZE))
        Spacer(Modifier.width(side + Space.l))
        Text(GuidanceCopy.then(turn), style = MaterialTheme.typography.bodyMedium, color = colors.quiet)
    }
}

private fun BannerSign.picture(): ImageVector = when (this) {
    is BannerSign.Turn -> turnPicture(kind)
    BannerSign.Walk -> TransitVehicle.WALK.picture()
    BannerSign.Taxi -> TransitVehicle.TAXI.picture()
    is BannerSign.Ride -> vehicle.picture()
    BannerSign.Wait -> Icons.Rounded.Route
}

/** Only a turn that is known gets an arrow. The rest get a sign that points nowhere. */
private fun turnPicture(turn: TurnKind?): ImageVector = when (turn) {
    null -> Icons.Rounded.Signpost
    TurnKind.STRAIGHT -> Icons.Rounded.Straight
    TurnKind.SLIGHT_LEFT -> Icons.Rounded.TurnSlightLeft
    TurnKind.LEFT -> Icons.Rounded.TurnLeft
    TurnKind.SHARP_LEFT -> Icons.Rounded.TurnSharpLeft
    TurnKind.U_TURN_LEFT -> Icons.Rounded.UTurnLeft
    TurnKind.KEEP_LEFT -> Icons.Rounded.ForkLeft
    TurnKind.SLIGHT_RIGHT -> Icons.Rounded.TurnSlightRight
    TurnKind.RIGHT -> Icons.Rounded.TurnRight
    TurnKind.SHARP_RIGHT -> Icons.Rounded.TurnSharpRight
    TurnKind.U_TURN_RIGHT -> Icons.Rounded.UTurnRight
    TurnKind.KEEP_RIGHT -> Icons.Rounded.ForkRight
    TurnKind.MERGE -> Icons.Rounded.Merge
    // Which exit to take is in the words.
    TurnKind.ROUNDABOUT -> Icons.Rounded.TripOrigin
    TurnKind.FERRY -> Icons.Rounded.DirectionsBoat
    TurnKind.ARRIVE -> Icons.Rounded.Flag
}
