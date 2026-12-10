package dev.wattz.plexui

import dev.wattz.plexui.data.PlaybackQuality
import dev.wattz.plexui.data.PlexMediaDto
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.TranscodeDecisionException
import dev.wattz.plexui.data.PlexPartDto
import dev.wattz.plexui.data.PlexStreamDto
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.TimelineState
import dev.wattz.plexui.data.availableQualities
import dev.wattz.plexui.data.directPlayPart
import dev.wattz.plexui.data.directPlayUrl
import dev.wattz.plexui.data.parseMetadataContainer
import dev.wattz.plexui.data.requireTranscodeDecision
import dev.wattz.plexui.ui.player.PlaybackCleanup
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import dev.wattz.plexui.data.streamLabel
import dev.wattz.plexui.data.timelineRequest
import dev.wattz.plexui.data.transcodeUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexPlaybackTest {
    private val server = SelectedServer("server-1", "Plex Test", "https://plex.example:32400/", "fake+token &")
    private val movie = parseMetadataContainer(
        """
        {
          "MediaContainer": {"Metadata": [{
            "ratingKey": "789", "type": "movie", "title": "Test Movie",
            "Media": [{
              "container": "mkv", "videoCodec": "hevc", "audioCodec": "ac3",
              "Part": [{
                "key": "/library/parts/1/file.mkv", "container": "mkv",
                "Stream": [
                  {"id": 1, "streamType": 1, "codec": "hevc"},
                  {"id": 2, "streamType": 2, "codec": "ac3", "default": true},
                  {"id": 3, "streamType": 2, "codec": "aac", "selected": true},
                  {"id": 4, "streamType": 3, "codec": "srt", "language": "English"}
                ]
              }]
            }]
          }]}
        }
        """.trimIndent(),
    ).single()

    @Test
    fun directPlayUsesTheSelectedAudioAndVideoStreams() {
        val part = movie.media.single().parts.single()
        val checked = mutableListOf<Pair<String, Int>>()
        val selected = directPlayPart(movie) { codec, type ->
            checked += codec to type
            codec in setOf("hevc", "aac")
        }

        assertEquals(part, selected)
        assertEquals(listOf("hevc" to 1, "aac" to 2), checked)
        assertEquals(4, part.streams.size)
        assertEquals("English", part.streams.last().language)
        assertNull(directPlayPart(movie) { codec, _ -> codec != "aac" })
        assertNull(directPlayPart(movie) { codec, _ -> codec != "hevc" })
    }

    @Test
    fun directPlayRequiresACompatibleContainerPartAndBothCodecs() {
        val part = PlexPartDto(key = "/library/parts/2/file")
        val media = PlexMediaDto("mp4", "h264", "aac", listOf(part))
        fun eligible(item: PlexMetadataDto) = directPlayPart(item) { _, _ -> true }

        for (container in listOf("mp4", "mkv", "webm", "ts", "mpegts", "mov")) {
            assertEquals(part, eligible(movie.copy(media = listOf(media.copy(container = container)))))
        }
        assertNull(eligible(movie.copy(media = listOf(media.copy(container = "avi")))))
        assertNull(eligible(movie.copy(media = listOf(media.copy(audioCodec = null)))))
        assertNull(eligible(movie.copy(media = listOf(media.copy(parts = emptyList()), media))))
        assertNull(eligible(movie.copy(media = listOf(media.copy(parts = listOf(part.copy(key = "//other.test/file")))))))
        assertNull(eligible(movie.copy(media = emptyList())))
    }

    @Test
    fun directUrlKeepsThePartPathAndQueryAndEncodesTheToken() {
        val url = directPlayUrl(server, PlexPartDto(key = "/library/parts/1/A%20Film.mkv?source=original"))

        assertEquals("/library/parts/1/A%20Film.mkv", url.encodedPath)
        assertEquals("original", url.queryParameter("source"))
        assertEquals(server.accessToken, url.queryParameter("X-Plex-Token"))
        assertTrue(url.encodedQuery.orEmpty().contains("X-Plex-Token=fake%2Btoken%20%26"))
    }

    @Test
    fun transcodeUrlEncodesMetadataPathOffsetAndSession() {
        val url = transcodeUrl(server, "tv & box", "ep +5", 1_390_999, "fake/session")

        assertEquals("/video/:/transcode/universal/start.m3u8", url.encodedPath)
        val expected = mapOf(
            "path" to "/library/metadata/ep +5",
            "protocol" to "hls",
            "directPlay" to "0",
            "directStream" to "1",
            "mediaIndex" to "0",
            "partIndex" to "0",
            "offset" to "1390",
            "fastSeek" to "1",
            "hasMDE" to "1",
            "session" to "fake/session",
            "X-Plex-Session-Identifier" to "fake/session",
            "X-Plex-Client-Identifier" to "tv & box",
            "X-Plex-Product" to "Reelhouse",
            "X-Plex-Platform" to "Android",
            "X-Plex-Token" to server.accessToken,
        )
        assertEquals(expected, url.queryParameterNames.associateWith { url.queryParameter(it) })
        assertTrue(url.encodedQuery.orEmpty().contains("path=%2Flibrary%2Fmetadata%2Fep%20%2B5"))
        assertTrue(url.encodedQuery.orEmpty().contains("session=fake%2Fsession"))
        assertEquals("0", transcodeUrl(server, "tv", "789", -1_000, "fake-session").queryParameter("offset"))
    }

    @Test
    fun qualityTiersBelowTheSourceAreAvailable() {
        val (original, p1080, p720, p480) = PlaybackQuality.entries
        assertEquals(listOf(original, p1080, p720, p480), availableQualities(PlexMediaDto(videoResolution = "4k")))
        assertEquals(
            listOf(original, p720, p480),
            availableQualities(PlexMediaDto(videoResolution = "1080", width = 1920, height = 800)),
        )
        assertEquals(listOf(original, p720, p480), availableQualities(PlexMediaDto(width = 1920, height = 800)))
        assertEquals(listOf(original, p480), availableQualities(PlexMediaDto(videoResolution = "720p")))
        assertEquals(listOf(original), availableQualities(PlexMediaDto(width = 720, height = 400)))
        assertEquals(listOf(original, p1080, p720, p480), availableQualities(null))
    }

    @Test
    fun transcodeCapsMatchPlexPresetsAndDecisionsUseTheSamePlaybackParams() {
        val presets = mapOf(
            PlaybackQuality.P1080 to listOf("8000", "1920x1080", "60"),
            PlaybackQuality.P720 to listOf("4000", "1280x720", "100"),
            PlaybackQuality.P480 to listOf("1500", "720x480", "60"),
        )
        presets.forEach { (quality, preset) ->
            val start = transcodeUrl(
                server, "tv", "789", 321_500, "session", quality, burnSubtitles = true, deviceName = "Test TV",
            )
            val decision = transcodeUrl(
                server, "tv", "789", 321_500, "session", quality,
                burnSubtitles = true, decision = true, deviceName = "Test TV",
            )
            assertEquals(
                preset,
                listOf("maxVideoBitrate", "videoResolution", "videoQuality").map(start::queryParameter),
            )
            assertEquals("0", start.queryParameter("directPlay"))
            assertEquals("0", start.queryParameter("directStream"))
            assertEquals("burn", start.queryParameter("subtitles"))
            assertEquals("321", start.queryParameter("offset"))
            assertEquals("/video/:/transcode/universal/decision", decision.encodedPath)
            val playbackFields = start.queryParameterNames - "X-Plex-Token"
            assertEquals(playbackFields, decision.queryParameterNames)
            assertEquals(playbackFields.map(start::queryParameter), playbackFields.map(decision::queryParameter))
        }
    }

    @Test
    fun decisionMustApproveHlsEvenWhenDirectPlayIsRejected() {
        requireTranscodeDecision(
            """{"MediaContainer":{"directPlayDecisionCode":3000,"generalDecisionCode":1001,"transcodeDecisionCode":1001}}""",
        )
        for (body in listOf(
            """{"MediaContainer":{"generalDecisionCode":2000,"transcodeDecisionCode":1001}}""",
            """{"MediaContainer":{"generalDecisionCode":1001,"transcodeDecisionCode":3000}}""",
            """{"MediaContainer":{}}""",
            "invalid JSON",
        )) {
            assertThrows(TranscodeDecisionException::class.java) { requireTranscodeDecision(body) }
        }
    }

    @Test
    fun decisionSendsTheSameSessionInTheHeaderAndUrlAndExpiredStopSucceeds() = runTest {
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val decision = request.url.encodedPath.endsWith("/decision")
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (decision) 200 else 404).message("")
                .body("""{"MediaContainer":{"generalDecisionCode":1001}}""".toResponseBody())
                .build()
        }.build()
        val api = PlexServerApi(client, "Test TV")
        api.primeTranscode(server, "client", "789", 321_500, "session", PlaybackQuality.ORIGINAL, false)
        api.stopTranscode(server, "client", "session")
        assertEquals(listOf("decision", "stop"), requests.map { it.url.pathSegments.last() })
        assertTrue(requests.all { it.header("X-Plex-Session-Identifier") == it.url.queryParameter("session") })
        assertEquals("session", requests.first().url.queryParameter("X-Plex-Session-Identifier"))
        assertEquals("321", requests.first().url.queryParameter("offset"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun nextPlaybackWaitsForThePreviousCleanup() = runTest {
        val cleanup = PlaybackCleanup(this)
        val stop = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        cleanup.enqueue {
            events.add("stop requested")
            stop.await()
            events.add("stop finished")
        }
        launch {
            cleanup.awaitPrevious()
            events.add("next start")
        }
        runCurrent()
        assertEquals(listOf("stop requested"), events)
        stop.complete(Unit)
        runCurrent()
        assertEquals(listOf("stop requested", "stop finished", "next start"), events)
    }

    @Test
    fun streamLabelsPreferPlexTitlesAndMarkForcedSubtitles() {
        val audio = PlexStreamDto(streamType = 2, language = "English",
            displayTitle = "English (AAC)", extendedDisplayTitle = "English (AAC 5.1)")
        assertEquals("English (AAC 5.1)", audio.streamLabel())
        assertEquals("English EAC3 5.1 + Atmos",
            audio.copy(extendedDisplayTitle = " (English EAC3 5.1 + Atmos) ").streamLabel())
        assertEquals("English (AAC)", audio.copy(extendedDisplayTitle = "( )").streamLabel())
        assertEquals("English (AAC)", audio.copy(extendedDisplayTitle = " ").streamLabel())
        assertEquals("English", audio.copy(extendedDisplayTitle = null, displayTitle = null).streamLabel())

        val forced = PlexStreamDto(streamType = 3, displayTitle = "English (SRT)", forced = true)
        assertEquals("English (SRT) (Forced)", forced.streamLabel())
        assertEquals("English (Forced)", forced.copy(extendedDisplayTitle = "English (Forced)").streamLabel())
        assertEquals("Subtitle track", PlexStreamDto(streamType = 3).streamLabel())
    }

    @Test
    fun timelineUsesMillisecondsWithPlexHeaders() {
        for (state in TimelineState.entries) {
            val request = timelineRequest(server, "tv", "Test TV", "fake-session", "ep +5", state, 1_390_999, 2_520_000)

            assertEquals("GET", request.method)
            assertEquals("/:/timeline", request.url.encodedPath)
            assertEquals(
                mapOf(
                    "ratingKey" to "ep +5",
                    "key" to "/library/metadata/ep +5",
                    "state" to state.name.lowercase(),
                    "time" to "1390999",
                    "duration" to "2520000",
                ),
                request.url.queryParameterNames.associateWith { request.url.queryParameter(it) },
            )
            assertEquals("tv", request.header("X-Plex-Client-Identifier"))
            assertEquals("Test TV", request.header("X-Plex-Device-Name"))
            assertEquals("Reelhouse", request.header("X-Plex-Product"))
            assertEquals("Android", request.header("X-Plex-Platform"))
            assertEquals("fake-session", request.header("X-Plex-Session-Identifier"))
            assertEquals(server.accessToken, request.header("X-Plex-Token"))
            assertFalse("X-Plex-Token" in request.url.queryParameterNames)
        }
    }
}
