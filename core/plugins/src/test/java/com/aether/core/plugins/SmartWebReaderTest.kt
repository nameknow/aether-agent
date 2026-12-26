package com.aether.core.plugins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartWebReaderTest {

    private val plugin = SmartWebReaderPlugin()

    @Test
    fun `strips scripts, ad blocks, and ad links while preserving manga rankings`() {
        val sampleHtml = """
            <html>
              <head>
                <title>MangaTR - En Popüler Mangalar</title>
                <script>alert('popup');</script>
              </head>
              <body>
                <div class="ad-banner">Reklam Tıkla Kazan</div>
                <a href="https://doubleclick.net/click">Bedava Bonus</a>
                <ol>
                  <li><a href="https://mangatr.example/one-piece">1. One Piece (9.6)</a></li>
                  <li><a href="https://mangatr.example/solo-leveling">2. Solo Leveling (9.4)</a></li>
                </ol>
              </body>
            </html>
        """.trimIndent()

        val result = plugin.parseHtml("https://mangatr.example/populer", sampleHtml)

        assertEquals("MangaTR - En Popüler Mangalar", result.title)
        assertFalse(result.cleanText.contains("alert"))
        assertFalse(result.cleanText.contains("Reklam Tıkla"))
        assertEquals(2, result.links.size)
        assertTrue(result.links[0].title.contains("One Piece"))
        assertTrue(result.links[1].title.contains("Solo Leveling"))
    }

    @Test
    fun `matches manga and web intents`() {
        assertTrue(plugin.canHandle("Manga sitesinde en popüler mangayı bul", ""))
        assertFalse(plugin.canHandle("Wi-Fi ayarını kapat", "com.android.settings"))
    }
}
