package cn.anitabi.navigator.data.repository

import java.io.IOException

/** Keeps the draft in memory; [failWrites] stands for a phone whose storage is full. */
internal class MemoryDraftStorage : PlannerDraftStorage {
    var failWrites = false
    private var kept: PlannerDraftEnvelope? = null

    override suspend fun read(): PlannerDraftRead =
        kept?.let { PlannerDraftRead.Loaded(it) } ?: PlannerDraftRead.Unavailable(PlannerDraftProblem.MISSING)

    override suspend fun write(envelope: PlannerDraftEnvelope) {
        if (failWrites) throw IOException("Synthetic full storage")
        kept = envelope
    }
}
