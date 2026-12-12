package com.nemotech.webapp

import android.net.Uri

/** Single source of truth for which URLs may load inside the WebView. */
object UrlPolicy {

    private val allowedHosts: List<String> = BuildConfig.ALLOWED_HOSTS
        .split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    private val startUri: Uri = Uri.parse(BuildConfig.START_URL)

    /** Schemes handed to other apps (dialer, mail, WhatsApp, maps, Play Store). */
    private val externalSchemes = setOf("tel", "mailto", "sms", "smsto", "whatsapp", "geo", "market")

    fun isInternal(uri: Uri?): Boolean {
        if (uri == null) return false
        if (!"https".equals(uri.scheme, ignoreCase = true)) return false
        if (!uri.userInfo.isNullOrEmpty()) return false // block https://evil@host tricks
        val host = uri.host?.lowercase() ?: return false
        return allowedHosts.any { host == it || host.endsWith(".$it") }
    }

    fun isInternal(url: String?): Boolean =
        url != null && url.length <= 2048 && runCatching { isInternal(Uri.parse(url)) }.getOrDefault(false)

    fun isExternalScheme(uri: Uri): Boolean = uri.scheme?.lowercase() in externalSchemes

    /** Builds an absolute URL on the start site from a validated path like "/register". */
    fun resolvePath(path: String): String =
        "${startUri.scheme}://${startUri.encodedAuthority}$path"

    data class NavItem(val label: String, val url: String, val icon: String)

    /** NAV_ITEMS is validated at build time; parse defensively anyway. */
    val navItems: List<NavItem> = BuildConfig.NAV_ITEMS
        .split(';').map { it.trim() }.filter { it.isNotEmpty() }
        .mapNotNull { item ->
            val p = item.split('|').map { it.trim() }
            if (p.size != 3 || !p[1].startsWith("/")) null
            else NavItem(p[0], resolvePath(p[1]), p[2]).takeIf { isInternal(it.url) }
        }
        .take(5)
}
