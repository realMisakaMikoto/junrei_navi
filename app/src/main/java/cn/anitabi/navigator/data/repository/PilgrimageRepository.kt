package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.data.local.PilgrimageCacheDao
import cn.anitabi.navigator.data.local.PilgrimageCacheEntity
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.anitabi.AnitabiApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

/** The places of one work that the index does not list, which only the search over Bangumi finds. */
class PilgrimageRepository(
    private val api: AnitabiApi,
    private val cacheDao: PilgrimageCacheDao,
    private val json: Json,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /**
     * Places are added and taken away, so a copy is used for a day. After that it only stands in
     * when the service does not answer, or not before the user would rather see the old one.
     */
    suspend fun load(subjectId: Long): PilgrimageData {
        val copy = keptCopy(subjectId) ?: return request(subjectId).also { keep(subjectId, it) }
        if (now() - copy.keptAtMillis in 0 until COPY_LIFE_MILLIS) return copy.data
        return newer(subjectId)?.also { keep(subjectId, it) } ?: copy.data
    }

    private suspend fun newer(subjectId: Long): PilgrimageData? = try {
        withTimeoutOrNull(PATIENCE_MILLIS) { request(subjectId) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (noPlaces: ApiException.NotFound) {
        // The service did answer: what the copy shows is no longer there.
        throw noPlaces
    } catch (_: Exception) {
        null
    }

    private suspend fun request(subjectId: Long): PilgrimageData = coroutineScope {
        val lite = async { api.getLite(subjectId) }
        val details = async { api.getPointDetails(subjectId) }
        assemblePilgrimageData(lite.await(), details.await())
    }

    /** A copy that cannot be read, as after a change of its form, counts as none. */
    private suspend fun keptCopy(subjectId: Long): KeptCopy? = try {
        cacheDao.get(subjectId)?.let {
            KeptCopy(json.decodeFromString(PilgrimageData.serializer(), it.payloadJson), it.updatedAtEpochMillis)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun keep(subjectId: Long, data: PilgrimageData) {
        try {
            cacheDao.upsert(PilgrimageCacheEntity(subjectId, json.encodeToString(PilgrimageData.serializer(), data), now()))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Without room for a copy the places are still there to show, and are asked for again next time.
        }
    }

    private class KeptCopy(answer: PilgrimageData, val keptAtMillis: Long) {
        // Earlier versions kept an answer as it came.
        val data: PilgrimageData = answer.withEachPlaceOnce()
    }

    private companion object {
        const val COPY_LIFE_MILLIS = 24L * 60 * 60 * 1_000
        const val PATIENCE_MILLIS = 5_000L
    }
}
