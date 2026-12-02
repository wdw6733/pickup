package com.ww.pickup

import android.net.Uri

/** Helpers that keep personal data out of the exported diagnostics text. */
object Diagnostics {
    private val PHONE = Regex("(?<!\\d)1\\d{6}(\\d{4})(?!\\d)")
    private val TOKENISH = Regex("(?i)(token|cookie|sid|session|ticket|sign|csrf|_m_h5_tk)([\"'=:\\s]+)[^\"'&\\s,}]+")

    /** Origin + path; query parameter names only (values may carry tokens). */
    fun cleanUrl(url: String?): String {
        if (url.isNullOrEmpty()) return ""
        return try {
            val u = Uri.parse(url)
            val keys = u.queryParameterNames.joinToString(",")
            val frag = u.fragment?.take(40)?.let { " #$it" } ?: ""
            "${u.scheme}://${u.host}${u.path ?: ""}" + (if (keys.isNotEmpty()) " ?$keys" else "") + frag
        } catch (e: Exception) { "" }
    }

    fun mask(text: String): String =
        TOKENISH.replace(PHONE.replace(text) { "*******" + it.groupValues[1] }) { it.groupValues[1] + it.groupValues[2] + "[removed]" }
}
