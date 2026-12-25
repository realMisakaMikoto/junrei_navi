package cn.anitabi.navigator.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import cn.anitabi.navigator.ui.discovery.PanelDetent

/**
 * How far the user has opened the card of the trip with [planId], by the [cardMoment] they did it
 * in. It stays so when the phone is turned.
 */
@Composable
internal fun rememberCardDetents(planId: String): SnapshotStateMap<String, PanelDetent> =
    rememberSaveable(planId, saver = cardDetentsSaver(planId)) { mutableStateMapOf() }

/**
 * What the choice of the user is good for. The height they gave the card on the way is not meant for
 * the news after it, nor one from a whole window for a part of the screen that [isLow]. A trip that is
 * about to start lies as it will on the way, so that the card does not jump.
 */
internal fun cardMoment(kind: NavigationKind, isInHand: Boolean, isLow: Boolean): String = "${kind.key} $isInHand $isLow"

/** Saves the choices together with their trip and brings them back for that trip alone. */
internal fun cardDetentsSaver(planId: String): Saver<SnapshotStateMap<String, PanelDetent>, Any> = listSaver(
    save = { detents -> listOf(planId) + detents.flatMap { (moment, detent) -> listOf(moment, detent.name) } },
    restore = { saved ->
        val detents = saved.drop(1).chunked(2) { (moment, detent) -> moment to PanelDetent.valueOf(detent) }
        if (saved.first() == planId) mutableStateMapOf(*detents.toTypedArray()) else null
    },
)
