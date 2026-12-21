package com.viddown.engine.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FacebookUserAgentTest {
    @Test
    fun facebookGetsADesktopStringAndOtherSitesDoNot() {
        RequestIdentity.reset()
        val desktop = UserAgents.desktopChrome(RequestIdentity.userAgent)
        for (url in listOf("https://facebook.com/", "https://m.facebook.com/watch", "https://fb.watch/x")) {
            assertEquals(desktop, RequestIdentity.userAgentFor(url))
        }
        assertFalse(desktop.contains("FB_IAB") || desktop.contains("Mobile") || desktop.contains("Android"))
        assertEquals(RequestIdentity.userAgent, RequestIdentity.userAgentFor("https://example.com/"))
    }
}
