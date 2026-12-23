package cn.anitabi.navigator.data.repository

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred

/** Keeps the draft in memory; [failWrites] stands for a phone whose storage is full, [gate] for a slow one. */
internal class MemoryDraftStorage : PlannerDraftStorage {
    var failWrites = false
    var gate: CompletableDeferred<Unit>? = null
    private var kept: PlannerDraftEnvelope? = null

    override suspend fun read(): PlannerDraftRead =
        kept?.let { PlannerDraftRead.Loaded(it) } ?: PlannerDraftRead.Unavailable(PlannerDraftProblem.MISSING)

    override suspend fun write(envelope: PlannerDraftEnvelope) {
        gate?.await()
        if (failWrites) throw IOException("Synthetic full storage")
        kept = envelope
    }
}
