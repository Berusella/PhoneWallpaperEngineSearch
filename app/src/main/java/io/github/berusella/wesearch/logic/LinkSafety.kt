package io.github.berusella.wesearch.logic

/**
 * What happens when a description link is tapped. Steam's own client warns before it opens a
 * link that leaves Steam; this app does the same: a link to a Steam host whose label doesn't
 * show another address opens at once, anything else asks first with the real host.
 */
sealed interface LinkDecision {
    data object Open : LinkDecision

    /** Ask first: the link goes to [host]. */
    data class Confirm(val host: String) : LinkDecision

    /** Not a link the app opens (not plain http(s), userinfo, a host that isn't plain ASCII). */
    data object Refuse : LinkDecision
}

object LinkSafety {
    /** Hosts (and their subdomains) that open without asking. */
    private val STEAM_HOSTS = listOf("steamcommunity.com", "steampowered.com")

    private val HOST_LIKE = Regex("""^[a-z0-9-]+(\.[a-z0-9-]+)+$""")

    /**
     * The lower-case host of a plain http(s) URL, or null when the URL is not one the app opens:
     * not http(s), an authority with userinfo ('@'), a host with anything but ASCII letters,
     * digits, dots and hyphens (no look-alike Unicode, no bidi controls), or an empty host.
     */
    fun host(url: String): String? {
        val m = Regex("""^https?://([^/?#]*)""", RegexOption.IGNORE_CASE).find(url) ?: return null
        val authority = m.groupValues[1]
        if ('@' in authority) return null
        val host = authority.substringBefore(':').lowercase()
        if (!HOST_LIKE.matches(host)) return null
        val port = authority.substringAfter(':', "")
        if (authority.contains(':') && (port.isEmpty() || port.length > 5 || !port.all { it in '0'..'9' })) return null
        return host
    }

    fun isSteamHost(host: String): Boolean = STEAM_HOSTS.any { host == it || host.endsWith(".$it") }

    /**
     * The host a link label shows, if the label reads like an address: with a scheme
     * ("https://x.com"), starting with "www.", or a host followed by a path ("x.com/page").
     * A bare "image.png" or "v1.2" is not an address.
     */
    fun labelHost(label: String): String? {
        var t = label.trim().lowercase()
        if (t.isEmpty() || t.any { it.isWhitespace() }) return null
        val schemed = t.startsWith("http://") || t.startsWith("https://")
        t = t.removePrefix("http://").removePrefix("https://")
        if (!schemed && !t.startsWith("www.") && !t.contains('/')) return null
        val h = t.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':').substringAfterLast('@')
        if (!HOST_LIKE.matches(h)) return null
        // "v1.2" or "file.png" are not addresses: the last label must be letters only.
        val tld = h.substringAfterLast('.')
        if (tld.length < 2 || !tld.all { it in 'a'..'z' }) return null
        return h.removePrefix("www.")
    }

    fun decide(url: String, label: String): LinkDecision {
        if (BbCode.safeUrl(url) != url) return LinkDecision.Refuse
        val host = host(url) ?: return LinkDecision.Refuse
        val shown = labelHost(label)
        val labelMisleads = shown != null && shown != host.removePrefix("www.")
        return if (isSteamHost(host) && !labelMisleads) LinkDecision.Open else LinkDecision.Confirm(host)
    }
}
