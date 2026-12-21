package com.viddown.engine.api

/**
 * One cookie with the attributes a cookie file needs. The browser's own API only hands over "name=value" pairs per address, so
 * [CookieProbe] rebuilds the attributes by asking the store about several addresses (see there for what is exact and what is not).
 */
data class StoredCookie(
    val name: String,
    val value: String,
    /** Without a leading dot. */
    val domain: String,
    /** True for a cookie that every subdomain of [domain] gets too (a "Domain=" cookie); false for a host-only cookie. */
    val includeSubdomains: Boolean,
    val path: String = "/",
    val secure: Boolean = true,
    /** Unix time; 0 = a session cookie. */
    val expiresAtSeconds: Long = 0,
    val httpOnly: Boolean = false,
) {
    /** Two cookies with the same key are the same cookie (a new value replaces the old one). */
    val key: String get() = domain.lowercase() + "\t" + path + "\t" + name
}

/**
 * Rebuilds [StoredCookie]s from a store that only answers "which cookies would you send to this address?" (Android's CookieManager).
 *
 *  * Several sites: the cookies of every registrable domain of the request's site family ([SiteFamilies]), not just the one in the link.
 *  * Domain or host-only: a cookie that shows at both the bare domain and its "www." host is a domain cookie; one that shows at only
 *    one of them is host-only for that host. The request's own host is asked as well.
 *  * Path: the request's own path is asked prefix by prefix ("/", "/a", "/a/b"); the shallowest prefix where a cookie shows up is
 *    its path. A cookie whose path is not a prefix of the request's path is never seen (the store would not send it either).
 *  * Secure: a cookie that the store sends for https but not for http is Secure.
 *  * Not known: HttpOnly (the cookie file does not need it) and the real expiry (every cookie gets [expiresAtSeconds]).
 */
object CookieProbe {
    private const val MAX_PATH_LEVELS = 6
    private const val MAX_HOSTS = 16
    private const val MAX_COOKIES = 400

    fun collect(url: String, expiresAtSeconds: Long, ask: (String) -> String?): List<StoredCookie> {
        val host = SiteCookies.hostOf(url) ?: return emptyList()
        val https = url.trim().startsWith("https://", ignoreCase = true)
        val scheme = if (https) "https" else "http"
        val domains = SiteFamilies.domainsFor(host)

        val hosts = LinkedHashSet<String>()
        for (d in domains) {
            hosts += d
            hosts += "www.$d"
        }
        hosts += host
        val probeHosts = hosts.take(MAX_HOSTS)
        val requestPaths = pathPrefixes(url)

        // cookie (name + value) -> host -> shallowest path where that host's answer holds it
        val seen = LinkedHashMap<String, LinkedHashMap<String, String>>()
        val plainHttp = HashMap<String, Set<String>>()
        for (h in probeHosts) {
            val paths = if (h == host) requestPaths else listOf("/")
            for (p in paths) {
                for ((name, value) in BrowserCookies.parseHeader(ask("$scheme://$h$p"))) {
                    seen.getOrPut(name + "\u0000" + value) { LinkedHashMap() }.putIfAbsent(h, p)
                }
            }
        }
        if (seen.isEmpty()) return emptyList()

        val out = LinkedHashMap<String, StoredCookie>()
        for ((nv, hostPaths) in seen) {
            val name = nv.substringBefore('\u0000')
            val value = nv.substringAfter('\u0000')
            // group the hosts that held this cookie by their site domain
            val bySite = LinkedHashMap<String, MutableList<Map.Entry<String, String>>>()
            for (e in hostPaths.entries) bySite.getOrPut(BrowserCookies.siteDomainOf(e.key) ?: e.key) { ArrayList() }.add(e)
            for ((site, entries) in bySite) {
                val shared = entries.size >= 2 && BrowserCookies.siteDomainOf(entries[0].key) != null
                val first = entries[0]
                val path = entries.map { it.value }.minByOrNull { it.length } ?: "/"
                val domain = if (shared) site else first.key
                val secure = https && !sentOverPlainHttp(ask, plainHttp, first.key, path, nv)
                val cookie = StoredCookie(name, value, domain, shared, path, secure, expiresAtSeconds)
                out.putIfAbsent(cookie.key, cookie)
            }
        }
        return out.values.take(MAX_COOKIES)
    }

    /** True when the store also sends the cookie for plain http at [host] + [path] (so it is not Secure). Asked once per address. */
    private fun sentOverPlainHttp(
        ask: (String) -> String?,
        cache: HashMap<String, Set<String>>,
        host: String,
        path: String,
        nameValue: String,
    ): Boolean {
        val plain = cache.getOrPut("$host$path") {
            BrowserCookies.parseHeader(ask("http://$host$path")).mapTo(HashSet()) { it.first + "\u0000" + it.second }
        }
        return nameValue in plain
    }

    /** "/", then each cumulative path segment of [url]: "/a", "/a/b" (at most [MAX_PATH_LEVELS]). Query and fragment are dropped. */
    internal fun pathPrefixes(url: String): List<String> {
        val afterScheme = url.trim().substringAfter("://", "")
        val slash = afterScheme.indexOf('/')
        val out = ArrayList<String>()
        out += "/"
        if (slash < 0) return out
        val path = afterScheme.substring(slash).substringBefore('?').substringBefore('#')
        var current = ""
        for (segment in path.split('/').filter { it.isNotEmpty() }.take(MAX_PATH_LEVELS)) {
            if (segment.any { it.code <= 0x20 || it.code == 0x7f || it == '\\' }) break
            current += "/$segment"
            out += current
        }
        return out
    }
}
