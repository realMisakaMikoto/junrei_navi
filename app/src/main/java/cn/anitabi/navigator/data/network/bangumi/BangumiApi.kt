package cn.anitabi.navigator.data.network.bangumi

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class BangumiApi(
    private val httpClient: ApiHttpClient,
    private val json: Json = ApiHttpClient.defaultJson,
    private val baseUrl: String = BASE_URL,
) {
    suspend fun searchAnime(keyword: String, limit: Int = 20): List<Anime> {
        require(keyword.isNotBlank()) { "Search keyword cannot be blank" }
        require(limit in 1..50) { "Search limit must be between 1 and 50" }

        val payload = BangumiSearchRequest(
            keyword = keyword.trim(),
            filter = BangumiSearchFilter(type = listOf(ANIME_SUBJECT_TYPE)),
        )
        val request = Request.Builder()
            .url("$baseUrl/v0/search/subjects?limit=$limit&offset=0")
            .post(
                json.encodeToString(BangumiSearchRequest.serializer(), payload)
                    .toRequestBody(JSON_MEDIA_TYPE),
            )
            .build()

        return httpClient.execute(request, BangumiSearchResponse.serializer()).data.map { it.toAnime() }
    }

    /** One entry's media type and names; null when Bangumi shows no public page for it. */
    suspend fun subject(id: Long): BangumiSubjectInfoDto? =
        getOrNull("/v0/subjects/$id", BangumiSubjectInfoDto.serializer())?.takeIf { it.id == id }

    /** The entries [id] is linked to, each with its relation; null when it has no public page. */
    suspend fun relatedSubjects(id: Long): List<BangumiRelatedSubjectDto>? =
        getOrNull("/v0/subjects/$id/subjects", ListSerializer(BangumiRelatedSubjectDto.serializer()))
            ?.filter { it.id > 0 && it.type in SUBJECT_TYPES }
            ?.take(MAX_RELATED_SUBJECTS)

    private suspend fun <T> getOrNull(path: String, deserializer: DeserializationStrategy<T>): T? = try {
        httpClient.execute(Request.Builder().url("$baseUrl$path").build(), deserializer)
    } catch (_: ApiException.NotFound) {
        null
    }

    companion object {
        private const val BASE_URL = "https://api.bgm.tv"
        private const val ANIME_SUBJECT_TYPE = 2

        /** Books, anime, music, games and live action; Bangumi has no type 5. */
        private val SUBJECT_TYPES = setOf(1, 2, 3, 4, 6)

        /** The longest list seen holds about 260 entries; more than this is not worth reading. */
        private const val MAX_RELATED_SUBJECTS = 500
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

@Serializable
data class BangumiSearchRequest(
    val keyword: String,
    val sort: String = "match",
    val filter: BangumiSearchFilter,
)

@Serializable
data class BangumiSearchFilter(val type: List<Int>)

@Serializable
data class BangumiSearchResponse(
    val total: Int = 0,
    val data: List<BangumiSubjectDto> = emptyList(),
)

@Serializable
data class BangumiSubjectDto(
    val id: Long,
    val name: String,
    @SerialName("name_cn") val nameCn: String = "",
    val images: BangumiImagesDto? = null,
) {
    fun toAnime(): Anime = Anime(
        subjectId = id,
        name = name,
        nameCn = nameCn.takeIf(String::isNotBlank),
        imageUrl = images?.common ?: images?.medium ?: images?.grid,
    )
}

@Serializable
data class BangumiSubjectInfoDto(
    val id: Long,
    val type: Int,
    val name: String = "",
    @SerialName("name_cn") val nameCn: String = "",
)

@Serializable
data class BangumiRelatedSubjectDto(
    val id: Long = 0,
    val type: Int = 0,
    val name: String = "",
    @SerialName("name_cn") val nameCn: String = "",
    /** How this entry relates to the one asked about, in Chinese, as in "续集". */
    val relation: String = "",
)

@Serializable
data class BangumiImagesDto(
    val large: String? = null,
    val common: String? = null,
    val medium: String? = null,
    val small: String? = null,
    val grid: String? = null,
)
