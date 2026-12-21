package com.viddown.engine.api

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A browser cookie store with the real matching rules (domain, host-only, path, Secure), so the probe is tested against them. */
private class FakeBrowserStore(vararg cookies: C) {
    class C(val name: String, val value: String, val domain: String, val hostOnly: Boolean, val path: String = "/", val secure: Boolean = false)

    val all = cookies.toList()
    val asked = ArrayList<String>()
    val stored = ArrayList<Pair<String, String>>()

    fun header(url: String): String? {
        asked += url
        val https = url.startsWith("https://")
        val host = SiteCookies.hostOf(url)!!
        val path = "/" + url.substringAfter("://").substringAfter('/', "").substringBefore('?')
        val hits = all.filter { c ->
            (https || !c.secure) &&
                (if (c.hostOnly) host == c.domain else host == c.domain || host.endsWith("." + c.domain)) &&
                (c.path == "/" || path == c.path || path.startsWith(c.path + "/"))
        }
        return hits.joinToString("; ") { "${it.name}=${it.value}" }.ifEmpty { null }
    }

    fun install() = RequestIdentity.install("UA", object : CookieSource {
        override fun cookieHeaderFor(url: String): String? = header(url)
        override fun storeCookie(url: String, setCookie: String) { stored += url to setCookie }
    })
}

class CookieProbeTest {
    @After fun reset() = RequestIdentity.reset()

    private fun probe(store: FakeBrowserStore, url: String) = CookieProbe.collect(url, 5_000) { store.header(it) }

    private fun List<StoredCookie>.named(name: String) = single { it.name == name }

    @Test
    fun aDomainCookieAndAHostOnlyCookieAreToldApart() {
        val store = FakeBrowserStore(
            FakeBrowserStore.C("shared", "1", "example.com", hostOnly = false),
            FakeBrowserStore.C("wwwonly", "2", "www.example.com", hostOnly = true),
            FakeBrowserStore.C("apexonly", "3", "example.com", hostOnly = true),
        )
        val got = probe(store, "https://www.example.com/watch")
        assertEquals(3, got.size)
        assertEquals(StoredCookie("shared", "1", "example.com", true, "/", false, 5_000), got.named("shared").copy(secure = false))
        assertEquals("www.example.com", got.named("wwwonly").domain)
        assertFalse(got.named("wwwonly").includeSubdomains)
        assertEquals("example.com", got.named("apexonly").domain)
        assertFalse(got.named("apexonly").includeSubdomains)
    }

    @Test
    fun theCookiePathIsTheShallowestPrefixOfTheRequestPathWhereItShowsUp() {
        val store = FakeBrowserStore(
            FakeBrowserStore.C("root", "1", "example.com", false, "/"),
            FakeBrowserStore.C("a", "2", "example.com", false, "/a"),
            FakeBrowserStore.C("ab", "3", "example.com", false, "/a/b"),
            FakeBrowserStore.C("other", "4", "example.com", false, "/zzz"),
        )
        val got = probe(store, "https://example.com/a/b/c?x=1#f")
        assertEquals("/", got.named("root").path)
        assertEquals("/a", got.named("a").path)
        assertEquals("/a/b", got.named("ab").path)
        assertTrue("a path that is not a prefix of the request path is never seen", got.none { it.name == "other" })
    }

    @Test
    fun aCookieThatOnlyHttpsGetsIsSecure() {
        val store = FakeBrowserStore(
            FakeBrowserStore.C("plain", "1", "example.com", false, "/", secure = false),
            FakeBrowserStore.C("sec", "2", "example.com", false, "/", secure = true),
        )
        val got = probe(store, "https://example.com/")
        assertFalse(got.named("plain").secure)
        assertTrue(got.named("sec").secure)
        // a plain http request marks nothing Secure
        assertTrue(probe(store, "http://example.com/").none { it.secure })
    }

    @Test
    fun theOtherDomainsOfTheSameSignInAreIncludedButNeverUnrelatedOnes() {
        val store = FakeBrowserStore(
            FakeBrowserStore.C("SID", "g", "google.com", false, "/", secure = true),
            FakeBrowserStore.C("YSC", "y", "youtube.com", false, "/", secure = true),
            FakeBrowserStore.C("lang", "x", "other.test", false, "/"),
        )
        val got = probe(store, "https://www.youtube.com/watch?v=abc")
        assertEquals(setOf("google.com", "youtube.com"), got.map { it.domain }.toSet())
        assertTrue(got.none { it.name == "lang" })
        // the relation is one way: a google.com address does not get YouTube's cookies
        val fromGoogle = probe(store, "https://drive.google.com/file/d/1")
        assertEquals(setOf("google.com"), fromGoogle.map { it.domain }.toSet())
        // x.com and twitter.com belong together both ways
        val tw = FakeBrowserStore(FakeBrowserStore.C("auth_token", "t", "twitter.com", false, "/", true), FakeBrowserStore.C("ct0", "c", "x.com", false, "/", true))
        assertEquals(setOf("twitter.com", "x.com"), probe(tw, "https://x.com/i/status/1").map { it.domain }.toSet())
    }

    @Test
    fun aShortYouTubeLinkIsAskedAsYouTube() {
        val store = FakeBrowserStore(FakeBrowserStore.C("SID", "g", "youtube.com", false, "/", true))
        store.install()
        assertNotNull(RequestIdentity.cookieHeaderFor("https://youtu.be/abc123"))
        assertEquals("https://www.youtube.com/", store.asked.last())
        assertEquals(setOf("youtube.com"), RequestIdentity.storedCookiesFor("https://youtu.be/abc123", 1).map { it.domain }.toSet())
        // every other address is asked as it is
        RequestIdentity.cookieHeaderFor("https://example.com/x")
        assertEquals("https://example.com/x", store.asked.last())
    }

    @Test
    fun anAddressWithoutASiteDomainOnlyGetsItsOwnHost() {
        val store = FakeBrowserStore(FakeBrowserStore.C("a", "1", "127.0.0.1", true), FakeBrowserStore.C("b", "2", "alice.github.io", true))
        assertEquals(listOf("127.0.0.1"), probe(store, "http://127.0.0.1:8080/x").map { it.domain })
        assertEquals(listOf("alice.github.io"), probe(store, "https://alice.github.io/p").map { it.domain })
    }

    @Test
    fun nothingInTheStoreGivesNothing() {
        assertTrue(probe(FakeBrowserStore(), "https://www.youtube.com/watch?v=1").isEmpty())
    }

    @Test
    fun pathPrefixesStopAtSixLevelsAndAtUnsafeSegments() {
        assertEquals(listOf("/"), CookieProbe.pathPrefixes("https://a.test"))
        assertEquals(listOf("/", "/a", "/a/b"), CookieProbe.pathPrefixes("https://a.test/a/b/?q=1#x"))
        assertEquals(7, CookieProbe.pathPrefixes("https://a.test/1/2/3/4/5/6/7/8").size)
        assertEquals(listOf("/", "/ok"), CookieProbe.pathPrefixes("https://a.test/ok/bad seg/x"))
    }
}

class NetscapeCookiesTest {
    @Test
    fun theFileKeepsDomainPathSecureAndHttpOnlyAndReadsBackTheSame() {
        val cookies = listOf(
            StoredCookie("SID", "s1", "google.com", true, "/", true, 100, httpOnly = true),
            StoredCookie("host", "h1", "www.example.com", false, "/a", false, 0),
        )
        val text = BrowserCookies.toNetscapeFile(cookies)!!
        assertTrue(text.contains("#HttpOnly_.google.com\tTRUE\t/\tTRUE\t100\tSID\ts1\n"))
        assertTrue(text.contains("\nwww.example.com\tFALSE\t/a\tFALSE\t0\thost\th1\n"))
        assertEquals(cookies, BrowserCookies.parseNetscapeFile(text))
    }

    @Test
    fun unsafeCookiesAreLeftOutAndCommentsAndBadLinesAreSkippedOnReading() {
        val text = BrowserCookies.toNetscapeFile(
            listOf(
                StoredCookie("ok", "1", "a.test", true, "/", true, 1),
                StoredCookie("bad", "x\ty", "a.test", true, "/", true, 1),
                StoredCookie("sp ace", "1", "a.test", true, "/", true, 1),
                StoredCookie("nopath", "1", "a.test", true, "p", true, 1),
            ),
        )!!
        assertEquals(1, text.lines().count { it.isNotEmpty() && !it.startsWith("#") })
        val read = BrowserCookies.parseNetscapeFile("# a comment\n\nnot a cookie line\n.a.test\tTRUE\t/\tTRUE\t5\tn\tv\r\n")
        assertEquals(listOf(StoredCookie("n", "v", "a.test", true, "/", true, 5)), read)
        assertNull(BrowserCookies.toNetscapeFile(emptyList()))
    }

    @Test
    fun theHeaderFormStillWorksForARequestThatCameWithItsOwnCookies() {
        val list = BrowserCookies.toStoredCookies("sid=abc; theme=dark", "https://www.example.com/a", 9)
        assertEquals(listOf("sid", "theme"), list.map { it.name })
        assertTrue(list.all { it.domain == "example.com" && it.includeSubdomains && it.path == "/" && it.secure })
    }
}

class CookieWriteBackTest {
    private val before = listOf(
        StoredCookie("PSIDTS", "old", "youtube.com", true, "/", true, 9_999_999_999),
        StoredCookie("keep", "same", "youtube.com", true, "/", true, 9_999_999_999),
    )

    @Test
    fun onlyNewAndChangedCookiesOfTheSitesOwnDomainsGoBack() {
        val after = listOf(
            StoredCookie("PSIDTS", "rotated", "youtube.com", true, "/", true, 2_000_000_000, httpOnly = true),
            StoredCookie("keep", "same", "youtube.com", true, "/", true, 9_999_999_999),
            StoredCookie("brand", "new", "www.youtube.com", false, "/", false, 0),
            StoredCookie("SIDCC", "g", "google.com", true, "/", true, 2_000_000_000),
            StoredCookie("evil", "1", "other.test", true, "/", true, 0),
        )
        val out = CookieWriteBack.forStore("https://www.youtube.com/watch?v=1", before, after, 1_000_000_000)
        assertEquals(listOf("PSIDTS", "brand", "SIDCC"), out.map { it.second.substringBefore('=') })
        assertEquals("https://youtube.com/", out[0].first)
        assertEquals("https://www.youtube.com/", out[1].first)
        assertEquals("PSIDTS=rotated; Domain=youtube.com; Path=/; Secure; HttpOnly; Expires=Wed, 18 May 2033 03:33:20 GMT", out[0].second)
        assertEquals("brand=new; Path=/", out[1].second)
    }

    @Test
    fun nothingChangedMeansNothingIsWritten() {
        assertTrue(CookieWriteBack.forStore("https://www.youtube.com/", before, before, 1).isEmpty())
    }

    @Test
    fun aSetCookieThatDeletesIsRecognised() {
        assertTrue(SetCookieHeaders.isRemoval("SID=; Domain=.youtube.com; Max-Age=0"))
        assertTrue(SetCookieHeaders.isRemoval("SID=x; Max-Age=-1"))
        assertTrue(SetCookieHeaders.isRemoval("SID=x; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/"))
        assertTrue(SetCookieHeaders.isRemoval("garbage"))
        assertFalse(SetCookieHeaders.isRemoval("SID=x; Expires=Wed, 18 May 2033 03:33:20 GMT; Path=/", nowMillis = 1_700_000_000_000))
        assertFalse(SetCookieHeaders.isRemoval("SID=x; Max-Age=3600; Secure"))
        assertFalse(SetCookieHeaders.isRemoval("SID=x; HttpOnly"))
    }
}

class YoutubeAuthTest {
    @After fun reset() = RequestIdentity.reset()

    @Test
    fun theHeaderIsTheBrowsersSapisidHashForTheRequestsOrigin() {
        val h = YoutubeAuth.authorizationHeaders(
            "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            "SAPISID=SECRETA; __Secure-1PAPISID=SECRET1; __Secure-3PAPISID=SECRET3; YSC=x",
            1_700_000_000,
        )
        assertEquals(
            "SAPISIDHASH 1700000000_60fe9771da6e8407e83aead0ef726616e5b9d649 SAPISID1PHASH 1700000000_74edabb668624e73682f8fdc0c0b838367f8eab1 SAPISID3PHASH 1700000000_272ae9cf8884835659880fc48b1f7db78c34cdc0",
            h["Authorization"],
        )
        assertEquals("https://www.youtube.com", h["X-Origin"])
        assertEquals("0", h["X-Goog-AuthUser"])
    }

    @Test
    fun withoutSapisidThereIsNoHeaderAndOnlyYouTubeHostsGetOne() {
        assertTrue(YoutubeAuth.authorizationHeaders("https://www.youtube.com/youtubei/v1/next", "YSC=x", 1).isEmpty())
        assertTrue(YoutubeAuth.authorizationHeaders("https://evil.test/youtubei/v1/next", "SAPISID=a", 1).isEmpty())
        // the 3P cookie stands in for SAPISID, as yt-dlp does
        val only3 = YoutubeAuth.authorizationHeaders("https://music.youtube.com/youtubei/v1/browse", "__Secure-3PAPISID=SECRET3", 1_700_000_000)
        assertTrue(only3["Authorization"]!!.startsWith("SAPISIDHASH 1700000000_"))
        assertEquals("https://music.youtube.com", only3["X-Origin"])
    }

    @Test
    fun theClientOfARequestDecidesWhetherItIsAWebSession() {
        val web = "{\"context\":{\"client\":{\"hl\":\"en\",\"clientName\":\"WEB\",\"clientVersion\":\"2.2025\"}}}".toByteArray()
        val ios = "{\"context\":{\"client\":{\"clientName\": \"IOS\"}}}".toByteArray()
        assertEquals("WEB", YoutubeAuth.clientNameOf(web))
        assertEquals("IOS", YoutubeAuth.clientNameOf(ios))
        assertNull(YoutubeAuth.clientNameOf(null))
        assertNull(YoutubeAuth.clientNameOf("{}".toByteArray()))
        assertTrue(YoutubeAuth.isMobileClient("IOS"))
        assertTrue(YoutubeAuth.isMobileClient("ANDROID_VR"))
        assertFalse(YoutubeAuth.isMobileClient("WEB"))
        assertFalse(YoutubeAuth.isMobileClient("TVHTML5"))
        assertFalse(YoutubeAuth.isMobileClient(null))
        assertTrue(YoutubeAuth.isInnerTubeUrl("https://www.youtube.com/youtubei/v1/player"))
        assertFalse(YoutubeAuth.isInnerTubeUrl("https://www.youtube.com/watch?v=1"))
        assertFalse(YoutubeAuth.isInnerTubeUrl("https://evil.test/youtubei/v1/player"))
    }

    @Test
    fun googleSitesGetPlainChromeAndEveryOtherSiteKeepsTheAppsAgent() {
        val webView = "Mozilla/5.0 (Linux; Android 13; Pixel 7 Build/TQ3A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36 [FB_IAB/FB4A;FBAV/450.0.0.38.108;]"
        RequestIdentity.install(webView, null)
        val chrome = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        for (u in listOf("https://accounts.google.com/signin", "https://www.youtube.com/watch?v=1", "https://youtu.be/x", "https://www.google.com.bd/", "https://rr1---sn.googlevideo.com/videoplayback")) {
            assertEquals(u, chrome, RequestIdentity.userAgentFor(u))
        }
        for (u in listOf("https://www.facebook.com/", "https://example.com/", "https://notgoogle.com/", null)) {
            assertEquals(u, webView, RequestIdentity.userAgentFor(u))
        }
    }
}
