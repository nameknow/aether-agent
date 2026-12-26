package com.aether.core.plugins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChessCoachPluginTest {

    @Test
    fun `maps White and Black perspectives accurately`() {
        val board = BoardBounds(left = 0, top = 400, right = 800, bottom = 1200)

        val whiteE2E4 = ChessBoardMapper.mapUciToPixels("e2e4", board, BoardSide.WHITE)
        assertNotNull(whiteE2E4)
        // e-file = col 4 -> 4.5 * 100 = 450; rank 2 = row 6 -> 400 + 6.5 * 100 = 1050
        assertEquals(450f, whiteE2E4!!.fromX, 0.1f)
        assertEquals(1050f, whiteE2E4.fromY, 0.1f)
        assertEquals(850f, whiteE2E4.toY, 0.1f)

        val blackE7E5 = ChessBoardMapper.mapUciToPixels("e7e5", board, BoardSide.BLACK)
        assertNotNull(blackE7E5)
        // Black perspective: e-file = 7-4 = col 3 -> 350; rank 7 = row 6 -> 1050
        assertEquals(350f, blackE7E5!!.fromX, 0.1f)
        assertEquals(1050f, blackE7E5.fromY, 0.1f)
        assertEquals(850f, blackE7E5.toY, 0.1f)
    }

    @Test
    fun `parses Stockfish UCI centipawn and mate outputs`() {
        val lines = listOf(
            "info depth 14 seldepth 20 score cp 45 nodes 120000 pv e2e4 e7e5",
            "info depth 16 seldepth 22 score mate 3 nodes 180000 pv d1h5 g7g6",
            "bestmove d1h5 ponder g7g6"
        )
        val parsed = StockfishUciEngine.parseUciOutput(lines)
        assertNotNull(parsed)
        assertEquals("d1h5", parsed!!.bestMoveUci)
        assertEquals("Mat 3", parsed.evaluationLabel)
        assertEquals(16, parsed.depth)
    }

    @Test
    fun `detects chess intents and apps`() {
        val plugin = ChessCoachPlugin()
        assertTrue(plugin.canHandle("En iyi hamleyi göster", "com.chess"))
        assertTrue(plugin.canHandle("Satranç koçunu aç", ""))
    }
}
