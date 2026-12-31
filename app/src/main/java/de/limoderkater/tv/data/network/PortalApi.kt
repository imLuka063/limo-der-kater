package de.limoderkater.tv.data.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.HeaderMap
import retrofit2.http.QueryMap
import retrofit2.http.Streaming
import retrofit2.http.Url

/**
 * Gemeinsame HTTP-Schnittstelle für Xtream, Stalker, Playlists und GitHub.
 * Große Antworten kommen als Datenstrom, damit 20.000 Einträge nie komplett im Speicher liegen.
 */
interface PortalApi {
    @GET
    suspend fun json(
        @Url url: String,
        @QueryMap query: Map<String, String> = emptyMap(),
        @HeaderMap headers: Map<String, String> = emptyMap(),
    ): JsonElement

    @Streaming
    @GET
    suspend fun stream(
        @Url url: String,
        @QueryMap query: Map<String, String> = emptyMap(),
        @HeaderMap headers: Map<String, String> = emptyMap(),
    ): Response<ResponseBody>

    @GET
    suspend fun latestRelease(@Url url: String): GithubRelease
}

@Serializable
data class GithubRelease(
    @SerialName("tag_name") val tag: String,
    val name: String? = null,
    val body: String? = null,
    val assets: List<GithubAsset> = emptyList(),
)

@Serializable
data class GithubAsset(
    val name: String,
    val size: Long = 0,
    @SerialName("browser_download_url") val url: String,
)
