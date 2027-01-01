package com.nedrichards.brooklet.network

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CoroutineStart
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import com.nedrichards.brooklet.model.MinifluxEntryQuery
import com.nedrichards.brooklet.model.MinifluxEntryStatus

class MinifluxClientTest {
    private lateinit var server: MockWebServer
    @Before fun start() { server = MockWebServer(); server.start() }
    @After fun stop() { server.shutdown() }

    @Test fun `validation authenticates and accepts 2_3_2`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"id":1,"username":"ned"}""").setHeader("Content-Type", "application/json"))
        server.enqueue(MockResponse().setBody("""{"version":"2.3.2"}""").setHeader("Content-Type", "application/json"))
        val identity = client().validate()
        assertEquals("ned", identity.user.username)
        assertEquals("secret", server.takeRequest().getHeader("X-Auth-Token"))
        assertEquals("/v1/version", server.takeRequest().path)
    }

    @Test fun `public sharing follows the live server version without raising the login minimum`() = runBlocking {
        val client = client()
        for (version in listOf("2.3.5", "2.3.6")) {
            server.enqueue(MockResponse().setBody("""{"id":1,"username":"ned"}"""))
            server.enqueue(MockResponse().setBody("""{"version":"$version"}"""))
            assertEquals(version, client.validate().version.version)
            server.enqueue(MockResponse().setBody("""{"version":"$version"}"""))
            val observedVersions = mutableListOf<String>()
            val supported = client.supportsPublicSharing { observedVersions.add(it) }
            assertEquals(listOf(version), observedVersions)
            if (version == "2.3.5") assertFalse(supported) else assertTrue(supported)
            assertEquals("/v1/me", server.takeRequest().path)
            assertEquals("/v1/version", server.takeRequest().path)
            assertEquals("/v1/version", server.takeRequest().path)
        }
    }

    @Test fun `share creates or reuses a public link and revoke deletes it`() = runBlocking {
        val client = MinifluxClient(
            server.url("/reader/").toString(), "secret", allowInsecureForTests = true,
        )
        for (code in listOf(201, 200)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("""{"share_code":"abc123"}"""))
            assertEquals(server.url("/reader/share/abc123").toString(), client.shareEntry(42))
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/reader/v1/entries/42/share", request.path)
            assertEquals("secret", request.getHeader("X-Auth-Token"))
        }
        server.enqueue(MockResponse().setResponseCode(204))
        client.unshareEntry(42)
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/reader/v1/entries/42/share", request.path)
        assertEquals("secret", request.getHeader("X-Auth-Token"))
    }

    @Test fun `batched status and stars use update entries contract`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(204))
        client().setRead(listOf(4, 9), true)
        client().setRead(listOf(4), false)
        client().setStarred(listOf(9), true)
        assertEquals("{\"entry_ids\":[4,9],\"status\":\"read\"}", server.takeRequest().body.readUtf8())
        assertEquals("{\"entry_ids\":[4],\"status\":\"unread\"}", server.takeRequest().body.readUtf8())
        assertEquals("{\"entry_ids\":[9],\"starred\":true}", server.takeRequest().body.readUtf8())
    }

    @Test fun `third party save is POST`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(202))
        client().saveToIntegration(42)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/entries/42/save", request.path)
    }

    @Test fun `filtered entries and individual entry use Miniflux contracts`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"total":0,"entries":[]}""").setHeader("Content-Type", "application/json"))
        server.enqueue(MockResponse().setBody("""{"id":42,"feed_id":7,"title":"Article","url":"https://example.com/a","published_at":"2026-08-30T08:00:00Z","changed_at":"2026-08-30T08:01:00Z","status":"unread","starred":false}""").setHeader("Content-Type", "application/json"))

        client().entries(MinifluxEntryQuery(status = MinifluxEntryStatus.UNREAD, order = "published_at", limit = 100))
        assertEquals(
            "/v1/entries?status=unread&direction=desc&order=published_at&limit=100&offset=0",
            server.takeRequest().path,
        )
        assertEquals(42L, client().entry(42).id)
        assertEquals("/v1/entries/42", server.takeRequest().path)
    }

    @Test fun `subscription creates a feed from the shared URL`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"id":7,"title":"Example","site_url":"https://example.com","feed_url":"https://example.com/feed.xml"}""").setHeader("Content-Type", "application/json"))
        client().subscribe("https://example.com", categoryId = null)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/feeds", request.path)
        assertEquals("{\"feed_url\":\"https://example.com\"}", request.body.readUtf8())
    }

    @Test fun `rate limit is classified retryable`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429))
        val error = runCatching { client().categories() }.exceptionOrNull()
        assertTrue(error is ApiException && error.kind == com.nedrichards.brooklet.model.FailureKind.RETRYABLE)
    }

    @Test fun `credential requests do not follow redirects`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/elsewhere")))

        val error = runCatching { client().categories() }.exceptionOrNull()

        assertTrue(error is ApiException && error.code == 302)
        assertEquals(1, server.requestCount)
        assertEquals("secret", server.takeRequest().getHeader("X-Auth-Token"))
    }

    @Test fun `configured service URLs reject embedded credentials`() {
        val error = runCatching { MinifluxClient.requireHttps("https://name:secret@example.com") }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("must not include credentials"))
    }

    private fun client() = MinifluxClient(server.url("/").toString(), "secret", allowInsecureForTests = true)

    @Test fun directBookmarkEndpointRequiresPlainHttpsAddress() {
        assertEquals(true, isValidKarakeepEndpoint("https://host.example/api/bookmarks"))
        listOf("", "http://host.example", "https://user@host.example", "https://host.example/?key=secret",
            "https://host.example/#part").forEach { assertEquals(false, isValidKarakeepEndpoint(it)) }
    }

    @Test fun cancellingASyncCancelsItsHttpCall() = runBlocking {
        val cancelled = java.util.concurrent.CountDownLatch(1)
        val http = authenticatedHttpClient().newBuilder().eventListener(object : okhttp3.EventListener() {
            override fun canceled(call: okhttp3.Call) = cancelled.countDown()
        }).build()
        server.enqueue(MockResponse().setBody("[]").setBodyDelay(3, TimeUnit.SECONDS))
        val client = MinifluxClient(server.url("/").toString(), "secret", http, allowInsecureForTests = true)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { client.categories() }
        assertTrue(server.takeRequest(2, TimeUnit.SECONDS) != null)
        job.cancelAndJoin()
        assertTrue(cancelled.await(1, TimeUnit.SECONDS))
    }

    @Test fun diagnosticsNeverIncludeResponseOrCredentialDetails() {
        val detail = "private-token-and-response"
        for (error in listOf(java.io.IOException(detail), IllegalArgumentException(detail),
            kotlinx.serialization.SerializationException(detail), IllegalStateException(detail),
            ApiException(401, detail, com.nedrichards.brooklet.model.FailureKind.AUTHENTICATION))) {
            assertFalse(serviceError(error).contains(detail))
        }
        assertTrue(runCatching { MinifluxClient("https://example.com/?key=secret", "test") }.isFailure)
    }
}
