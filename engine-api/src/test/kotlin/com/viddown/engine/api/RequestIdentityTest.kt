package com.viddown.engine.api

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestIdentityTest {
    @After fun reset() = RequestIdentity.reset()

    @Test
    fun withoutAnInstallationTheFallbackAgentIsUsedAndThereIsNoCookieStore() {
        assertEquals(RequestIdentity.FALLBACK_USER_AGENT, RequestIdentity.userAgent)
        assertFalse(RequestIdentity.hasCookieSource)
        assertNull(RequestIdentity.cookieHeaderFor("https://a.test/"))
    }

    @Test
    fun theAgentIsReadOnceAndLazilyAndAFailingSupplierFallsBackWithoutCachingTheFailure() {
        var calls = 0
        RequestIdentity.install({ calls++; "UA/1" }, null)
        assertEquals(0, calls)
        assertEquals("UA/1", RequestIdentity.userAgent)
        assertEquals("UA/1", RequestIdentity.userAgent)
        assertEquals(1, calls)

        var fail = true
        RequestIdentity.install({ if (fail) throw IllegalStateException("not ready") else "UA/2" }, null)
        assertEquals(RequestIdentity.FALLBACK_USER_AGENT, RequestIdentity.userAgent)
        fail = false
        assertEquals("UA/2", RequestIdentity.userAgent)
    }

    @Test
    fun anAgentWithAControlCharacterIsNeverUsed() {
        RequestIdentity.install("bad\r\nX: 1", null)
        assertEquals(RequestIdentity.FALLBACK_USER_AGENT, RequestIdentity.userAgent)
    }

    @Test
    fun aBrokenCookieStoreMeansNoCookiesNotACrash() {
        RequestIdentity.install("UA", CookieSource { throw IllegalStateException("boom") })
        assertNull(RequestIdentity.cookieHeaderFor("https://a.test/"))
    }
}

class SiteCookiesTest {
    @After fun reset() = RequestIdentity.reset()

    private fun store(vararg sites: Pair<String, String>) =
        RequestIdentity.install("UA", CookieSource { url -> sites.firstOrNull { url.contains(it.first) }?.second })

    @Test
    fun theStoreIsAskedForTheAddressOfEveryHopSoASiteOnlyGetsItsOwnCookies() {
        store("a.test" to "a=1", "b.test" to "b=2")
        // the request was made for a.test with a copy of a.test's cookies, then redirected to b.test
        assertEquals("a=1", SiteCookies.cookieFor("https://a.test/x", "a=1", manualMayBeSent = true, manualIsBrowserCopy = true))
        assertEquals("b=2", SiteCookies.cookieFor("https://b.test/y", "a=1", manualMayBeSent = false, manualIsBrowserCopy = true))
    }

    @Test
    fun aSiteWithNoCookiesInTheStoreGetsNoneEvenIfTheRequestBroughtACopy() {
        store("a.test" to "a=1")
        assertNull(SiteCookies.cookieFor("https://c.test/", "a=1", manualMayBeSent = false, manualIsBrowserCopy = true))
        // the user signed out of a.test: an old copy is not sent
        RequestIdentity.install("UA", CookieSource { null })
        assertNull(SiteCookies.cookieFor("https://a.test/", "a=1", manualMayBeSent = true, manualIsBrowserCopy = true))
    }

    @Test
    fun withoutAStoreACopyIsOnlySentToItsOwnHost() {
        assertEquals("a=1", SiteCookies.cookieFor("https://a.test/", "a=1", manualMayBeSent = true, manualIsBrowserCopy = true))
        assertNull(SiteCookies.cookieFor("https://b.test/", "a=1", manualMayBeSent = false, manualIsBrowserCopy = true))
    }

    @Test
    fun cookiesAnEngineBringsOfItsOwnAreCompletedWithTheBrowsersAndTheBrowsersWin() {
        store("youtube.test" to "SID=browser; PREF=x")
        assertEquals(
            "SOCS=consent; SID=browser; PREF=x",
            SiteCookies.cookieFor("https://www.youtube.test/p", "SOCS=consent; SID=engine", manualMayBeSent = true, manualIsBrowserCopy = false),
        )
        // on another host the engine's own cookies are not sent either
        assertNull(SiteCookies.cookieFor("https://other.test/p", "SOCS=consent", manualMayBeSent = false, manualIsBrowserCopy = false))
    }

    @Test
    fun hostsAreReadTheSameWayEverywhere() {
        assertEquals("cdn.example.com", SiteCookies.hostOf("https://user@CDN.Example.com.:8443/x?y=https://evil.test/"))
        assertNull(SiteCookies.hostOf("not a url"))
        assertTrue(SiteCookies.merge("a=1", "a=2; b=3") == "a=2; b=3")
    }
}
