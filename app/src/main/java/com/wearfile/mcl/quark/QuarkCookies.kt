package com.wearfile.mcl.quark

import okhttp3.Cookie
import okhttp3.HttpUrl

internal class QuarkCookies(initial: List<Cookie> = emptyList()) {
    private val cookies = initial.toMutableList()
    @Synchronized fun accept(url: HttpUrl, responseCookies: List<Cookie>) {
        responseCookies.filter { it.domain == "quark.cn" || it.domain.endsWith(".quark.cn") }.forEach { value ->
            if (!(url.host == value.domain || url.host.endsWith(".${value.domain}"))) return@forEach
            cookies.removeAll { it.name == value.name && it.domain == value.domain && it.path == value.path }
            if (value.expiresAt > System.currentTimeMillis()) cookies += value
        }
    }
    @Synchronized fun header(url: HttpUrl): String = snapshot().filter { it.matches(url) }.joinToString("; ") { "${it.name}=${it.value}" }
    @Synchronized fun snapshot(): List<Cookie> {
        cookies.removeAll { it.expiresAt <= System.currentTimeMillis() }
        return cookies.toList()
    }
    fun authenticated(): Boolean = snapshot().any { it.name == "__pus" } && snapshot().any { it.name == "__puus" }
}
