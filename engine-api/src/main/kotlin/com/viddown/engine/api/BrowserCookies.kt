package com.viddown.engine.api

/**
 * The cookies the in-app browser holds for a site, turned into the Netscape cookie file that yt-dlp reads with --cookies, and back.
 *
 * The browser only gives "name=value; name2=value2" headers per address. [CookieProbe] rebuilds domain, path, Secure and the
 * other domains of the same sign-in (see [SiteFamilies]) from several such answers; the plain header form below is only the
 * fallback for a request that came with its own Cookie header (JVM tests). Nothing here signs in anywhere: it only hands over what
 * the browser already holds. The text may contain secrets: it is written to a private temporary file for one run and never
 * logged (see [Redactor]).
 */
object BrowserCookies {
    private const val MAX_HEADER_CHARS = 32_768
    private const val MAX_COOKIES = 400
    private const val MAX_LINES = 5_000
    private const val FILE_HEADER = "# Netscape HTTP Cookie File"

    /** Second-level labels that sit under a two-letter country code (example.co.uk, site.com.bd): the site's domain is three labels there. */
    private val countrySecondLevel = setOf("co", "com", "org", "net", "gov", "edu", "ac", "or", "ne", "go")

    /** The Cookie header in [headers] (any letter case), or null when there is none or it is blank. */
    fun headerOf(headers: Map<String, String>): String? =
        headers.entries.firstOrNull { it.key.equals("Cookie", ignoreCase = true) }?.value?.takeIf { it.isNotBlank() }

    /**
     * The content of a Netscape cookie file for [cookieHeader] as sent to [url], or null when nothing usable is left (no host, too
     * large, or every cookie was refused). A cookie whose name or value holds a control character (tab, line break...) is skipped, so
     * a value can never add a line or a field of its own. [expiresAtSeconds] is a Unix time in the future.
     */
    fun toNetscapeFile(cookieHeader: String, url: String, expiresAtSeconds: Long): String? =
        toNetscapeFile(toStoredCookies(cookieHeader, url, expiresAtSeconds))

    /** The cookies of one plain header for the site of [url]: every one for the site's own domain, path "/" (all that a header says). */
    fun toStoredCookies(cookieHeader: String, url: String, expiresAtSeconds: Long): List<StoredCookie> {
        if (cookieHeader.length > MAX_HEADER_CHARS) return emptyList()
        val host = SiteCookies.hostOf(url) ?: return emptyList()
        val (domain, includeSubdomains) = domainFor(host)
        val secure = url.trim().startsWith("https://", ignoreCase = true)
        return parseHeader(cookieHeader).map { (name, value) ->
            StoredCookie(name, value, domain.removePrefix("."), includeSubdomains, "/", secure, expiresAtSeconds)
        }.take(MAX_COOKIES)
    }

    /** The content of a Netscape cookie file for [cookies], or null when none is usable. Unsafe names, values, domains and paths are skipped. */
    fun toNetscapeFile(cookies: List<StoredCookie>): String? {
        val lines = ArrayList<String>()
        for (c in cookies) {
            val domain = c.domain.trimStart('.')
            if (c.name.isEmpty() || c.value.isEmpty() || domain.isEmpty() || !c.path.startsWith("/")) continue
            if (c.name.any { it == ' ' } || domain.any { it == ' ' } || c.path.any { it == ' ' }) continue
            if (!isPlain(c.name) || !isPlain(c.value) || !isPlain(domain) || !isPlain(c.path)) continue
            val shown = (if (c.includeSubdomains) "." else "") + domain
            val flag = if (c.includeSubdomains) "TRUE" else "FALSE"
            val secure = if (c.secure) "TRUE" else "FALSE"
            lines += (if (c.httpOnly) "#HttpOnly_" else "") + "$shown\t$flag\t${c.path}\t$secure\t${c.expiresAtSeconds}\t${c.name}\t${c.value}"
            if (lines.size >= MAX_COOKIES) break
        }
        if (lines.isEmpty()) return null
        return buildString {
            append(FILE_HEADER).append('\n')
            for (line in lines) append(line).append('\n')
        }
    }

    /**
     * The cookies in a Netscape cookie file such as yt-dlp saves at the end of a run ("#HttpOnly_" lines included; other comments and
     * malformed lines are skipped). Reads at most [MAX_LINES] lines.
     */
    fun parseNetscapeFile(text: String): List<StoredCookie> {
        val out = ArrayList<StoredCookie>()
        var count = 0
        for (raw in text.lineSequence()) {
            if (++count > MAX_LINES) break
            var line = raw.trimEnd('\r')
            if (line.isBlank()) continue
            var httpOnly = false
            if (line.startsWith("#HttpOnly_")) {
                httpOnly = true
                line = line.removePrefix("#HttpOnly_")
            } else if (line.startsWith("#")) {
                continue
            }
            val f = line.split('\t')
            if (f.size < 7) continue
            val domain = f[0].trimStart('.').lowercase()
            val name = f[5]
            val value = f[6]
            val path = f[2]
            if (domain.isEmpty() || name.isEmpty() || value.isEmpty() || !path.startsWith("/")) continue
            out += StoredCookie(
                name = name,
                value = value,
                domain = domain,
                includeSubdomains = f[1].equals("TRUE", ignoreCase = true) || f[0].startsWith("."),
                path = path,
                secure = f[3].equals("TRUE", ignoreCase = true),
                expiresAtSeconds = f[4].trim().toLongOrNull() ?: 0L,
                httpOnly = httpOnly,
            )
        }
        return out
    }

    /** The (name, value) pairs of one "a=1; b=2" Cookie header; pairs that are empty, have no name or hold a control character are left out. */
    fun parseHeader(header: String?): List<Pair<String, String>> {
        if (header == null || header.length > MAX_HEADER_CHARS) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        for (part in header.split(';')) {
            val pair = part.trim()
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val name = pair.substring(0, eq).trim()
            val value = pair.substring(eq + 1).trim()
            if (name.isEmpty() || value.isEmpty() || !isPlain(name) || !isPlain(value) || name.any { it == ' ' }) continue
            out += name to value
        }
        return out
    }

    /**
     * The registrable domain of [host] (no leading dot: "example.com", "site.com.bd", "youtube.com" for youtu.be), or null when the
     * address has no site domain of its own (localhost, an IP address, a shared hosting suffix such as github.io).
     */
    fun siteDomainOf(host: String): String? {
        val (domain, includeSubdomains) = domainFor(host)
        return if (includeSubdomains) domain.removePrefix(".") else null
    }

    private fun isPlain(text: String): Boolean = text.none { it.code < 0x20 || it.code == 0x7f }

    /**
     * Hosts where every customer gets a subdomain (github.io, vercel.app...): the part after the first label is NOT one site, so a
     * cookie of one customer must never be written for the whole suffix. Cookies for these hosts stay host-only.
     */
    private val sharedHostingSuffixes = setOf(
        "github.io", "gitlab.io", "blogspot.com", "herokuapp.com", "vercel.app", "netlify.app", "pages.dev", "workers.dev",
        "web.app", "firebaseapp.com", "appspot.com", "azurewebsites.net", "cloudfront.net", "amazonaws.com", "onrender.com",
        "fly.dev", "repl.co", "glitch.me", "ngrok.io", "ngrok-free.app", "pythonanywhere.com", "myshopify.com", "wixsite.com",
        "weebly.com", "tumblr.com",
    )

    /** The cookie domain for [host] and whether subdomains share it. Addresses without a name (127.0.0.1, localhost) stay host-only. */
    private fun domainFor(host: String): Pair<String, Boolean> {
        if (host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")) return ".youtube.com" to true
        if (!host.contains('.') || host.all { it.isDigit() || it == '.' }) return host to false
        if (sharedHostingSuffixes.any { host == it || host.endsWith(".$it") }) return host to false
        val labels = host.split('.')
        val keep = if (labels.size > 2 && labels.last().length == 2 && labels[labels.size - 2] in countrySecondLevel) 3 else 2
        return "." + labels.takeLast(keep.coerceAtMost(labels.size)).joinToString(".") to true
    }
}
