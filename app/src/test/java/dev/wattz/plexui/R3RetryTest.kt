package dev.wattz.plexui

import dev.wattz.plexui.data.DownloadItem
import dev.wattz.plexui.data.DownloadKind
import dev.wattz.plexui.data.DownloadState
import dev.wattz.plexui.data.DownloadsRepository
import dev.wattz.plexui.data.RetryOutcome
import dev.wattz.plexui.ui.downloads.DownloadOkAction
import dev.wattz.plexui.ui.downloads.RetryingStatus
import dev.wattz.plexui.ui.downloads.downloadOkAction
import dev.wattz.plexui.ui.downloads.retryToast
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.IOException

class R3RetryTest {
    private class Fake(var respond: (okhttp3.Request) -> Response) : Interceptor {
        val requests = mutableListOf<okhttp3.Request>()
        val bodies = mutableListOf<String>()
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            requests += request
            bodies += Buffer().also { request.body?.writeTo(it) }.readUtf8()
            return respond(request)
        }
    }

    private fun reply(request: okhttp3.Request, code: Int) = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("x")
        .body("{}".toResponseBody("application/json".toMediaType()))
        .build()

    private fun repository(fake: Fake) = DownloadsRepository(
        OkHttpClient.Builder().addInterceptor(fake).build(),
        "http://relay.test:8790/",
    )

    private fun item(state: DownloadState) =
        DownloadItem(id = "movie:tmdb:1", kind = DownloadKind.MOVIE, title = "A", state = state)

    @Test
    fun retryPostsTheIdWithTheTokenOnlyInTheHeader() = runTest {
        val fake = Fake { reply(it, 202) }
        assertEquals(RetryOutcome.Started, repository(fake).retry("secret-token", "movie:tmdb:414906"))
        val request = fake.requests.single()
        assertEquals("POST", request.method)
        assertEquals("http://relay.test:8790/v1/downloads/retry", request.url.toString())
        assertEquals("secret-token", request.header("X-Plex-Token"))
        assertEquals("""{"id":"movie:tmdb:414906"}""", fake.bodies.single())
        assertFalse(request.url.toString().contains("secret"))
        assertFalse(fake.bodies.single().contains("secret"))
    }

    @Test
    fun retryMapsRelayAnswers() = runTest {
        val fake = Fake { reply(it, 429) }
        val repo = repository(fake)
        assertEquals(RetryOutcome.Busy, repo.retry("t", "x"))
        for (code in listOf(400, 401, 404, 409, 500, 502, 503)) {
            fake.respond = { reply(it, code) }
            assertEquals("status $code", RetryOutcome.Failed, repo.retry("t", "x"))
        }
        fake.respond = { throw IOException("unreachable") }
        assertEquals(RetryOutcome.Failed, repo.retry("t", "x"))
    }

    @Test
    fun noRelayConfiguredFailsWithoutACall() = runTest {
        val fake = Fake { reply(it, 202) }
        val repo = DownloadsRepository(OkHttpClient.Builder().addInterceptor(fake).build(), " ")
        assertEquals(RetryOutcome.Failed, repo.retry("t", "x"))
        assertEquals(0, fake.requests.size)
    }

    @Test
    fun okOnAFailedTitleOffersTheChoice() {
        assertEquals(DownloadOkAction.Choose, downloadOkAction(item(DownloadState.FAILED), grouped = false))
        assertEquals(DownloadOkAction.Toggle, downloadOkAction(item(DownloadState.FAILED), grouped = true))
        assertEquals(DownloadOkAction.Open, downloadOkAction(item(DownloadState.DOWNLOADING), grouped = false))
        assertEquals(DownloadOkAction.Open, downloadOkAction(item(DownloadState.READY), grouped = false))
    }

    @Test
    fun toastsAndStatusInPlainWords() {
        assertEquals("Trying again. It can take a few minutes.", retryToast(RetryOutcome.Started))
        assertEquals("Already trying. Give it a few minutes.", retryToast(RetryOutcome.Busy))
        assertEquals("Could not try again right now.", retryToast(RetryOutcome.Failed))
        assertEquals("Trying again", RetryingStatus.label)
        for (outcome in RetryOutcome.entries) assertFalse(retryToast(outcome).contains('—'))
    }
}
