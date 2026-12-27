package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.data.local.PilgrimageCacheDao
import cn.anitabi.navigator.data.local.PilgrimageCacheEntity
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.anitabi.AnitabiApi
import cn.anitabi.navigator.data.network.anitabi.AnitabiPointDto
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
     * Places are added and taken away, so a copy is used for a day, and one that lacks some of them
     * not even for that long. After that it only stands in when the service does not answer, or not
     * before the user would rather see the old one. One without places never does: the work may have
     * got some since. The partial answer [shown] for this work may be newer than the one that
     * could be kept on disk.
     */
    suspend fun load(subjectId: Long, shown: PilgrimageData? = null): PilgrimageData {
        val copy = keptCopy(subjectId)
        if (copy != null && isUpToDate(copy)) return copy.data
        val older = shown?.takeIf {
            it.anime.subjectId == subjectId && PilgrimageWarning.PARTIAL_DATA in it.warnings && it.points.isNotEmpty()
        } ?: copy?.data?.takeIf { it.points.isNotEmpty() }
            ?: return request(subjectId, older = null).also { keep(subjectId, it) }
        return newer(subjectId, older)?.also { keep(subjectId, it) } ?: older
    }

    private fun isUpToDate(copy: KeptCopy): Boolean =
        PilgrimageWarning.PARTIAL_DATA !in copy.data.warnings && now() - copy.keptAtMillis in 0 until COPY_LIFE_MILLIS

    private suspend fun newer(subjectId: Long, older: PilgrimageData): PilgrimageData? = try {
        withTimeoutOrNull(PATIENCE_MILLIS) { request(subjectId, older) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (noPlaces: ApiException.NotFound) {
        // The service did answer: what the copy shows is no longer there.
        throw noPlaces
    } catch (_: Exception) {
        null
    }

    private suspend fun request(subjectId: Long, older: PilgrimageData?): PilgrimageData = coroutineScope {
        val lite = async { api.getLite(subjectId) }
        val rows = async { listedPlaces(subjectId) }
        pilgrimageDataFrom(lite.await(), rows.await(), older)
    }

    /** A known work without a list has an empty one. Whether that can be true shows in the number it announces. */
    private suspend fun listedPlaces(subjectId: Long): List<AnitabiPointDto> = try {
        api.getPointDetails(subjectId)
    } catch (_: ApiException.NotFound) {
        emptyList()
    }

    /**
     * A copy that cannot be read, as after a change of its form, counts as none. So does an empty one
     * of an answer whose places could not be shown, which earlier versions kept.
     */
    private suspend fun keptCopy(subjectId: Long): KeptCopy? = try {
        cacheDao.get(subjectId)?.let {
            KeptCopy(json.decodeFromString(PilgrimageData.serializer(), it.payloadJson), it.updatedAtEpochMillis)
        }?.takeUnless { it.data.points.isEmpty() && it.data.warnings.isNotEmpty() }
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
