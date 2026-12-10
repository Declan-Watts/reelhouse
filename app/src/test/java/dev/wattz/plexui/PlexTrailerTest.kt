package dev.wattz.plexui

import dev.wattz.plexui.data.PlexDiscoverApi
import dev.wattz.plexui.data.TrailerFormat
import dev.wattz.plexui.data.TrailerTarget
import dev.wattz.plexui.data.parseMetadataContainer
import dev.wattz.plexui.data.selectTrailerPart
import dev.wattz.plexui.data.toMediaItem
import dev.wattz.plexui.data.trailerTarget
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PlexTrailerTest {
    private val featurette = """
        {"type":"clip","subtype":"featurette","Media":[
          {"protocol":"hls","videoCodec":"h264","audioCodec":"aac","Part":[{"key":"/featurette/hls.m3u8"}]}
        ]}
    """.trimIndent()
    private val hevcAndMp4 = """
        {"type":"clip","subtype":"trailer","Media":[
          {"protocol":"hls","videoCodec":"hevc","audioCodec":"aac","Part":[{"key":"/hevc/hls.m3u8"}]},
          {"protocol":"mp4","container":"mp4","Part":[
            {"key":"//external.invalid/trailer.mp4"},
            {"key":"/trailer/parts/mp4-2500","Stream":[{"id":"opaque-stream-id"}]}
          ]}
        ]}
    """.trimIndent()
    private val avc = """
        {"type":"clip","subtype":"trailer","Media":[
          {"protocol":"hls","videoCodec":"h264","audioCodec":"aac","Part":[
            {"key":"/avc/hls-2600.m3u8","id":"opaque-part-id"},{"key":"/avc/hls.m3u8?version=1"}
          ]}
        ]}
    """.trimIndent()

    private fun extras(vararg clips: String): String =
        """{"MediaContainer":{"Metadata":[${clips.joinToString(",")}]}}"""

    @Test
    fun hlsPrefersAvcAacAndTheMasterPlaylist() {
        assertEquals("/avc/hls.m3u8?version=1", selectTrailerPart(extras(featurette, hevcAndMp4, avc), TrailerFormat.HLS))
        assertEquals("/hevc/hls.m3u8", selectTrailerPart(extras(featurette, hevcAndMp4), TrailerFormat.HLS))
        assertNull(selectTrailerPart(extras(featurette), TrailerFormat.HLS))
    }

    @Test
    fun mp4UsesTheFirstSafeTrailerPartAndExcludesOtherExtras() {
        assertEquals("/trailer/parts/mp4-2500", selectTrailerPart(extras(featurette, hevcAndMp4, avc), TrailerFormat.MP4))
        assertNull(selectTrailerPart(extras(avc), TrailerFormat.MP4))
    }

    @Test
    fun episodesAndSeasonsResolveTheShowOnly() {
        val items = parseMetadataContainer(
            """
            {"MediaContainer":{"Metadata":[
              {"type":"episode","ratingKey":"3","guid":"plex://episode/episode-id",
               "grandparentGuid":"plex://show/show-id","grandparentRatingKey":"1"},
              {"type":"season","ratingKey":"2","guid":"plex://season/season-id",
               "parentGuid":"plex://show/show-id","parentRatingKey":"1"},
              {"type":"episode","ratingKey":"4","guid":"plex://episode/episode-id","grandparentRatingKey":"1"}
            ]}}
            """.trimIndent(),
        ).map { it.toMediaItem().trailerTarget() }

        assertEquals(
            listOf(TrailerTarget("show-id", "1"), TrailerTarget("show-id", "1"), TrailerTarget(null, "1")),
            items,
        )
    }

    @Test
    fun trailerLookupAuthenticatesWithTokenAndSendsNoTailnetOrigin() = runTest {
        var captured: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                captured = chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(extras(avc).toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val api = PlexDiscoverApi(httpClient = client, deviceName = "Test TV")

        val clip = api.fetchTrailer(
            id = "5eb8f22237ccbe0041723253",
            accountToken = "test-account-token",
            clientId = "test-client",
            format = TrailerFormat.HLS,
        )

        assertNotNull(clip)
        assertEquals("https://discover.provider.plex.tv/avc/hls.m3u8?version=1", clip?.url.toString())
        assertEquals("test-account-token", captured?.header("X-Plex-Token"))
        assertNull(captured?.header("Origin"))
    }
}
