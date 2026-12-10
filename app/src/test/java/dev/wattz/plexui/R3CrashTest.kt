package dev.wattz.plexui

import dev.wattz.plexui.data.crash.CrashAppInfo
import dev.wattz.plexui.data.crash.CrashJson
import dev.wattz.plexui.data.crash.CrashReport
import dev.wattz.plexui.data.crash.CrashStore
import dev.wattz.plexui.data.crash.CrashUploadOutcome
import dev.wattz.plexui.data.crash.MAX_STACK_CHARS
import dev.wattz.plexui.data.crash.buildCrashReport
import dev.wattz.plexui.data.crash.crashUploadOutcome
import dev.wattz.plexui.data.crash.scrubSecrets
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class R3CrashTest {
    @get:Rule val tmp = TemporaryFolder()

    private val info = CrashAppInfo("1.0.15", 16, "Google", "Chromecast HD", 31)
    private val atMs = 1_796_731_140_000L // 2026-12-08T11:59:00Z

    private fun report(error: Throwable = IllegalStateException("boom"), screen: String? = "home", fatal: Boolean = true) =
        buildCrashReport(info, "main", error, atMs, screen, fatal)

    @Test
    fun `report carries the fields the relay expects`() {
        val json = Json.parseToJsonElement(CrashJson.encodeToString(CrashReport.serializer(), report())).jsonObject
        assertEquals(
            setOf("appVersion", "versionCode", "device", "android", "at", "thread", "exception", "stack", "screen", "fatal"),
            json.keys,
        )
        assertEquals("2026-12-08T11:59:00Z", json["at"]!!.jsonPrimitive.content)
        val exception = json["exception"]!!.jsonObject
        assertEquals("java.lang.IllegalStateException", exception["class"]!!.jsonPrimitive.content)
        assertEquals("boom", exception["message"]!!.jsonPrimitive.content)
        assertTrue(json["stack"]!!.jsonPrimitive.content.contains("R3CrashTest"))
        assertEquals("true", json["fatal"]!!.jsonPrimitive.content)

        val noScreen = Json.parseToJsonElement(CrashJson.encodeToString(CrashReport.serializer(), report(screen = null))).jsonObject
        assertEquals(JsonNull, noScreen["screen"])
    }

    @Test
    fun `non-fatal report has the tag and fatal false`() {
        val r = buildCrashReport(info, "worker", RuntimeException("oops"), atMs, null, fatal = false, tag = "home")
        assertEquals("home: oops", r.exception.message)
        assertFalse(r.fatal)
        assertEquals("worker", r.thread)
    }

    @Test
    fun `tokens are scrubbed from message and stack`() {
        val error = IllegalStateException("GET https://plex.test/library?X-Plex-Token=secretTok123&a=1")
        error.initCause(IllegalArgumentException("bad token abcdef0123456789ABCDEF"))
        val r = report(error)
        val text = CrashJson.encodeToString(CrashReport.serializer(), r)
        assertFalse(text.contains("secretTok123"))
        assertFalse(text.contains("abcdef0123456789ABCDEF"))
        assertEquals("GET https://plex.test/library?X-Plex-Token=[redacted]&a=1", r.exception.message)

        assertEquals("url?token=[redacted]", scrubSecrets("url?token=zz9"))
        assertEquals("{\"authToken\":\"[redacted]\"}", scrubSecrets("{\"authToken\":\"q1w2e3\"}"))
        val className = "at dev.wattz.plexui.data.AuthTokenRefresher.run(A.kt:3)"
        assertEquals(className, scrubSecrets(className))
    }

    @Test
    fun `stack is capped`() {
        val deep = RuntimeException("x".repeat(50_000))
        val r = report(deep)
        assertTrue(r.stack.length <= MAX_STACK_CHARS)
        assertTrue(r.exception.message.length <= 2_000)
    }

    @Test
    fun `store keeps the newest five`() {
        val store = CrashStore(tmp.newFolder("crash"))
        repeat(8) { store.save(report(IllegalStateException("n$it"))) }
        val pending = store.pending()
        assertEquals(CrashStore.MAX_PENDING, pending.size)
        val messages = pending.map { CrashJson.decodeFromString(CrashReport.serializer(), it.readText()).exception.message }
        assertEquals(listOf("n3", "n4", "n5", "n6", "n7"), messages)
    }

    @Test
    fun `upload outcome by status`() {
        assertEquals(CrashUploadOutcome.DELETE, crashUploadOutcome(202))
        assertEquals(CrashUploadOutcome.DELETE, crashUploadOutcome(200))
        assertEquals(CrashUploadOutcome.DELETE, crashUploadOutcome(400))
        assertEquals(CrashUploadOutcome.DELETE, crashUploadOutcome(401))
        assertEquals(CrashUploadOutcome.DELETE, crashUploadOutcome(413))
        assertEquals(CrashUploadOutcome.KEEP, crashUploadOutcome(429))
        assertEquals(CrashUploadOutcome.KEEP, crashUploadOutcome(500))
        assertEquals(CrashUploadOutcome.KEEP, crashUploadOutcome(503))
        assertEquals(CrashUploadOutcome.KEEP, crashUploadOutcome(null))
    }

    @Test
    fun `upload deletes sent files and stops at the first kept one`() = runTest {
        val store = CrashStore(tmp.newFolder("crash"))
        repeat(4) { store.save(report()) }
        val answers = ArrayDeque(listOf(202, 400, 429))
        val sent = mutableListOf<String>()
        val count = store.uploadPending { body -> sent += body; answers.removeFirst() }
        assertEquals(2, count)
        assertEquals(3, sent.size) // the 429 stopped it; the fourth was not tried
        assertEquals(2, store.pending().size)

        assertEquals(0, store.uploadPending { null })
        assertEquals(2, store.pending().size)
        assertEquals(2, store.uploadPending { 202 })
        assertTrue(store.pending().isEmpty())
    }
}
