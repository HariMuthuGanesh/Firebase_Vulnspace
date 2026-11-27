package com.vulnspace.app.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.time.Instant

enum class DateFieldType {
    START_DATE,
    END_DATE,
    REGISTRATION_DEADLINE
}

enum class EvidenceSourceType {
    PRIMARY_HTML_META,
    PRIMARY_JSON_LD,
    PRIMARY_EMBEDDED_STATE,
    PRIMARY_BODY_TEXT,
    HTB_PUBLIC_DETAIL_API,
    HTB_PUBLIC_LISTING_API,
    UNSTOP_PUBLIC_API
}

enum class DateConfidence {
    HIGH,
    MEDIUM,
    LOW,
    CONFLICTING
}

data class DateEvidence(
    val field: DateFieldType,
    val originalText: String,
    val normalizedIso: String?,
    val sourceUrl: String,
    val sourceType: EvidenceSourceType,
    val timezone: String? = null,
    val confidence: DateConfidence = DateConfidence.HIGH
)

data class SupplementaryRecovery(
    val title: String = "",
    val description: String = "",
    val organizer: String = "",
    val location: String = "",
    val isOnline: Boolean? = null,
    val eligibility: String = "",
    val eventPlatform: String = "",
    val registrationUrl: String? = null,
    val tags: List<String> = emptyList(),
    val summaryText: String = "",
    val sourceUrl: String,
    val sourceType: EvidenceSourceType,
    val dateEvidences: List<DateEvidence> = emptyList(),
    val hasConflicts: Boolean = false
)

internal fun extractTimezoneHint(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.endsWith("Z", ignoreCase = true)) return "UTC"
    Regex("([+-]\\d{2}:\\d{2})$").find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
    Regex("\\b(UTC|GMT|EST|EDT|CST|CDT|MST|MDT|PST|PDT|IST|JST|KST|CET|CEST|BST|AEST|AEDT|SGT)\\b", RegexOption.IGNORE_CASE)
        .find(trimmed)?.groupValues?.getOrNull(1)?.uppercase()?.let { return it }
    return null
}

internal object DeadlineTextExtractor {
    private val DEADLINE_LABEL_REGEX = Regex(
        "(?i)(?:registration\\s+deadline|last\\s+date\\s+to\\s+apply|application\\s+deadline|apply\\s+before|registration\\s+closes(?:\\s+on)?|last\\s+date\\s+for\\s+registration|submission\\s+deadline|\\bdeadline\\b)\\s*[:\\-–]?\\s*([^\\n\\r;|]{4,120})"
    )

    fun extractDeadlineSnippets(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        return DEADLINE_LABEL_REGEX.findAll(text)
            .map { it.value.trim().replace(Regex("\\s+"), " ") }
            .distinct()
            .take(5)
            .toList()
    }

    fun extractDeadlineEvidence(
        text: String,
        sourceUrl: String,
        sourceType: EvidenceSourceType
    ): List<DateEvidence> {
        if (text.isBlank()) return emptyList()
        val results = mutableListOf<DateEvidence>()
        for (match in DEADLINE_LABEL_REGEX.findAll(text)) {
            val rawValue = match.groupValues[1].trim().trimEnd('.', ',', ';')
            val normalized = EventDateNormalizer.normalize(rawValue)
            if (normalized != null) {
                results += DateEvidence(
                    field = DateFieldType.REGISTRATION_DEADLINE,
                    originalText = rawValue,
                    normalizedIso = normalized,
                    sourceUrl = sourceUrl,
                    sourceType = sourceType,
                    timezone = extractTimezoneHint(rawValue),
                    confidence = DateConfidence.MEDIUM
                )
            }
        }
        return results.distinctBy { it.normalizedIso ?: it.originalText }
    }
}

internal object EmbeddedStateExtractor {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val INTERESTING_KEYS = setOf(
        "title", "name", "eventname", "description", "summary",
        "startdate", "start_date", "starts_at", "start_regn_dt", "starttime", "start_time",
        "enddate", "end_date", "ends_at", "end_regn_dt", "endtime", "end_time",
        "registrationdeadline", "registration_deadline", "applicationdeadline", "application_deadline",
        "deadline", "lastdatetoapply", "last_date_to_apply", "applybefore", "apply_before",
        "organizer", "org_name", "organisation", "organization", "host",
        "location", "venue", "region", "isonline", "is_online", "mode",
        "eligibility", "platform", "eventplatform", "registrationurl", "registration_url", "regn_url"
    )

    private val WINDOW_STATE_REGEX = Regex(
        "(?:window\\.__[A-Z0-9_]+__|__NEXT_DATA__|__INITIAL_STATE__|__PRELOADED_STATE__)\\s*=\\s*(\\{.*?\\})\\s*(?:;|</script>|$)",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )

    data class EmbeddedDataResult(
        val summaryLines: List<String>,
        val dateEvidences: List<DateEvidence>
    )

    fun extract(doc: Document, sourceUrl: String): EmbeddedDataResult {
        val lines = mutableListOf<String>()
        val evidences = mutableListOf<DateEvidence>()

        for (script in doc.select("script")) {
            val id = script.id()
            val type = script.attr("type").lowercase()
            val data = script.data().trim()
            if (data.isBlank() || data.length > 150_000) continue
            if (type == "application/ld+json") continue // Handled separately in Layer 1

            if (id == "__NEXT_DATA__" || id == "__NUXT_DATA__" || type == "application/json") {
                parseJsonState(data, sourceUrl, lines, evidences)
                continue
            }

            for (match in WINDOW_STATE_REGEX.findAll(data)) {
                val jsonText = match.groupValues[1]
                parseJsonState(jsonText, sourceUrl, lines, evidences)
            }

            if (data.contains("startDate", ignoreCase = true) ||
                data.contains("start_date", ignoreCase = true) ||
                data.contains("end_regn_dt", ignoreCase = true) ||
                data.contains("registrationDeadline", ignoreCase = true) ||
                data.contains("registration_deadline", ignoreCase = true)
            ) {
                val firstBrace = data.indexOf('{')
                val lastBrace = data.lastIndexOf('}')
                if (firstBrace != -1 && lastBrace > firstBrace && lastBrace - firstBrace <= 80_000) {
                    parseJsonState(data.substring(firstBrace, lastBrace + 1), sourceUrl, lines, evidences)
                }
            }
        }

        return EmbeddedDataResult(
            summaryLines = lines.distinct().take(25),
            dateEvidences = evidences.distinctBy { "${it.field}:${it.normalizedIso ?: it.originalText}" }
        )
    }

    private fun parseJsonState(
        rawJson: String,
        sourceUrl: String,
        lines: MutableList<String>,
        evidences: MutableList<DateEvidence>
    ) {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return
        walkJson(root, sourceUrl, lines, evidences, depth = 0)
    }

    private fun walkJson(
        element: JsonElement,
        sourceUrl: String,
        lines: MutableList<String>,
        evidences: MutableList<DateEvidence>,
        depth: Int
    ) {
        if (depth > 8 || lines.size >= 40) return
        when (element) {
            is JsonObject -> {
                for ((k, v) in element) {
                    val normKey = k.lowercase()
                    if (v is JsonPrimitive && v.isString) {
                        val value = v.content.trim()
                        if (value.isNotBlank() && value.length <= 400 && normKey in INTERESTING_KEYS) {
                            lines += "$k: $value"
                            val field = mapKeyToDateField(normKey)
                            if (field != null) {
                                val normalized = EventDateNormalizer.normalize(value)
                                if (normalized != null) {
                                    evidences += DateEvidence(
                                        field = field,
                                        originalText = value,
                                        normalizedIso = normalized,
                                        sourceUrl = sourceUrl,
                                        sourceType = EvidenceSourceType.PRIMARY_EMBEDDED_STATE,
                                        timezone = extractTimezoneHint(value),
                                        confidence = DateConfidence.MEDIUM
                                    )
                                }
                            }
                        }
                    } else if (v is JsonObject || v is JsonArray) {
                        walkJson(v, sourceUrl, lines, evidences, depth + 1)
                    }
                }
            }
            is JsonArray -> {
                for (item in element.take(20)) {
                    walkJson(item, sourceUrl, lines, evidences, depth + 1)
                }
            }
            else -> Unit
        }
    }

    private fun mapKeyToDateField(normKey: String): DateFieldType? = when (normKey) {
        "startdate", "start_date", "starts_at", "starttime", "start_time" -> DateFieldType.START_DATE
        "enddate", "end_date", "ends_at", "endtime", "end_time" -> DateFieldType.END_DATE
        "end_regn_dt", "registrationdeadline", "registration_deadline",
        "applicationdeadline", "application_deadline", "deadline",
        "lastdatetoapply", "last_date_to_apply", "applybefore", "apply_before" -> DateFieldType.REGISTRATION_DEADLINE
        else -> null
    }
}

internal object HtbEventRecovery {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val TRAILING_ID_REGEX = Regex("-(\\d+)$")

    data class HtbTarget(val slug: String?, val eventId: Int?)

    fun isHtbUrl(url: HttpUrl): Boolean = url.host.equals("ctf.hackthebox.com", ignoreCase = true)

    fun parseTarget(url: HttpUrl): HtbTarget {
        val segments = url.pathSegments.filter { it.isNotBlank() }
        // Supported public URLs: /event/details/<slug>, /event/<id>, /ctf/<id>
        return when {
            segments.size >= 3 && segments[0] == "event" && segments[1] == "details" -> {
                val slug = segments[2]
                val id = TRAILING_ID_REGEX.find(slug)?.groupValues?.getOrNull(1)?.toIntOrNull()
                HtbTarget(slug = slug, eventId = id)
            }
            segments.size >= 2 && (segments[0] == "event" || segments[0] == "ctf") -> {
                val seg = segments[1]
                val id = seg.toIntOrNull() ?: TRAILING_ID_REGEX.find(seg)?.groupValues?.getOrNull(1)?.toIntOrNull()
                HtbTarget(slug = if (id == null) seg else null, eventId = id)
            }
            else -> HtbTarget(slug = null, eventId = null)
        }
    }

    suspend fun recover(
        url: HttpUrl,
        pageTitle: String,
        fetchJson: suspend (String) -> String?
    ): SupplementaryRecovery? {
        if (!isHtbUrl(url)) return null
        val target = parseTarget(url)
        val cleanPageTitle = cleanHtbTitle(pageTitle)

        // 1. Try individual public CTF details endpoint if slug is known
        if (!target.slug.isNullOrBlank()) {
            val detailUrl = "https://ctf.hackthebox.com/api/public/ctfs/details/${target.slug}"
            ExtractionLogger.log("SUPPLEMENTARY_SOURCE_ATTEMPT", "HTB_DETAIL url=$detailUrl")
            val detailBody = runCatching { fetchJson(detailUrl) }.getOrNull()
            if (!detailBody.isNullOrBlank()) {
                val parsed = parseHtbDetailJson(detailBody, detailUrl, target, cleanPageTitle)
                if (parsed != null) {
                    ExtractionLogger.log("SUPPLEMENTARY_SOURCE_RESULT", "HTB_DETAIL SUCCESS dates=${parsed.dateEvidences.size} title='${parsed.title.take(60)}'")
                    return parsed
                }
            }
            ExtractionLogger.log("SUPPLEMENTARY_SOURCE_RESULT", "HTB_DETAIL MISS_OR_NO_MATCH")
        }

        // 2. Fall back to HTB public CTFs listing (/api/public/ctfs has starts_at & ends_at)
        val listingUrl = "https://ctf.hackthebox.com/api/public/ctfs"
        ExtractionLogger.log("SUPPLEMENTARY_SOURCE_ATTEMPT", "HTB_LISTING url=$listingUrl")
        val listingBody = runCatching { fetchJson(listingUrl) }.getOrNull()
        if (!listingBody.isNullOrBlank()) {
            val parsed = parseHtbListingJson(listingBody, listingUrl, EvidenceSourceType.HTB_PUBLIC_LISTING_API, target, cleanPageTitle)
            if (parsed != null) {
                ExtractionLogger.log("SUPPLEMENTARY_SOURCE_RESULT", "HTB_LISTING SUCCESS dates=${parsed.dateEvidences.size} title='${parsed.title.take(60)}'")
                return parsed
            }
        }

        // 3. Fall back to HTB upcoming CTFs listing (/api/public/ctfs/upcoming has starts_at)
        val upcomingUrl = "https://ctf.hackthebox.com/api/public/ctfs/upcoming"
        ExtractionLogger.log("SUPPLEMENTARY_SOURCE_ATTEMPT", "HTB_UPCOMING url=$upcomingUrl")
        val upcomingBody = runCatching { fetchJson(upcomingUrl) }.getOrNull()
        if (!upcomingBody.isNullOrBlank()) {
            val parsed = parseHtbListingJson(upcomingBody, upcomingUrl, EvidenceSourceType.HTB_PUBLIC_LISTING_API, target, cleanPageTitle)
            if (parsed != null) {
                ExtractionLogger.log("SUPPLEMENTARY_SOURCE_RESULT", "HTB_UPCOMING SUCCESS dates=${parsed.dateEvidences.size} title='${parsed.title.take(60)}'")
                return parsed
            }
        }

        ExtractionLogger.log("SUPPLEMENTARY_SOURCE_RESULT", "HTB_RECOVERY EXHAUSTED_NO_MATCH")
        return null
    }

    internal fun cleanHtbTitle(rawTitle: String): String {
        return rawTitle
            .substringBefore(" | HTB")
            .substringBefore(" - HTB")
            .trim()
    }

    internal fun parseHtbDetailJson(
        rawJson: String,
        sourceUrl: String,
        target: HtbTarget,
        cleanPageTitle: String
    ): SupplementaryRecovery? {
        val obj = runCatching { json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val id = obj.int("id")
        val slug = obj.str("slug")
        val name = obj.str("name")
        if (!matchesTarget(id, slug, name, target, cleanPageTitle)) return null

        val rawStart = obj.str("startDate").ifBlank { obj.str("starts_at") }
        val rawEnd = obj.str("endDate").ifBlank { obj.str("ends_at") }
        val startIso = EventDateNormalizer.normalize(rawStart)
        val endIso = EventDateNormalizer.normalize(rawEnd)

        val dateEvidences = buildList {
            if (rawStart.isNotBlank()) {
                add(DateEvidence(DateFieldType.START_DATE, rawStart, startIso, sourceUrl, EvidenceSourceType.HTB_PUBLIC_DETAIL_API, extractTimezoneHint(rawStart) ?: "UTC", DateConfidence.HIGH))
            }
            if (rawEnd.isNotBlank()) {
                add(DateEvidence(DateFieldType.END_DATE, rawEnd, endIso, sourceUrl, EvidenceSourceType.HTB_PUBLIC_DETAIL_API, extractTimezoneHint(rawEnd) ?: "UTC", DateConfidence.HIGH))
            }
        }

        val org = obj.str("org_name")
        val format = obj.str("format")
        val location = obj.str("location")
        val isOnline = when {
            location.equals("Online", ignoreCase = true) -> true
            location.contains("in-person", ignoreCase = true) -> false
            else -> null
        }
        val descHtml = obj.str("description")
        val description = if (descHtml.isNotBlank()) Jsoup.parse(descHtml).text().trim() else ""
        val status = obj.str("status")
        val maxTeamSize = obj.int("maxTeamSize") ?: obj.int("team_size")

        val summary = buildString {
            appendLine("Supplementary HTB Event Details ($sourceUrl):")
            if (name.isNotBlank()) appendLine("Event Name: $name")
            if (org.isNotBlank()) appendLine("Organizer: $org")
            if (format.isNotBlank()) appendLine("Format: $format")
            if (status.isNotBlank()) appendLine("Status: $status")
            if (location.isNotBlank()) appendLine("Location: $location")
            if (maxTeamSize != null && maxTeamSize > 0) appendLine("Max team size: $maxTeamSize")
            if (rawStart.isNotBlank()) appendLine("Event Start Date: $rawStart")
            if (rawEnd.isNotBlank()) appendLine("Event End Date: $rawEnd")
            if (description.isNotBlank()) appendLine("Description: ${description.take(1500)}")
        }.trim()

        return SupplementaryRecovery(
            title = name,
            description = description,
            organizer = org,
            location = location,
            isOnline = isOnline,
            eventPlatform = "Hack The Box CTF",
            tags = listOfNotNull("ctf", format.lowercase().takeIf { it.isNotBlank() }),
            summaryText = summary,
            sourceUrl = sourceUrl,
            sourceType = EvidenceSourceType.HTB_PUBLIC_DETAIL_API,
            dateEvidences = dateEvidences
        )
    }

    internal fun parseHtbListingJson(
        rawJson: String,
        sourceUrl: String,
        sourceType: EvidenceSourceType,
        target: HtbTarget,
        cleanPageTitle: String
    ): SupplementaryRecovery? {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return null
        val items: List<JsonObject> = when (root) {
            is JsonArray -> root.mapNotNull { it as? JsonObject }
            is JsonObject -> (root["data"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            else -> emptyList()
        }
        if (items.isEmpty()) return null

        val matches = items.filter { item ->
            matchesTarget(
                item.int("id"),
                item.str("slug"),
                item.str("name"),
                target,
                cleanPageTitle
            )
        }
        if (matches.isEmpty()) return null

        // Check for conflicting dates across multiple matches (e.g. duplicate event titles with no ID)
        val distinctDatePairs = matches.map {
            EventDateNormalizer.normalize(it.str("starts_at").ifBlank { it.str("startDate") }) to
                EventDateNormalizer.normalize(it.str("ends_at").ifBlank { it.str("endDate") })
        }.distinct()
        val hasConflicts = distinctDatePairs.size > 1

        val matched = matches.first()
        val name = matched.str("name")
        val rawStart = matched.str("starts_at").ifBlank { matched.str("startDate") }
        val rawEnd = matched.str("ends_at").ifBlank { matched.str("endDate") }
        val startIso = if (!hasConflicts) EventDateNormalizer.normalize(rawStart) else null
        val endIso = if (!hasConflicts) EventDateNormalizer.normalize(rawEnd) else null

        val dateEvidences = buildList {
            if (rawStart.isNotBlank()) {
                add(
                    DateEvidence(
                        field = DateFieldType.START_DATE,
                        originalText = rawStart,
                        normalizedIso = startIso,
                        sourceUrl = sourceUrl,
                        sourceType = sourceType,
                        timezone = extractTimezoneHint(rawStart) ?: "UTC",
                        confidence = if (hasConflicts) DateConfidence.CONFLICTING else DateConfidence.HIGH
                    )
                )
            }
            if (rawEnd.isNotBlank()) {
                add(
                    DateEvidence(
                        field = DateFieldType.END_DATE,
                        originalText = rawEnd,
                        normalizedIso = endIso,
                        sourceUrl = sourceUrl,
                        sourceType = sourceType,
                        timezone = extractTimezoneHint(rawEnd) ?: "UTC",
                        confidence = if (hasConflicts) DateConfidence.CONFLICTING else DateConfidence.HIGH
                    )
                )
            }
        }

        val org = matched.str("org_name")
        val format = matched.str("format")
        val status = matched.str("status")
        val summary = buildString {
            appendLine("Supplementary HTB Public Listing Match ($sourceUrl):")
            if (name.isNotBlank()) appendLine("Event Name: $name")
            if (org.isNotBlank()) appendLine("Organizer: $org")
            if (format.isNotBlank()) appendLine("Format: $format")
            if (status.isNotBlank()) appendLine("Status: $status")
            if (hasConflicts) {
                appendLine("Date Conflict Warning: Multiple listing entries matched '$name' with differing dates; do not guess.")
            } else {
                if (rawStart.isNotBlank()) appendLine("Event Start Date: $rawStart")
                if (rawEnd.isNotBlank()) appendLine("Event End Date: $rawEnd")
            }
        }.trim()

        return SupplementaryRecovery(
            title = name,
            organizer = org,
            eventPlatform = "Hack The Box CTF",
            tags = listOfNotNull("ctf", format.lowercase().takeIf { it.isNotBlank() }),
            summaryText = summary,
            sourceUrl = sourceUrl,
            sourceType = sourceType,
            dateEvidences = dateEvidences,
            hasConflicts = hasConflicts
        )
    }

    internal fun matchesTarget(
        candidateId: Int?,
        candidateSlug: String?,
        candidateName: String?,
        target: HtbTarget,
        cleanPageTitle: String
    ): Boolean {
        if (target.eventId != null && candidateId != null) {
            return candidateId == target.eventId
        }
        if (!target.slug.isNullOrBlank() && !candidateSlug.isNullOrBlank()) {
            return candidateSlug.equals(target.slug, ignoreCase = true)
        }
        if (cleanPageTitle.isNotBlank() && !candidateName.isNullOrBlank()) {
            return normalizeTitleForMatch(candidateName) == normalizeTitleForMatch(cleanPageTitle)
        }
        return false
    }

    private fun normalizeTitleForMatch(s: String): String =
        s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
}

internal object UnstopEventRecovery {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val TRAILING_ID_REGEX = Regex("-(\\d+)$")

    fun isUnstopUrl(url: HttpUrl): Boolean =
        url.host.equals("unstop.com", ignoreCase = true) || url.host.endsWith(".unstop.com", ignoreCase = true)

    fun extractOpportunityId(url: HttpUrl): String? {
        val lastSegment = url.pathSegments.lastOrNull { it.isNotBlank() } ?: return null
        return TRAILING_ID_REGEX.find(lastSegment)?.groupValues?.getOrNull(1)
            ?: lastSegment.takeIf { it.all(Char::isDigit) }
    }

    suspend fun recover(
        url: HttpUrl,
        fetchJson: suspend (String) -> String?
    ): SupplementaryRecovery? {
        if (!isUnstopUrl(url)) return null
        val id = extractOpportunityId(url) ?: return null
        val apiUrl = "https://unstop.com/api/public/competition/$id"
        ExtractionLogger.log("SUPPLEMENTARY_SOURCE_ATTEMPT", "UNSTOP_API url=$apiUrl")
        val rawBody = runCatching { fetchJson(apiUrl) }.getOrNull()
        if (rawBody.isNullOrBlank()) {
            ExtractionLogger.log("SUPPLEMENTARY_SOURCE_RESULT", "UNSTOP_API EMPTY_OR_FAILED")
            return null
        }
        val parsed = parseCompetitionJson(rawBody, apiUrl)
        if (parsed != null) {
            ExtractionLogger.log("SUPPLEMENTARY_SOURCE_RESULT", "UNSTOP_API SUCCESS dates=${parsed.dateEvidences.size} title='${parsed.title.take(60)}'")
        } else {
            ExtractionLogger.log("SUPPLEMENTARY_SOURCE_RESULT", "UNSTOP_API UNPARSEABLE")
        }
        return parsed
    }

    internal fun parseCompetitionJson(rawJson: String, sourceUrl: String): SupplementaryRecovery? {
        val root = runCatching { json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val comp = ((root["data"] as? JsonObject)?.get("competition") as? JsonObject) ?: root
        val title = comp.str("title").ifBlank { comp.str("display_title") }
        if (title.isBlank()) return null

        val rawStart = comp.str("start_date")
        val rawEnd = comp.str("end_date")
        val startIso = EventDateNormalizer.normalize(rawStart)
        val endIso = EventDateNormalizer.normalize(rawEnd)

        val regnReq = comp["regnRequirements"] as? JsonObject
        val showDeadline = regnReq?.int("show_deadline")
        val rawRegnEnd = if (showDeadline == 0) "" else regnReq?.str("end_regn_dt").orEmpty()
        val rawRegnFallback = comp.str("registration_deadline").ifBlank { comp.str("regn_close") }

        val detailsHtml = comp.str("details")
        val cleanDetails = if (detailsHtml.isNotBlank()) Jsoup.parse(detailsHtml).text().trim() else ""

        // Extract registration deadline strictly from registration fields or explicit deadline labels (never start/end event duration)
        val deadlineCandidate = rawRegnEnd.ifBlank { rawRegnFallback }
        val textDeadlines = DeadlineTextExtractor.extractDeadlineEvidence(cleanDetails, sourceUrl, EvidenceSourceType.UNSTOP_PUBLIC_API)
        val deadlineEvidence: DateEvidence? = when {
            deadlineCandidate.isNotBlank() -> {
                val iso = EventDateNormalizer.normalize(deadlineCandidate)
                DateEvidence(
                    field = DateFieldType.REGISTRATION_DEADLINE,
                    originalText = deadlineCandidate,
                    normalizedIso = iso,
                    sourceUrl = sourceUrl,
                    sourceType = EvidenceSourceType.UNSTOP_PUBLIC_API,
                    timezone = extractTimezoneHint(deadlineCandidate),
                    confidence = DateConfidence.HIGH
                )
            }
            textDeadlines.size == 1 -> textDeadlines.first()
            textDeadlines.size > 1 -> {
                val distinctIsos = textDeadlines.mapNotNull { it.normalizedIso }.distinct()
                if (distinctIsos.size == 1) textDeadlines.first()
                else DateEvidence(
                    field = DateFieldType.REGISTRATION_DEADLINE,
                    originalText = textDeadlines.joinToString(" | ") { it.originalText },
                    normalizedIso = null,
                    sourceUrl = sourceUrl,
                    sourceType = EvidenceSourceType.UNSTOP_PUBLIC_API,
                    timezone = null,
                    confidence = DateConfidence.CONFLICTING
                )
            }
            else -> null
        }

        val dateEvidences = buildList {
            if (rawStart.isNotBlank()) {
                add(DateEvidence(DateFieldType.START_DATE, rawStart, startIso, sourceUrl, EvidenceSourceType.UNSTOP_PUBLIC_API, extractTimezoneHint(rawStart), DateConfidence.HIGH))
            }
            if (rawEnd.isNotBlank()) {
                add(DateEvidence(DateFieldType.END_DATE, rawEnd, endIso, sourceUrl, EvidenceSourceType.UNSTOP_PUBLIC_API, extractTimezoneHint(rawEnd), DateConfidence.HIGH))
            }
            if (deadlineEvidence != null) {
                add(deadlineEvidence)
            }
        }

        val org = (comp["organisation"] as? JsonObject)?.str("name").orEmpty()
        val region = comp.str("region")
        val isOnline = when {
            region.equals("online", ignoreCase = true) -> true
            region.equals("offline", ignoreCase = true) -> false
            else -> null
        }
        val location = comp.str("location").ifBlank { if (isOnline == true) "Online" else "" }
        val eligibilityFilters = (comp["filters"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.filter { it.str("type").equals("eligible", ignoreCase = true) }
            ?.mapNotNull { it.str("name").takeIf(String::isNotBlank) }
            .orEmpty()
        val eligibility = eligibilityFilters.distinct().joinToString(", ")
        val regUrl = comp.str("regn_url").ifBlank { comp.str("seo_url") }.takeIf { it.startsWith("https://") }
        val oppType = comp.str("type")

        val summary = buildString {
            appendLine("Supplementary Unstop Event Data ($sourceUrl):")
            appendLine("Event Title: $title")
            if (oppType.isNotBlank()) appendLine("Opportunity Type: $oppType")
            if (org.isNotBlank()) appendLine("Organizer: $org")
            if (region.isNotBlank()) appendLine("Region/Mode: $region")
            if (location.isNotBlank()) appendLine("Location: $location")
            if (eligibility.isNotBlank()) appendLine("Eligibility: $eligibility")
            if (rawStart.isNotBlank()) appendLine("Event Start Date: $rawStart")
            if (rawEnd.isNotBlank()) appendLine("Event End Date: $rawEnd")
            if (deadlineEvidence != null && deadlineEvidence.confidence != DateConfidence.CONFLICTING) {
                appendLine("Registration Deadline: ${deadlineEvidence.originalText}")
            } else if (deadlineEvidence?.confidence == DateConfidence.CONFLICTING) {
                appendLine("Registration Deadline Conflict: ${deadlineEvidence.originalText}")
            }
            if (regUrl != null) appendLine("Registration URL: $regUrl")
            if (cleanDetails.isNotBlank()) appendLine("Details: ${cleanDetails.take(2500)}")
        }.trim()

        return SupplementaryRecovery(
            title = title,
            description = cleanDetails,
            organizer = org,
            location = location,
            isOnline = isOnline,
            eligibility = eligibility,
            eventPlatform = "Unstop",
            registrationUrl = regUrl,
            summaryText = summary,
            sourceUrl = sourceUrl,
            sourceType = EvidenceSourceType.UNSTOP_PUBLIC_API,
            dateEvidences = dateEvidences,
            hasConflicts = deadlineEvidence?.confidence == DateConfidence.CONFLICTING
        )
    }
}

private fun JsonObject.str(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull

internal fun validateDateOrder(startIso: String?, endIso: String?): Boolean {
    if (startIso == null || endIso == null) return true
    return runCatching { Instant.parse(endIso) >= Instant.parse(startIso) }.getOrDefault(false)
}
