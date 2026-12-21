package com.viddown.core.model

import java.net.URI

/** A site the user can open with one tap from the Home screen. [title] may be blank: the site's name is then taken from the address. */
data class SiteShortcut(val title: String, val url: String) {
    /** The address without "www.", or null when it cannot be read. */
    val host: String?
        get() = try {
            URI(url).host?.removePrefix("www.")?.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            null
        }

    /** What is written under the icon. */
    val label: String get() = title.ifBlank { host ?: url }
}

object SiteShortcuts {
    /** Shown until the user changes the list. */
    val defaults: List<SiteShortcut> = listOf(
        SiteShortcut("YouTube", "https://www.youtube.com"),
        SiteShortcut("Google", "https://www.google.com"),
    )

    /** The most shortcuts that can be kept. */
    const val MAX = 24

    /** Two addresses that only differ in case, "www." or a closing slash are the same site. */
    fun sameSite(a: String, b: String): Boolean = normalize(a) == normalize(b)

    private fun normalize(url: String): String =
        url.trim().lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')
}
