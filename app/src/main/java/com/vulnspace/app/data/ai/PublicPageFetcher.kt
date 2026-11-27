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

class PageFetchException(
    val blocked: Boolean = false,
    val httpStatus: Int? = null,
    customMessage: String? = null
) : IOException(
    customMessage ?: when {
        blocked -> "Use a public HTTPS page without credentials or a custom port."
        httpStatus == 403 -> "Access to this webpage was blocked (HTTP 403). Add details manually."
        httpStatus == 429 -> "Rate limited by this webpage (HTTP 429). Retry shortly or add details manually."
        else -> "Could not read this page. Retry or add details manually."
    }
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

enum class ExtractionQuality {
    FULL_CONTENT,
    PARTIAL,
    METADATA_ONLY,
    FAILED
}

data class PageText(
    val title: String,
    val description: String,
    val organizer: String,
    val text: String,
    val quality: ExtractionQuality = ExtractionQuality.FULL_CONTENT,
    val structuredData: String = "",
    val metaDates: String = "",
    val registrationLink: String? = null,
    val embeddedData: String = "",
    val supplementaryText: String = "",
    val supplementarySourceUrl: String? = null,
    val recoveredDates: List<DateEvidence> = emptyList(),
    val hasConflictingDates: Boolean = false,
    val recoveredOrganizer: String = "",
    val recoveredLocation: String = "",
    val recoveredIsOnline: Boolean? = null,
    val recoveredEligibility: String = "",
    val recoveredPlatform: String = "",
    val recoveredTags: List<String> = emptyList(),
    val resolvedUrl: String = ""
)
fun interface PageFetcher { suspend fun fetch(url: String): PageText }

class PublicPageFetcher(
    private val supplementaryJsonFetcher: (suspend (String) -> String?)? = null
) : PageFetcher {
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

    override suspend fun fetch(url: String): PageText {
        val primary = fetchUsing(url, ::request)
        val parsedUrl = runCatching { PublicPagePolicy.url(primary.resolvedUrl.ifBlank { url }) }.getOrNull() ?: return primary
        ExtractionLogger.log(
            "FETCH_CONTENT_RECOVERY",
            "PrimaryQuality=${primary.quality}, TextLength=${primary.text.length}, EmbeddedLen=${primary.embeddedData.length}, PrimaryDates=${primary.recoveredDates.size}"
        )
        return applySupplementaryRecovery(parsedUrl, primary)
    }

    internal suspend fun applySupplementaryRecovery(targetUrl: HttpUrl, primary: PageText): PageText {
        val hasPrimaryStart = primary.recoveredDates.any { it.field == DateFieldType.START_DATE && it.normalizedIso != null }
        val hasPrimaryEnd = primary.recoveredDates.any { it.field == DateFieldType.END_DATE && it.normalizedIso != null }
        val hasPrimaryDeadline = primary.recoveredDates.any { it.field == DateFieldType.REGISTRATION_DEADLINE && it.normalizedIso != null }

        val jsonFetcher: suspend (String) -> String? = supplementaryJsonFetcher ?: ::fetchPublicJson
        val recovery = when {
            HtbEventRecovery.isHtbUrl(targetUrl) && (!hasPrimaryStart || !hasPrimaryEnd || primary.quality == ExtractionQuality.METADATA_ONLY) ->
                HtbEventRecovery.recover(targetUrl, primary.title, jsonFetcher)
            UnstopEventRecovery.isUnstopUrl(targetUrl) && (!hasPrimaryStart || !hasPrimaryEnd || !hasPrimaryDeadline || primary.quality == ExtractionQuality.METADATA_ONLY) ->
                UnstopEventRecovery.recover(targetUrl, jsonFetcher)
            else -> null
        } ?: return primary

        return mergeSupplementary(primary, recovery, targetUrl.toString())
    }

    internal suspend fun fetchPublicJson(rawUrl: String): String? = withTimeoutOrNull(8_000) {
        var target = PublicPagePolicy.url(rawUrl)
        repeat(3) { hop ->
            val result = requestJson(target)
            if (result.redirect != null) {
                if (hop == 2) return@withTimeoutOrNull null
                target = PublicPagePolicy.url(target.resolve(result.redirect)?.toString() ?: return@withTimeoutOrNull null)
            } else {
                return@withTimeoutOrNull result.html.takeIf { it.isNotBlank() }
            }
        }
        null
    }

    private suspend fun requestJson(url: HttpUrl): PageResponse = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(
            Request.Builder().url(url)
                .header("Accept", "application/json,text/plain")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36 VulnSpace/1.0")
                .build()
        )
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                ExtractionLogger.logError("SUPPLEMENTARY_HTTP", e)
                if (continuation.isActive) continuation.resume(PageResponse())
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = readSupplementaryJsonResponse(response)
                    if (continuation.isActive) continuation.resume(result)
                } catch (e: Exception) {
                    ExtractionLogger.logError("SUPPLEMENTARY_HTTP", e)
                    if (continuation.isActive) continuation.resume(PageResponse())
                }
            }
        })
    }

    internal suspend fun fetchUsing(url: String, request: suspend (HttpUrl) -> PageResponse): PageText = withTimeoutOrNull(10_000) {
        var target = PublicPagePolicy.url(url)
        repeat(4) { hop ->
            val result = request(target)
            if (result.redirect != null) {
                ExtractionLogger.log("FETCH_REDIRECT", "Hop=${hop + 1}, Host=${target.host}")
                if (hop == 3) {
                    ExtractionLogger.log("FETCH_STATUS", "FAILED - Too many redirects on host=${target.host}")
                    throw PageFetchException()
                }
                target = PublicPagePolicy.url(target.resolve(result.redirect)?.toString() ?: throw PageFetchException(true))
            } else {
                ExtractionLogger.log("FETCH_STATUS", "SUCCESS - Host=${target.host}, HtmlLength=${result.html.length}")
                return@withTimeoutOrNull pageText(result.html, target.toString())
            }
        }
        throw PageFetchException()
    } ?: run {
        ExtractionLogger.log("FETCH_STATUS", "FAILED - Fetch timeout after 10000ms")
        throw PageFetchException()
    }

    internal data class PageResponse(val redirect: String? = null, val html: String = "")
    private suspend fun request(url: HttpUrl): PageResponse = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).header("Accept", "text/html,application/xhtml+xml")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36 VulnSpace/1.0").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                ExtractionLogger.logError("FETCH_HTTP", e)
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = readResponse(response)
                    if (continuation.isActive) continuation.resume(result)
                } catch (e: Exception) {
                    ExtractionLogger.logError("FETCH_HTTP", e)
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        })
    }

    companion object {
        internal fun readResponse(response: Response): PageResponse = response.use {
            val type = it.body?.contentType()
            val mime = type?.let { t -> "${t.type}/${t.subtype}" }
            ExtractionLogger.log("FETCH_HTTP", "Status=${it.code}, ContentType=$mime, Host=${it.request.url.host}")
            if (it.code in listOf(301, 302, 303, 307, 308)) {
                PageResponse(redirect = it.header("Location") ?: throw PageFetchException())
            } else {
                val body = it.body ?: throw PageFetchException()
                if (!it.isSuccessful || mime !in listOf("text/html", "application/xhtml+xml")) {
                    ExtractionLogger.log("FETCH_HTTP", "REJECTED - Status=${it.code}, ContentType=$mime")
                    throw PageFetchException(httpStatus = if (!it.isSuccessful) it.code else null)
                }
                val source = body.source()
                source.request(512_001)
                val size = source.buffer.size
                ExtractionLogger.log("FETCH_CONTENT_LENGTH", "Bytes=$size")
                if (size > 512_000) {
                    ExtractionLogger.log("FETCH_CONTENT_LENGTH", "REJECTED - Exceeded 512000 bytes ($size)")
                    throw PageFetchException()
                }
                PageResponse(html = source.readString(type?.charset(Charsets.UTF_8) ?: Charsets.UTF_8))
            }
        }

        internal fun readSupplementaryJsonResponse(response: Response): PageResponse = response.use {
            val type = it.body?.contentType()
            val mime = type?.let { t -> "${t.type}/${t.subtype}" }
            ExtractionLogger.log("SUPPLEMENTARY_HTTP", "Status=${it.code}, ContentType=$mime, Host=${it.request.url.host}")
            if (it.code in listOf(301, 302, 303, 307, 308)) {
                PageResponse(redirect = it.header("Location"))
            } else {
                val body = it.body ?: return@use PageResponse()
                if (!it.isSuccessful || mime !in listOf("application/json", "text/plain")) {
                    return@use PageResponse()
                }
                val source = body.source()
                source.request(512_001)
                if (source.buffer.size > 512_000) return@use PageResponse()
                PageResponse(html = source.readString(type?.charset(Charsets.UTF_8) ?: Charsets.UTF_8))
            }
        }

        internal fun mergeSupplementary(
            primary: PageText,
            recovery: SupplementaryRecovery,
            primaryUrl: String
        ): PageText {
            val combinedDates = (primary.recoveredDates + recovery.dateEvidences)
                .distinctBy { "${it.field}:${it.normalizedIso ?: it.originalText}:${it.sourceType}" }
            val startIsos = combinedDates.filter { it.field == DateFieldType.START_DATE }.mapNotNull { it.normalizedIso }.distinct()
            val endIsos = combinedDates.filter { it.field == DateFieldType.END_DATE }.mapNotNull { it.normalizedIso }.distinct()
            val deadlineIsos = combinedDates.filter { it.field == DateFieldType.REGISTRATION_DEADLINE }.mapNotNull { it.normalizedIso }.distinct()
            val hasConflicts = primary.hasConflictingDates || recovery.hasConflicts ||
                startIsos.size > 1 || endIsos.size > 1 || deadlineIsos.size > 1

            combinedDates.forEach { ev ->
                ExtractionLogger.log(
                    "DATE_EVIDENCE",
                    "Field=${ev.field}, Normalized=${ev.normalizedIso}, Tz=${ev.timezone}, Confidence=${ev.confidence}, Source=${ev.sourceType}"
                )
            }

            val mergedTitle = recovery.title.ifBlank { primary.title }
            val mergedDesc = if (recovery.description.length > primary.description.length) recovery.description.take(2000) else primary.description
            val mergedOrg = primary.organizer.ifBlank { recovery.organizer }
            val hasRecoveredDates = startIsos.isNotEmpty() || endIsos.isNotEmpty() || deadlineIsos.isNotEmpty()
            val upgradedQuality = when {
                recovery.summaryText.isNotBlank() && (hasRecoveredDates || recovery.description.length >= 150) ->
                    ExtractionQuality.FULL_CONTENT
                recovery.summaryText.isNotBlank() && primary.quality == ExtractionQuality.METADATA_ONLY ->
                    ExtractionQuality.PARTIAL
                else -> primary.quality
            }

            val combinedText = buildString {
                if (primary.text.isNotBlank()) appendLine(primary.text)
                if (recovery.summaryText.isNotBlank()) {
                    appendLine()
                    appendLine(recovery.summaryText)
                }
                if (!primary.text.contains("Source URL:")) appendLine("Source URL: $primaryUrl")
            }.trim().take(11_500)

            return primary.copy(
                title = mergedTitle.take(200),
                description = mergedDesc,
                organizer = mergedOrg.take(200),
                text = combinedText,
                quality = upgradedQuality,
                registrationLink = primary.registrationLink ?: recovery.registrationUrl,
                supplementaryText = recovery.summaryText,
                supplementarySourceUrl = recovery.sourceUrl,
                recoveredDates = combinedDates,
                hasConflictingDates = hasConflicts,
                recoveredOrganizer = recovery.organizer,
                recoveredLocation = recovery.location,
                recoveredIsOnline = recovery.isOnline,
                recoveredEligibility = recovery.eligibility,
                recoveredPlatform = recovery.eventPlatform,
                recoveredTags = recovery.tags
            )
        }

        private fun firstNonBlankMeta(doc: org.jsoup.nodes.Document, selector: String): String =
            doc.select(selector).firstOrNull { it.attr("content").isNotBlank() }?.attr("content").orEmpty()

        fun pageText(html: String, url: String): PageText {
            val doc = Jsoup.parse(html, url)
            val title = firstNonBlankMeta(doc, "meta[property=og:title],meta[name=twitter:title]")
                .ifBlank { doc.title() }
                .ifBlank { doc.select("h1").firstOrNull()?.text().orEmpty() }
                .take(200)
            val description = firstNonBlankMeta(doc, "meta[property=og:description],meta[name=description],meta[name=twitter:description],meta[name=abstract]")
                .take(2000)
            val organizer = firstNonBlankMeta(doc, "meta[property=og:site_name],meta[name=author],meta[name=publisher]")
                .ifBlank { doc.select("span.author, a.author, [class*=organizer], [class*=host]").firstOrNull { it.text().isNotBlank() }?.text().orEmpty() }
                .take(200)

            // Extract explicit metadata dates (OG event dates, article timestamps, schema meta)
            val metaStart = firstNonBlankMeta(doc, "meta[property=event:start_time],meta[name=startDate],meta[itemprop=startDate]")
            val metaEnd = firstNonBlankMeta(doc, "meta[property=event:end_time],meta[name=endDate],meta[itemprop=endDate]")
            val metaPublished = firstNonBlankMeta(doc, "meta[property=article:published_time],meta[name=date],meta[name=publish-date]")
            val metaDates = listOf(
                "event:start_time" to metaStart,
                "event:end_time" to metaEnd,
                "published" to metaPublished
            ).filter { it.second.isNotBlank() }
             .joinToString("; ") { "${it.first}: ${it.second}" }

            val embeddedResult = EmbeddedStateExtractor.extract(doc, url)
            val embeddedText = embeddedResult.summaryLines.joinToString("\n").take(2500)

            val structured = doc.select("script[type=application/ld+json]").joinToString("\n") { it.data() }.take(3500)
            val domainTags = doc.select("a.topic-tag, .tag, a[rel=tag]").map { it.text().trim() }
                .filter { it.isNotBlank() }.distinct().take(8).joinToString(", ")

            // Extract candidate registration links
            val registrationLink = doc.select("a[href]").firstOrNull { link ->
                val txt = link.text()
                val href = link.attr("href")
                txt.contains(Regex("(?i)register|registration|sign up|apply|participate|join ctf")) ||
                href.contains(Regex("(?i)/register|/signup|/apply|forms\\.gle|docs\\.google\\.com/forms"))
            }?.attr("abs:href")?.takeIf { it.startsWith("https://") }

            // Extract microdata event fields
            val microdata = doc.select("[itemprop=startDate],[itemprop=endDate],[itemprop=name],[itemprop=organizer],[itemprop=location]").mapNotNull { el ->
                val prop = el.attr("itemprop")
                val content = el.attr("content").ifBlank { el.text() }.trim()
                if (content.isNotBlank()) "$prop: $content" else null
            }.distinct().take(10).joinToString("\n")

            // Extract structured table rows & key-value timeline pairs
            val tableKeyValues = doc.select("tr, dl").mapNotNull { container ->
                val th = container.select("th, dt").text().trim()
                val td = container.select("td, dd").text().trim()
                if (th.isNotBlank() && td.isNotBlank() && th.length < 50 && td.length < 200) {
                    "$th: $td"
                } else null
            }.filter { line ->
                line.contains(Regex("deadline|registration|starts?|ends?|begins?|concludes?|dates?|timeline|schedule|timezone|UTC|GMT|eligibility|venue|platform|prize|format|when|where|apply", RegexOption.IGNORE_CASE))
            }.distinct().take(15).joinToString("\n")

            // Extract event timeline elements
            val rawEventLines = doc.select("time,p,li,td,h1,h2,h3,div[class*='date'],div[class*='time'],div[class*='schedule'],div[class*='detail'],div[class*='timeline'],span[class*='date'],span[class*='time']").map { it.text() }
                .filter { it.contains(Regex("deadline|registration|starts?|ends?|dates?|timezone|UTC|GMT|schedule|begins?|concludes?|apply\\s+before|last\\s+date", RegexOption.IGNORE_CASE)) }
                .distinct().joinToString("\n").take(2500)

            val combinedEventEvidence = buildString {
                if (tableKeyValues.isNotBlank()) appendLine(tableKeyValues)
                if (rawEventLines.isNotBlank()) appendLine(rawEventLines)
                if (microdata.isNotBlank()) appendLine(microdata)
            }.trim().take(3000)

            doc.select("script,style,nav,footer,svg,noscript,form").remove()
            val primaryContainer = doc.selectFirst("main,article,#content,.content,[role=main]")
            val main = if (primaryContainer != null) {
                primaryContainer.text()
            } else {
                doc.body()?.text().orEmpty()
            }

            val deadlineSnippets = DeadlineTextExtractor.extractDeadlineSnippets("$description\n$combinedEventEvidence\n$main")
            val primaryDateEvidences = buildList {
                EventDateNormalizer.normalize(metaStart)?.let {
                    add(DateEvidence(DateFieldType.START_DATE, metaStart, it, url, EvidenceSourceType.PRIMARY_HTML_META, extractTimezoneHint(metaStart)))
                }
                EventDateNormalizer.normalize(metaEnd)?.let {
                    add(DateEvidence(DateFieldType.END_DATE, metaEnd, it, url, EvidenceSourceType.PRIMARY_HTML_META, extractTimezoneHint(metaEnd)))
                }
                addAll(embeddedResult.dateEvidences)
                addAll(DeadlineTextExtractor.extractDeadlineEvidence("$combinedEventEvidence\n$main", url, EvidenceSourceType.PRIMARY_BODY_TEXT))
            }.distinctBy { "${it.field}:${it.normalizedIso ?: it.originalText}" }

            val hasBodyContent = main.isNotBlank() || combinedEventEvidence.isNotBlank() || structured.isNotBlank() || metaDates.isNotBlank() || embeddedText.isNotBlank()
            val hasMetadata = title.isNotBlank() || description.isNotBlank()
            val quality = when {
                !hasBodyContent && !hasMetadata -> ExtractionQuality.FAILED
                !hasBodyContent && hasMetadata -> ExtractionQuality.METADATA_ONLY
                main.length < 200 && combinedEventEvidence.isBlank() && structured.isBlank() && embeddedText.isBlank() -> ExtractionQuality.PARTIAL
                else -> ExtractionQuality.FULL_CONTENT
            }

            val textContent = if (quality == ExtractionQuality.FAILED) {
                ""
            } else {
                buildString {
                    if (title.isNotBlank()) appendLine(title)
                    if (description.isNotBlank()) appendLine(description)
                    if (organizer.isNotBlank()) appendLine("Publisher or author: $organizer")
                    if (domainTags.isNotBlank()) appendLine("Tags: $domainTags")
                    if (metaDates.isNotBlank()) appendLine("Metadata dates: $metaDates")
                    if (registrationLink != null) appendLine("Registration URL: $registrationLink")
                    if (structured.isNotBlank()) appendLine(structured)
                    if (embeddedText.isNotBlank()) appendLine("Embedded page data:\n$embeddedText")
                    if (combinedEventEvidence.isNotBlank()) appendLine(combinedEventEvidence)
                    if (deadlineSnippets.isNotEmpty()) appendLine("Deadline clues:\n${deadlineSnippets.joinToString("\n")}")
                    if (main.isNotBlank()) appendLine(main.take(4000))
                    appendLine("Source URL: $url")
                }.trim()
            }
            return PageText(
                title = title,
                description = description,
                organizer = organizer,
                text = textContent,
                quality = quality,
                structuredData = structured,
                metaDates = metaDates,
                registrationLink = registrationLink,
                embeddedData = embeddedText,
                recoveredDates = primaryDateEvidences,
                resolvedUrl = url
            )
        }
    }
}
