package com.viddown.app.browser

import android.os.SystemClock
import android.webkit.CookieManager

/**
 * The WebView keeps its cookies in memory and writes them to disk later. A sign-in that has only just finished is lost if the app is
 * killed before that, and every engine reads the cookies from this very store. [soon] asks for the write after a page has loaded (at
 * most once every few seconds), [now] is for the moments the app goes to the background.
 */
object CookieFlush {
    private const val MIN_GAP_MS = 5_000L

    @Volatile private var last = 0L

    fun soon() {
        val now = SystemClock.uptimeMillis()
        if (now - last < MIN_GAP_MS) return
        now()
    }

    fun now() {
        last = SystemClock.uptimeMillis()
        try {
            CookieManager.getInstance().flush()
        } catch (e: Throwable) {
            // the WebView is not available: there is nothing to write
        }
    }
}
