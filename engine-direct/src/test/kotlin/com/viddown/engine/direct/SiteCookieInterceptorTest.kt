package com.viddown.engine.direct

import com.viddown.engine.api.CookieSource
import com.viddown.engine.api.RequestIdentity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Real OkHttp against a local server. "127.0.0.1" and "localhost" are two different hosts (two different sites) that reach the same
 * server, so a redirect from one to the other is a redirect to another site.
 */
class SiteCookieInterceptorTest {
    @After fun reset() = RequestIdentity.reset()

    private fun server(): TestServer = TestServer().also { s ->
        s.route("/start") { ex, _ ->
            ex.responseHeaders.set("Location", "http://localhost:${s.port}/final")
            ex.sendResponseHeaders(302, -1)
        }
        s.route("/final") { ex, _ ->
            ex.sendResponseHeaders(200, 2)
            ex.responseBody.use { it.write("ok".toByteArray()) }
        }
    }

    private fun fetchStart(s: TestServer, cookie: String?) {
        val transport = OkHttpTransport()
        try {
            val headers = if (cookie == null) emptyMap() else mapOf("Cookie" to cookie)
            transport.newCall(HttpRequest(s.url("/start"), headers = headers)).execute().use { assertEquals(200, it.code) }
        } finally {
            transport.close()
        }
    }

    @Test
    fun withoutABrowserStoreACookieCopyNeverLeavesItsOwnHostNotEvenOnARedirect() {
        server().use { s ->
            fetchStart(s, "a=1")
            assertEquals("a=1", s.requestsFor("/start").single().header("cookie"))
            assertNull(s.requestsFor("/final").single().header("cookie"))
        }
    }

    @Test
    fun withTheBrowserStoreEveryHopGetsExactlyTheCookiesOfItsOwnSite() {
        RequestIdentity.install("UA", CookieSource { url -> if (url.contains("127.0.0.1")) "ip=1" else if (url.contains("localhost")) "lh=2" else null })
        server().use { s ->
            fetchStart(s, "a=copy-of-an-old-store")
            assertEquals("ip=1", s.requestsFor("/start").single().header("cookie"))
            assertEquals("lh=2", s.requestsFor("/final").single().header("cookie"))
        }
    }

    @Test
    fun aSiteTheStoreHasNothingForGetsNoCookieEvenWhenTheRequestBroughtOne() {
        RequestIdentity.install("UA", CookieSource { null })
        server().use { s ->
            fetchStart(s, "a=1")
            assertNull(s.requestsFor("/start").single().header("cookie"))
            assertNull(s.requestsFor("/final").single().header("cookie"))
        }
    }

    private fun fetchSettingCookies(s: TestServer) {
        s.route("/x") { ex, _ ->
            ex.responseHeaders.add("Set-Cookie", "PSIDTS=new; Path=/; Secure")
            ex.responseHeaders.add("Set-Cookie", "gone=; Max-Age=0; Path=/")
            ex.sendResponseHeaders(200, 2)
            ex.responseBody.use { it.write("ok".toByteArray()) }
        }
        val transport = OkHttpTransport()
        try {
            transport.newCall(HttpRequest(s.url("/x"))).execute().use { assertEquals(200, it.code) }
        } finally {
            transport.close()
        }
    }

    @Test
    fun cookiesTheSiteSetsInItsAnswerAreKeptInTheBrowserStoreButARemovalIsNot() {
        val stored = CopyOnWriteArrayList<String>()
        RequestIdentity.install(
            "UA",
            object : CookieSource {
                override fun cookieHeaderFor(url: String): String? = "sid=1"
                override fun storeCookie(url: String, setCookie: String) { stored += setCookie }
            },
        )
        TestServer().use { fetchSettingCookies(it) }
        assertEquals(listOf("PSIDTS=new; Path=/; Secure"), stored.toList())
    }

    @Test
    fun aSiteTheBrowserHasNoSessionForGetsNothingStored() {
        val stored = CopyOnWriteArrayList<String>()
        RequestIdentity.install(
            "UA",
            object : CookieSource {
                override fun cookieHeaderFor(url: String): String? = null
                override fun storeCookie(url: String, setCookie: String) { stored += setCookie }
            },
        )
        TestServer().use { fetchSettingCookies(it) }
        assertEquals(emptyList<String>(), stored.toList())
    }
}
