package cn.anitabi.navigator.ui.trips

import cn.anitabi.navigator.SyntheticDiscoveryFixture
import cn.anitabi.navigator.TEST_REGION_DATA_VERSION
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.local.TourPlanDao
import cn.anitabi.navigator.data.local.TourPlanEntity
import cn.anitabi.navigator.data.repository.TourRepository
import kotlinx.serialization.json.Json

/** A walk past all synthetic places, the last one first. */
internal fun syntheticTrip(id: String): TourPlan {
    val snapshot = SyntheticDiscoveryFixture.snapshot()
    val points = snapshot.points.map { it.toPilgrimagePoint() }
    return TourPlan(
        id = id, anime = snapshot.subjects.single().anime,
        selectedPoints = points, orderedPoints = points.reversed(), legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.SHORTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0, attribution = emptyList(), initialStart = points.first().coordinate,
        regionDataVersion = TEST_REGION_DATA_VERSION,
    )
}

internal fun memoryTourRepository(dao: MemoryTourDao = MemoryTourDao()) = TourRepository(
    dao = dao, json = Json, classifyTerritory = { TerritoryRegion.OTHER },
    regionDataVersion = { TEST_REGION_DATA_VERSION },
)

internal class MemoryTourDao : TourPlanDao {
    private val entities = linkedMapOf<String, TourPlanEntity>()
    var failReads = false
    override suspend fun get(id: String): TourPlanEntity? {
        check(!failReads) { "Synthetic read failure" }
        return entities[id]
    }
    override suspend fun getMostRecent() = entities.values.lastOrNull()
    override suspend fun getIdsMostRecentFirst() = entities.keys.toList().asReversed()
    override suspend fun upsert(entity: TourPlanEntity) { entities[entity.id] = entity }
    override suspend fun delete(id: String) { entities.remove(id) }
    override suspend fun finishLegacyMigration(id: String, storedTourJson: String, updatedAtEpochMillis: Long) = Unit
    override suspend fun recordMigrationError(id: String, message: String) = Unit
    override suspend fun getMostRecentMigrationError(): String? = null
}
