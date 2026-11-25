package com.vulnspace.app.data.ai

import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import org.jsoup.Jsoup

class PageFetchException(val blocked: Boolean = false) : IOException(
    if (blocked) "Use a public HTTPS page without credentials or a custom port."
    else "Could not read this page. Retry or add details manually."
)

object PublicPagePolicy {
    fun url(raw: String): HttpUrl {
        val url = raw.toHttpUrlOrNull() ?: throw PageFetchException(true)
        val host = url.host
        if (raw.length > 2048 || url.scheme != "https" || url.port != 443 ||
            url.username.isNotEmpty() || url.password.isNotEmpty() ||
            host.endsWith('.') || !host.contains('.') && !host.contains(':') ||
            listOf("localhost", "local", "internal", "home", "test", "invalid").any { host == it || host.endsWith(".$it") }) {
            throw PageFetchException(true)
        }
        // Literal addresses do not require DNS and must be checked at input time too.
        if ((host.contains(':') || host.all { it.isDigit() || it == '.' }) &&
            !publicAddress(InetAddress.getByName(host))) throw PageFetchException(true)
        return url.newBuilder().fragment(null).build()
    }

    fun publicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val b = address.address.map { it.toInt() and 255 }
        if (b.size == 4) {
            val a = b[0]; val c = b[1]
            return !(a == 0 || a == 10 || a == 127 || a >= 224 ||
                a == 100 && c in 64..127 || a == 169 && c == 254 ||
                a == 172 && c in 16..31 || a == 192 && (c == 168 || c == 0 || c == 2) ||
                a == 192 && c == 88 && b[2] == 99 ||
                a == 198 && (c in 18..19 || c == 51 && b[2] == 100) ||
                a == 203 && c == 0 && b[2] == 113)
        }
        // Only global IPv6 unicast; exclude protocol assignments, documentation and 6to4.
        return b.size == 16 && b[0] in 0x20..0x3f &&
            !(b[0] == 0x20 && b[1] == 0x01 && (b[2] < 2 || b[2] == 0x0d && b[3] == 0xb8)) &&
            !(b[0] == 0x20 && b[1] == 0x02) && !(b[0] == 0x3f && b[1] == 0xff)
    }
}

data class PageText(val title: String, val description: String, val organizer: String, val text: String)
fun interface PageFetcher { suspend fun fetch(url: String): PageText }

class PublicPageFetcher : PageFetcher {
    private val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val addresses = Dns.SYSTEM.lookup(hostname)
                if (addresses.isEmpty() || addresses.any { !PublicPagePolicy.publicAddress(it) }) throw PageFetchException(true)
                return addresses // OkHttp connects to these validated addresses; no second lookup.
            }
        })
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(9, TimeUnit.SECONDS).build()

    override suspend fun fetch(url: String): PageText = fetchUsing(url, ::request)

    internal suspend fun fetchUsing(url: String, request: suspend (HttpUrl) -> PageResponse): PageText = withTimeoutOrNull(10_000) {
        var target = PublicPagePolicy.url(url)
        repeat(4) { hop ->
            val result = request(target)
            if (result.redirect != null) {
                if (hop == 3) throw PageFetchException()
                target = PublicPagePolicy.url(target.resolve(result.redirect)?.toString() ?: throw PageFetchException(true))
            } else {
                return@withTimeoutOrNull pageText(result.html, target.toString())
            }
        }
        throw PageFetchException()
    } ?: throw PageFetchException()

    internal data class PageResponse(val redirect: String? = null, val html: String = "")
    private suspend fun request(url: HttpUrl): PageResponse = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).header("Accept", "text/html,application/xhtml+xml")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36 VulnSpace/1.0").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = readResponse(response)
                    if (continuation.isActive) continuation.resume(result)
                } catch (e: Exception) { if (continuation.isActive) continuation.resumeWithException(e) }
            }
        })
    }

    companion object {
        internal fun readResponse(response: Response): PageResponse = response.use {
        if (it.code in listOf(301, 302, 303, 307, 308)) {
            PageResponse(redirect = it.header("Location") ?: throw PageFetchException())
        } else {
            val body = it.body ?: throw PageFetchException()
            val type = body.contentType()
            if (!it.isSuccessful || type?.let { t -> "${t.type}/${t.subtype}" } !in
                listOf("text/html", "application/xhtml+xml")) throw PageFetchException()
            val source = body.source()
            source.request(512_001)
            if (source.buffer.size > 512_000) throw PageFetchException()
            PageResponse(html = source.readString(type?.charset(Charsets.UTF_8) ?: Charsets.UTF_8))
        }
                    }

        fun pageText(html: String, url: String): PageText {
            val doc = Jsoup.parse(html, url)
            val title = doc.select("meta[property=og:title],meta[name=twitter:title]").attr("content")
                .ifBlank { doc.title() }
                .ifBlank { doc.select("h1").firstOrNull()?.text().orEmpty() }
                .take(200)
            val description = doc.select("meta[property=og:description],meta[name=description],meta[name=twitter:description]")
                .attr("content")
                .ifBlank { doc.select("meta[name=abstract]").attr("content") }
                .take(2000)
            val organizer = doc.select("meta[property=og:site_name],meta[name=author]").attr("content")
                .ifBlank { doc.select("span.author, a.author").firstOrNull()?.text().orEmpty() }
                .take(200)
            val structured = doc.select("script[type=application/ld+json]").joinToString("\n") { it.data() }.take(3500)
            val domainTags = doc.select("a.topic-tag, .tag, a[rel=tag]").map { it.text().trim() }
                .filter { it.isNotBlank() }.distinct().take(8).joinToString(", ")
            doc.select("script,style,nav,footer,header,svg,noscript,form").remove()
            val eventLines = doc.select("time,p,li,td,h1,h2,h3").map { it.text() }
                .filter { it.contains(Regex("deadline|registration|starts?|ends?|dates?|timezone|UTC|GMT|schedule", RegexOption.IGNORE_CASE)) }
                .distinct().joinToString("\n").take(2500)
            val main = doc.selectFirst("main,article")?.text() ?: doc.body()?.text().orEmpty()
            val textContent = buildString {
                appendLine(title)
                if (description.isNotBlank()) appendLine(description)
                if (organizer.isNotBlank()) appendLine("Publisher or author: $organizer")
                if (domainTags.isNotBlank()) appendLine("Tags: $domainTags")
                if (structured.isNotBlank()) appendLine(structured)
                if (eventLines.isNotBlank()) appendLine(eventLines)
                appendLine(main.take(4000))
            }
            return PageText(title, description, organizer, textContent.trim())
        }
    }
}
