package cn.anitabi.navigator.data.discovery

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.ui.copy.CommonCopy
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

internal const val DISCOVERY_IMAGE_METADATA_VERSION = AnitabiImageReference.RULE_VERSION

/** [center] is the middle of the map that Anitabi opens for the work, mostly in the [city] it is filed under. */
@Serializable
data class DiscoverySubject(
    val anime: Anime,
    val city: String? = null,
    val color: String? = null,
    val pointIds: List<String> = emptyList(),
    val englishName: String? = null,
    val center: GeoPoint? = null,
) {
    val id: Long get() = anime.subjectId
    val name: String get() = anime.nameCn ?: anime.name
}

@Serializable
data class DiscoveryPoint(
    val subjectId: Long,
    val rawId: String,
    val coordinate: GeoPoint,
    val priority: Int = 999,
    val name: String? = null,
    val nameCn: String? = null,
    val imageUrl: String? = null,
    val episode: String? = null,
    val timecodeSeconds: Double? = null,
    val groupId: String? = null,
    val groupName: String? = null,
    val description: String? = null,
    val source: String? = null,
    val sourceUrl: String? = null,
    val detailsVersion: String? = null,
    val imageMetadataVersion: Int = 0,
) {
    val id: String get() = "$subjectId::$rawId"
    val loadedName: String? get() = nameCn ?: name
    val displayName: String get() = loadedName ?: if (detailsLoaded) CommonCopy.NAMELESS_PLACE else CommonCopy.NAME_NOT_LOADED
    val detailsLoaded: Boolean get() = detailsVersion != null

    fun toPilgrimagePoint(): PilgrimagePoint = PilgrimagePoint(
        id = id,
        name = displayName,
        coordinate = coordinate,
        imageUrl = imageUrl,
        origin = source,
        originUrl = sourceUrl,
    )
}

@Serializable
data class DiscoverySnapshot(
    val version: String,
    val modified: Long,
    val pageSize: Int,
    val subjects: List<DiscoverySubject>,
    val points: List<DiscoveryPoint>,
    val loadedPages: Set<Int> = emptySet(),
    val currentSubjectIds: Set<Long> = emptySet(),
    val checkedAtMillis: Long = 0,
    val endVersionVerified: Boolean = false,
) {
    val pageCount: Int get() = (subjects.size + pageSize - 1) / pageSize
    val detailsLoaded: Boolean get() = points.any(DiscoveryPoint::detailsLoaded)
    val detailsComplete: Boolean get() = points.all(DiscoveryPoint::detailsLoaded)

    /**
     * Whether every place has the details of this version. Worked out once, where the snapshot is made
     * in the background: the home card asks on the main thread at every position and every touch of
     * the map, and there are some fifty thousand places.
     */
    @Transient
    val detailsCurrent: Boolean = endVersionVerified &&
        loadedPages.size == pageCount &&
        points.all { it.detailsVersion == version }

    /** API coverage is useful for retry decisions, but does not verify a static generation. */
    fun needsSubjectDetails(subjectId: Long): Boolean = points.any {
        it.subjectId == subjectId &&
            (it.detailsVersion != version && it.detailsVersion != "api:$version" ||
                it.imageMetadataVersion < DISCOVERY_IMAGE_METADATA_VERSION)
    }

    internal fun reconcileCompletion(): DiscoverySnapshot {
        val byId = points.associateBy { it.id }
        val verifiedSubjects = subjects.filter { subject ->
            subject.pointIds.all { byId[it]?.detailsVersion == version }
        }.mapTo(hashSetOf()) { it.id }
        val completeSubjects = subjects.filter { subject ->
            subject.pointIds.all {
                val point = byId[it]
                point != null && (point.detailsVersion == version || point.detailsVersion == "api:$version")
            }
        }.mapTo(hashSetOf()) { it.id }
        val validPages = loadedPages.filterTo(linkedSetOf()) { page ->
            page in 0 until pageCount && subjects.drop(page * pageSize).take(pageSize).all { it.id in verifiedSubjects }
        }
        return copy(
            loadedPages = validPages,
            currentSubjectIds = completeSubjects,
            endVersionVerified = endVersionVerified && validPages.size == pageCount,
        )
    }
}

enum class DiscoveryError {
    /** No answer at all. */
    NETWORK,

    /** The other side answered, but with an error: the network is there. */
    SERVICE,
    INVALID_DATA,
    CACHE,
    VERSION_CHANGED,
}

data class DiscoveryState(
    val snapshot: DiscoverySnapshot? = null,
    val initialized: Boolean = false,
    val refreshing: Boolean = false,
    val paused: Boolean = false,
    val error: DiscoveryError? = null,
    val loadingSubjectIds: Set<Long> = emptySet(),
) {
    val indexAvailable: Boolean get() = snapshot != null
    val detailsComplete: Boolean get() = snapshot?.detailsComplete == true
    val detailsCurrent: Boolean get() = snapshot?.detailsCurrent == true
}

internal data class DiscoveryPointDetail(
    val rawId: String,
    val name: String? = null,
    val nameCn: String? = null,
    val imageUrl: String? = null,
    val episode: String? = null,
    val timecodeSeconds: Double? = null,
    val groupId: String? = null,
    val groupName: String? = null,
    val description: String? = null,
    val source: String? = null,
    val sourceUrl: String? = null,
    val isFolder: Boolean = false,
    val imageMetadataVersion: Int = DISCOVERY_IMAGE_METADATA_VERSION,
)

internal data class DiscoverySubjectDetails(
    val subjectId: Long,
    val points: List<DiscoveryPointDetail>,
    val fromStaticPage: Boolean = false,
)
