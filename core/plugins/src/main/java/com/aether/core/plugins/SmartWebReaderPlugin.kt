package com.aether.core.plugins

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class WebLinkItem(
    val title: String,
    val url: String
)

data class WebReadResult(
    val sourceUrl: String,
    val title: String,
    val cleanText: String,
    val links: List<WebLinkItem>
)

/**
 * Tier-0 Smart Web & Manga Reader Plugin (0 screen clicks, 0 ad popups).
 * Strips scripts, styles, ad blocks, and returns clean text + ranked links
 * so the agent never hallucinates or clicks ads on manga/news sites.
 */
class SmartWebReaderPlugin : LocalPlugin {

    override val id: String = "smart_web_reader"
    override val displayName: String = "Akıllı Web & Manga Okuyucu"

    private val webIntentKeywords = listOf(
        "manga", "site", "web", "popüler", "en çok okunan", "araştır",
        "haber", "sıralama", "liste", "http://", "https://", ".com", ".net", ".org"
    )

    override fun canHandle(userIntent: String, foregroundPackage: String): Boolean {
        val lower = userIntent.lowercase()
        return webIntentKeywords.any { lower.contains(it) }
    }

    suspend fun readUrlOrSearch(queryOrUrl: String, maxChars: Int = 3200): WebReadResult =
        withContext(Dispatchers.IO) {
            val targetUrl = if (queryOrUrl.startsWith("http://") || queryOrUrl.startsWith("https://")) {
                queryOrUrl
            } else {
                val encoded = URLEncoder.encode(queryOrUrl, "UTF-8")
                "https://html.duckduckgo.com/html/?q=$encoded"
            }
            val html = fetchHtml(targetUrl)
            parseHtml(sourceUrl = targetUrl, html = html, maxChars = maxChars)
        }

    fun parseHtml(sourceUrl: String, html: String, maxChars: Int = 3200): WebReadResult {
        val title = TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.let(::decodeEntities)?.trim().orEmpty()

        val cleanedHtml = html
            .replace(SCRIPT_STYLE_REGEX, " ")
            .replace(COMMENT_REGEX, " ")
            .replace(AD_BLOCK_REGEX, " ")

        val links = ArrayList<WebLinkItem>()
        val seenUrls = HashSet<String>()
        for (match in LINK_REGEX.findAll(cleanedHtml)) {
            if (links.size >= 25) break
            val href = match.groupValues[1].trim()
            val label = decodeEntities(match.groupValues[2].replace(TAG_REGEX, " "))
                .replace(WHITESPACE_REGEX, " ")
                .trim()
            if (label.length < 3 || href.startsWith("#") || href.startsWith("javascript:")) continue
            if (isAdUrl(href)) continue
            if (seenUrls.add(href)) {
                links.add(WebLinkItem(title = label.take(80), url = href))
            }
        }

        val plainText = decodeEntities(cleanedHtml.replace(TAG_REGEX, " "))
            .replace(WHITESPACE_REGEX, " ")
            .trim()
            .take(maxChars)

        return WebReadResult(
            sourceUrl = sourceUrl,
            title = title,
            cleanText = plainText,
            links = links
        )
    }

    private fun fetchHtml(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
            )
            setRequestProperty("Accept-Language", "tr-TR,tr;q=0.9,en-US;q=0.8")
        }
        return try {
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { br -> br.readText() }
            }.orEmpty()
        } finally {
            conn.disconnect()
        }
    }

    private fun isAdUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("doubleclick") ||
            lower.contains("googlesyndication") ||
            lower.contains("adservice") ||
            lower.contains("popads") ||
            lower.contains("betting")
    }

    private fun decodeEntities(input: String): String = input
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")

    companion object {
        private val TITLE_REGEX = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val SCRIPT_STYLE_REGEX = Regex("<(script|style|noscript|svg|iframe)[^>]*>.*?</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val COMMENT_REGEX = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
        private val AD_BLOCK_REGEX = Regex("<div[^>]*(ad-banner|sponsored|popup-ad)[^>]*>.*?</div>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val LINK_REGEX = Regex("<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val TAG_REGEX = Regex("<[^>]+>")
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}
