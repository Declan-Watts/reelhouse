package dev.wattz.plexui

import dev.wattz.plexui.data.DownloadItem
import dev.wattz.plexui.data.DownloadKind
import dev.wattz.plexui.data.DownloadState
import dev.wattz.plexui.data.DownloadsRepository
import dev.wattz.plexui.data.RetryOutcome
import dev.wattz.plexui.data.RetryResult
import dev.wattz.plexui.ui.downloads.DownloadOkAction
import dev.wattz.plexui.ui.downloads.downloadOkAction
import dev.wattz.plexui.ui.downloads.failedItems
import dev.wattz.plexui.ui.downloads.retryToast
import dev.wattz.plexui.ui.downloads.tryAgainAllLabel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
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

class R4ShowTest {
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

    private fun reply(request: okhttp3.Request, code: Int, body: String = "{}") = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("x")
        .body(body.toResponseBody("application/json".toMediaType()))
        .build()

    private fun repository(fake: Fake) = DownloadsRepository(
        OkHttpClient.Builder().addInterceptor(fake).build(),
        "http://relay.test:8790/",
    )

    private fun item(id: String, state: DownloadState, kind: DownloadKind = DownloadKind.EPISODE) =
        DownloadItem(id = id, kind = kind, title = "Andor", state = state)

    @Test
    fun retryAllPostsEveryIdInOneCallAndReadsTheCount() = runTest {
        val fake = Fake { reply(it, 202, """{"ok":true,"count":12}""") }
        val result = repository(fake).retryAll("secret-token", listOf("episode:tvdb:1:1:1", "episode:tvdb:1:1:2"))
        assertEquals(RetryResult(RetryOutcome.Started, 12), result)
        val request = fake.requests.single()
        assertEquals("POST", request.method)
        assertEquals("http://relay.test:8790/v1/downloads/retry", request.url.toString())
        assertEquals("secret-token", request.header("X-Plex-Token"))
        assertEquals("""{"ids":["episode:tvdb:1:1:1","episode:tvdb:1:1:2"]}""", fake.bodies.single())
        assertFalse(request.url.toString().contains("secret"))
        assertFalse(fake.bodies.single().contains("secret"))
    }

    @Test
    fun retryAllMapsAnswersAndCapsTheIds() = runTest {
        val fake = Fake { reply(it, 429) }
        val repo = repository(fake)
        assertEquals(RetryResult(RetryOutcome.Busy), repo.retryAll("t", listOf("a")))
        fake.respond = { reply(it, 409) }
        assertEquals(RetryResult(RetryOutcome.Failed), repo.retryAll("t", listOf("a")))
        fake.respond = { reply(it, 202, "not json") }
        assertEquals(RetryResult(RetryOutcome.Started), repo.retryAll("t", listOf("a")))
        fake.respond = { throw IOException("unreachable") }
        assertEquals(RetryResult(RetryOutcome.Failed), repo.retryAll("t", listOf("a")))

        fake.respond = { reply(it, 202) }
        repo.retryAll("t", (1..150).map { "id$it" })
        assertEquals(100, Json.parseToJsonElement(fake.bodies.last()).jsonObject.getValue("ids").jsonArray.size)
    }

    @Test
    fun aGroupWithAFailedItemOffersTheChoice() {
        val lead = item("a", DownloadState.FAILED)
        assertEquals(DownloadOkAction.ChooseGroup, downloadOkAction(lead, grouped = true, failedInGroup = 3))
        assertEquals(DownloadOkAction.Toggle, downloadOkAction(item("b", DownloadState.DOWNLOADING), grouped = true))
        assertEquals(DownloadOkAction.Choose, downloadOkAction(lead, grouped = false))
        assertEquals(DownloadOkAction.Open, downloadOkAction(item("c", DownloadState.READY), grouped = false))
        val group = listOf(item("a", DownloadState.FAILED), item("b", DownloadState.DOWNLOADING), item("c", DownloadState.FAILED))
        assertEquals(listOf("a", "c"), failedItems(group).map { it.id })
    }

    @Test
    fun labelsAndToastsInPlainWords() {
        val two = listOf(item("a", DownloadState.FAILED), item("b", DownloadState.FAILED))
        assertEquals("Try again (2 episodes)", tryAgainAllLabel(two))
        assertEquals("Try again (1 season)", tryAgainAllLabel(listOf(item("a", DownloadState.FAILED, DownloadKind.SEASON))))
        assertEquals(
            "Try again (2 downloads)",
            tryAgainAllLabel(listOf(item("a", DownloadState.FAILED, DownloadKind.SEASON), item("b", DownloadState.FAILED))),
        )
        assertEquals("Trying 12 again. It can take a few minutes.", retryToast(RetryOutcome.Started, 12))
        assertEquals("Trying again. It can take a few minutes.", retryToast(RetryOutcome.Started, 1))
        assertEquals("Trying again. It can take a few minutes.", retryToast(RetryOutcome.Started))
        assertEquals("Already trying. Give it a few minutes.", retryToast(RetryOutcome.Busy, 12))
        assertFalse(tryAgainAllLabel(two).contains('—'))
    }
}
