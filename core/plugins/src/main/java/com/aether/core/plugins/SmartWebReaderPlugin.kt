package com.aether.core.plugins

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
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
    val links: List<WebLinkItem>,
    val usedSearchFallback: Boolean = false
)

/**
 * Tier-0 Smart Web & Manga Reader Plugin (0 screen clicks, 0 ad popups).
 * Fast-capped HTML fetch (180KB max, 6-8s timeouts) + automatic DuckDuckGo
 * site-scoped fallback when a site blocks direct scraping (e.g. Cloudflare 403).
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

    suspend fun readUrlOrSearch(
        queryOrUrl: String,
        siteScopeUrl: String = "",
        maxChars: Int = 2600
    ): WebReadResult = withContext(Dispatchers.IO) {
        val normalized = normalizeTargetUrl(queryOrUrl)
        if (normalized != null) {
            val (code, html) = fetchHtmlWithCode(normalized)
            if (code in 200..299 && html.length > 200 && !isCloudflareChallenge(html)) {
                return@withContext parseHtml(sourceUrl = normalized, html = html, maxChars = maxChars)
            }
            // Cloudflare/403 fallback: DuckDuckGo site-scoped search
            val host = runCatching { URI(normalized).host.orEmpty() }.getOrDefault("")
            val fallbackQuery = if (host.isNotBlank()) "site:$host popüler en çok okunan" else queryOrUrl
            val ddgUrl = "https://html.duckduckgo.com/html/?q=${URLEncoder.encode(fallbackQuery, "UTF-8")}"
            val (_, ddgHtml) = fetchHtmlWithCode(ddgUrl)
            return@withContext parseHtml(
                sourceUrl = ddgUrl,
                html = ddgHtml,
                maxChars = maxChars,
                usedSearchFallback = true
            )
        }

        val hostPrefix = runCatching {
            val h = URI(normalizeTargetUrl(siteScopeUrl) ?: "").host.orEmpty()
            if (h.isNotBlank()) "site:$h " else ""
        }.getOrDefault("")

        val fullQuery = "$hostPrefix$queryOrUrl".trim()
        val ddgUrl = "https://html.duckduckgo.com/html/?q=${URLEncoder.encode(fullQuery, "UTF-8")}"
        val (_, ddgHtml) = fetchHtmlWithCode(ddgUrl)
        parseHtml(sourceUrl = ddgUrl, html = ddgHtml, maxChars = maxChars)
    }

    fun parseHtml(
        sourceUrl: String,
        html: String,
        maxChars: Int = 2600,
        usedSearchFallback: Boolean = false
    ): WebReadResult {
        val title = TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.let(::decodeEntities)?.trim().orEmpty()
        val baseUri = runCatching { URI(sourceUrl) }.getOrNull()

        val cleanedHtml = html
            .replace(SCRIPT_STYLE_REGEX, " ")
            .replace(COMMENT_REGEX, " ")
            .replace(AD_BLOCK_REGEX, " ")

        val links = ArrayList<WebLinkItem>()
        val seenUrls = HashSet<String>()
        for (match in LINK_REGEX.findAll(cleanedHtml)) {
            if (links.size >= 25) break
            val rawHref = match.groupValues[1].trim()
            val label = decodeEntities(match.groupValues[2].replace(TAG_REGEX, " "))
                .replace(WHITESPACE_REGEX, " ")
                .trim()
            if (label.length < 3 || rawHref.startsWith("#") || rawHref.startsWith("javascript:")) continue
            val resolvedHref = resolveHref(baseUri, rawHref)
            if (isAdUrl(resolvedHref)) continue
            if (seenUrls.add(resolvedHref)) {
                links.add(WebLinkItem(title = label.take(80), url = resolvedHref))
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
            links = links,
            usedSearchFallback = usedSearchFallback
        )
    }

    private fun resolveHref(baseUri: URI?, href: String): String {
        if (href.contains("uddg=")) {
            val encoded = href.substringAfter("uddg=").substringBefore("&")
            val decoded = runCatching { java.net.URLDecoder.decode(encoded, "UTF-8") }.getOrNull()
            if (!decoded.isNullOrBlank()) return decoded
        }
        if (href.startsWith("http://") || href.startsWith("https://")) return href
        if (href.startsWith("//")) return "https:$href"
        return runCatching { baseUri?.resolve(href)?.toString() ?: href }.getOrDefault(href)
    }

    private fun normalizeTargetUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.contains(" ")) return null
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        if (trimmed.contains(".") && !trimmed.startsWith(".")) return "https://$trimmed"
        return null
    }

    private fun isCloudflareChallenge(html: String): Boolean {
        val sample = html.take(2500).lowercase()
        return sample.contains("just a moment...") ||
            sample.contains("cf-browser-verification") ||
            sample.contains("attention required! | cloudflare")
    }

    private fun fetchHtmlWithCode(url: String): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6_000
            readTimeout = 8_000
            instanceFollowRedirects = true
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
            )
            setRequestProperty("Accept-Language", "tr-TR,tr;q=0.9,en-US;q=0.8")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { br ->
                    val buffer = CharArray(8192)
                    val sb = StringBuilder()
                    var total = 0
                    while (total < MAX_HTML_CHARS) {
                        val read = br.read(buffer)
                        if (read <= 0) break
                        sb.append(buffer, 0, read)
                        total += read
                    }
                    sb.toString()
                }
            }.orEmpty()
            code to text
        } catch (_: Exception) {
            0 to ""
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
        private const val MAX_HTML_CHARS = 180_000
        private val TITLE_REGEX = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val SCRIPT_STYLE_REGEX = Regex("<(script|style|noscript|svg|iframe)[^>]*>.*?</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val COMMENT_REGEX = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
        private val AD_BLOCK_REGEX = Regex("<div[^>]*(ad-banner|sponsored|popup-ad)[^>]*>.*?</div>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val LINK_REGEX = Regex("<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val TAG_REGEX = Regex("<[^>]+>")
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}
