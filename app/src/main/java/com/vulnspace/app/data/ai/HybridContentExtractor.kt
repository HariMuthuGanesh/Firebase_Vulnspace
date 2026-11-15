package com.vulnspace.app.data.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.InferenceSource
import com.google.firebase.ai.OnDeviceConfig
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.PublicPreviewAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.util.concurrent.TimeUnit

data class CommunityContentExtraction(
    val title: String,
    val description: String,
    val category: String,
    val organizer: String = "",
    val registrationDeadline: String = "",
    val startDate: String = "",
    val endDate: String = "",
    val mode: String = "",
    val location: String = "",
    val tags: String = "",
    val inferenceSource: String = "ON_DEVICE"
)

object HybridContentExtractor {
    private const val TAG = "HybridContentExtractor"
    private const val FALLBACK_CLOUD_MODEL = "gemini-3.8-flash"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Extracts structured cybersecurity community metadata using Firebase AI Logic.
     * Prefers on-device Gemini Nano execution via Android AICore, with cloud fallback.
     */
    @OptIn(PublicPreviewAPI::class)
    suspend fun extract(url: String): Result<CommunityContentExtraction> = withContext(Dispatchers.IO) {
        runCatching {
            // 1. Fetch raw page text cleanly
            val pageData = fetchPageText(url)
            val cleanSnippet = pageData.snippet.take(4000)

            // 2. Prepare structured prompt for VulnSpace community categories
            val prompt = buildTriagePrompt(url, pageData.fallbackTitle, cleanSnippet)

            // 3. Initialize Firebase AI Logic with OnDeviceConfig
            val ai = Firebase.ai(
                backend = GenerativeBackend.googleAI(),
                useLimitedUseAppCheckTokens = true
            )

            val model = ai.generativeModel(
                modelName = FALLBACK_CLOUD_MODEL,
                onDeviceConfig = OnDeviceConfig(
                    mode = InferenceMode.PREFER_ON_DEVICE,
                    maxOutputTokens = 512
                )
            )

            // 4. Generate content and inspect inference source
            var sourceLabel = "ON_DEVICE"
            val responseText: String = try {
                val response = model.generateContent(prompt)
                sourceLabel = if (response.inferenceSource == InferenceSource.ON_DEVICE) {
                    "ON_DEVICE"
                } else {
                    "IN_CLOUD"
                }
                Log.d(TAG, "Extraction succeeded using: $sourceLabel")
                response.text.orEmpty()
            } catch (e: Exception) {
                Log.w(TAG, "Firebase AI Logic on-device/cloud call failed, using heuristic fallback", e)
                ""
            }

            if (responseText.isNotBlank()) {
                parseAiJson(responseText, pageData.fallbackTitle, sourceLabel)
            } else {
                // Heuristic fallback if network or model fails completely
                CommunityContentExtraction(
                    title = pageData.fallbackTitle.ifBlank { "Cybersecurity Resource" },
                    description = pageData.fallbackDescription,
                    category = "OTHER_RESOURCE",
                    organizer = pageData.fallbackOrganizer,
                    inferenceSource = "FALLBACK"
                )
            }
        }
    }

    private fun buildTriagePrompt(url: String, rawTitle: String, textSnippet: String): String {
        return """
            You are a cybersecurity community triage assistant for VulnSpace.
            Analyze this webpage from URL: $url
            Page Title hint: $rawTitle
            
            Extract structured community metadata strictly as JSON without extra prose.
            Allowed categories (choose the single best fit):
            - CTF (Capture The Flag events or competitions)
            - HACKATHON (Cybersecurity or dev hackathons)
            - INTERNSHIP (Security internships, student jobs)
            - CONFERENCE (Security conferences, summits)
            - WORKSHOP (Hands-on training, bootcamps)
            - STUDY_MATERIAL (Cheatsheets, guides, roadmaps, books)
            - TOOL (Security tools, GitHub repos, exploit scripts, scanners)
            - WRITEUP (CTF challenge writeups, exploit analysis)
            - COURSE (Security courses, certifications)
            - DOCUMENTATION (Official protocol/API docs)
            - OTHER_RESOURCE (Other general security links)
            
            Return JSON in this exact structure:
            {
              "title": "Clean event or resource title",
              "description": "Concise 2-sentence summary",
              "category": "CATEGORY_FROM_ALLOWED_LIST",
              "organizer": "Hosting entity, club, or company",
              "registrationDeadline": "YYYY-MM-DDTHH:MM:SSZ if event deadline mentioned, else empty string",
              "startDate": "YYYY-MM-DDTHH:MM:SSZ if event start date mentioned, else empty string",
              "endDate": "YYYY-MM-DDTHH:MM:SSZ if event end date mentioned, else empty string",
              "mode": "ONLINE or OFFLINE or empty string",
              "location": "City or venue, or Online",
              "tags": "Comma-separated 2 to 5 security tags (e.g. CTF, Pwn, ReverseEngineering, Web)"
            }
            
            Content:
            $textSnippet
        """.trimIndent()
    }

    private fun parseAiJson(rawJson: String, defaultTitle: String, source: String): CommunityContentExtraction {
        val cleanedJson = rawJson
            .replace("```json", "")
            .replace("```", "")
            .trim()

        return try {
            val jsonElement = jsonParser.parseToJsonElement(cleanedJson).jsonObject
            fun str(key: String): String = jsonElement[key]?.jsonPrimitive?.content?.trim().orEmpty()

            val validCategories = setOf(
                "CTF", "HACKATHON", "INTERNSHIP", "CONFERENCE", "WORKSHOP",
                "STUDY_MATERIAL", "TOOL", "WRITEUP", "COURSE", "DOCUMENTATION", "OTHER_RESOURCE"
            )
            val cat = str("category").uppercase().replace(' ', '_')
            val finalCategory = if (cat in validCategories) cat else "OTHER_RESOURCE"

            CommunityContentExtraction(
                title = str("title").ifBlank { defaultTitle.ifBlank { "Cybersecurity Update" } },
                description = str("description"),
                category = finalCategory,
                organizer = str("organizer"),
                registrationDeadline = str("registrationDeadline"),
                startDate = str("startDate"),
                endDate = str("endDate"),
                mode = str("mode").uppercase(),
                location = str("location"),
                tags = str("tags"),
                inferenceSource = source
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse AI JSON response: $cleanedJson", e)
            CommunityContentExtraction(
                title = defaultTitle.ifBlank { "Shared Link" },
                description = "",
                category = "OTHER_RESOURCE",
                inferenceSource = source
            )
        }
    }

    private data class ScrapedPage(
        val fallbackTitle: String,
        val fallbackDescription: String,
        val fallbackOrganizer: String,
        val snippet: String
    )

    private fun fetchPageText(url: String): ScrapedPage {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Android; VulnSpace/1.0; Mobile)")
            .build()

        return httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return@use ScrapedPage("", "", "", "")
            }
            val html = response.body?.string().orEmpty()
            val doc = Jsoup.parse(html, url)
            
            // Remove non-content elements to optimize token usage
            doc.select("script, style, nav, footer, header, svg, noscript, form").remove()

            val title = doc.title().ifBlank {
                doc.select("meta[property=og:title], meta[name=twitter:title]").attr("content")
            }
            val desc = doc.select("meta[property=og:description], meta[name=description]").attr("content")
            val siteName = doc.select("meta[property=og:site_name]").attr("content")
            val bodyText = doc.body()?.text().orEmpty()

            ScrapedPage(
                fallbackTitle = title.trim(),
                fallbackDescription = desc.trim(),
                fallbackOrganizer = siteName.trim(),
                snippet = "$title\n$desc\n$bodyText"
            )
        }
    }
}

