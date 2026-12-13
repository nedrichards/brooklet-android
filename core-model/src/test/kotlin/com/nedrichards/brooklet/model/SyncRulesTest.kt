package com.nedrichards.brooklet.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncRulesTest {
    @Test fun `temporary response codes retry`() { listOf(408, 429, 500, 503).forEach { assertEquals(FailureKind.RETRYABLE, RetryClassifier.classify(it)) } }
    @Test fun `authentication does not retry`() { assertEquals(FailureKind.AUTHENTICATION, RetryClassifier.classify(401)) }
    @Test fun `canonical URLs discard fragments and normalize origin`() { assertEquals("https://example.com/story?a=1", canonicalUrl("HTTPS://Example.COM:443/story/?a=1#comments")) }
    @Test fun `incremental cursor overlaps without becoming negative`() {
        assertEquals(940, incrementalStart(1000))
        assertEquals(0, incrementalStart(30))
    }
    @Test fun `pending and valuable entries are protected from pruning`() {
        assertEquals(false, RetentionCandidate(true, true, false, false, 1).canPrune(10))
        assertEquals(false, RetentionCandidate(true, false, true, false, 1).canPrune(10))
        assertEquals(true, RetentionCandidate(true, false, false, false, 1).canPrune(10))
    }

    @Test fun webLinksRequireAHostAndNoEmbeddedCredentials() {
        listOf("file:///tmp", "content://docs/1", "intent://action", "https:opaque", "https:///path",
            "http://user:pass@example.com", "https://example.com:99999", "bad url", "").forEach {
            assertEquals(null, webUrl(it))
        }
        assertEquals("https://example.com/other", webUrl("../other", "https://example.com/news/a"))
        assertEquals("http://example.com", webUrl("HTTP://example.com"))
    }

    @Test fun bookmarkKeysPreserveEncodedSeparators() {
        val url = "https://example.com/a%2Fb?key=x%26y"
        assertEquals(url, canonicalUrl("$url#anchor"))
    }
}
