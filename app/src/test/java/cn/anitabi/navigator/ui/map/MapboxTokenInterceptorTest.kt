package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.security.ApiKey
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class MapboxTokenInterceptorTest {
    private var token: ApiKey? = null
    private val sent = mutableListOf<String>()
    private val client = OkHttpClient.Builder().addInterceptor(MapboxTokenInterceptor { token }).addInterceptor(
        Interceptor { chain ->
            sent += chain.request().url.toString()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(ByteArray(0).toResponseBody()).build()
        },
    ).build()

    private fun ask(url: String): Response = client.newCall(Request.Builder().url(url).build()).execute().also(Response::close)

    @Test
    fun `Mapbox is not asked without a token and the answer is an empty one`() {
        assertEquals(204, ask("$TILE?no-token").code)
        assertEquals(204, ask(TILE).code)
        token = ApiKey("pk.test")
        assertEquals("a style from before the token", 204, ask("$TILE?no-token").code)
        assertEquals(emptyList<String>(), sent)
    }

    @Test
    fun `the token joins the request on its way out and the map never sees it`() {
        token = ApiKey("pk.test")
        val answer = ask(TILE)
        assertEquals(200, answer.code)
        assertEquals(TILE, answer.request.url.toString())
        token = ApiKey("pk.other")
        ask(TILE)
        assertEquals(listOf("$TILE?access_token=pk.test", "$TILE?access_token=pk.other"), sent)
    }

    @Test
    fun `nobody but Mapbox gets the token, and never unencrypted`() {
        token = ApiKey("pk.test")
        val others = listOf(
            "https://example.org/picture.png", "https://api.mapbox.com.example.org/a", "http://api.mapbox.com/a",
        )
        others.forEach { assertEquals(200, ask(it).code) }
        assertEquals(others, sent)
    }

    private companion object {
        const val TILE = "https://api.mapbox.com/v4/a/1/2/3.vector.pbf"
    }
}
