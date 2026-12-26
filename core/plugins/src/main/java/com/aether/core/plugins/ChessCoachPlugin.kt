package com.aether.core.plugins

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

enum class BoardSide {
    WHITE,
    BLACK
}

data class BoardBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

data class MoveArrowCoords(
    val uciMove: String,
    val fromX: Float,
    val fromY: Float,
    val toX: Float,
    val toY: Float
)

data class EngineMoveResult(
    val bestMoveUci: String,
    val evaluationLabel: String,
    val depth: Int = 0
)

/**
 * Deterministic square-to-pixel geometry mapper for any 8x8 chess board on screen.
 * Properly handles both White-at-bottom and Black-at-bottom perspectives.
 */
object ChessBoardMapper {

    fun mapUciToPixels(
        uciMove: String,
        board: BoardBounds,
        perspective: BoardSide
    ): MoveArrowCoords? {
        val clean = uciMove.trim().lowercase()
        if (clean.length < 4) return null
        val from = squareCenter(clean.substring(0, 2), board, perspective) ?: return null
        val to = squareCenter(clean.substring(2, 4), board, perspective) ?: return null
        return MoveArrowCoords(
            uciMove = clean,
            fromX = from.first,
            fromY = from.second,
            toX = to.first,
            toY = to.second
        )
    }

    fun squareCenter(
        square: String,
        board: BoardBounds,
        perspective: BoardSide
    ): Pair<Float, Float>? {
        if (square.length != 2) return null
        val file = square[0] - 'a' // 0..7 (a..h)
        val rank = square[1] - '1' // 0..7 (1..8)
        if (file !in 0..7 || rank !in 0..7) return null

        val col = if (perspective == BoardSide.WHITE) file else 7 - file
        val row = if (perspective == BoardSide.WHITE) 7 - rank else rank

        val squareW = (board.right - board.left) / 8f
        val squareH = (board.bottom - board.top) / 8f
        val cx = board.left + (col + 0.5f) * squareW
        val cy = board.top + (row + 0.5f) * squareH
        return cx to cy
    }
}

/**
 * Standard UCI protocol bridge for a bundled Stockfish 19 ARM64 native binary (libstockfish.so).
 * Runs 100% locally with 0 LLM API tokens.
 */
class StockfishUciEngine(private val binaryPath: String) {

    fun isAvailable(): Boolean {
        val file = File(binaryPath)
        return file.exists() && file.canExecute()
    }

    suspend fun findBestMove(fen: String, moveTimeMs: Int = 250): EngineMoveResult? =
        withContext(Dispatchers.IO) {
            if (!isAvailable()) return@withContext null
            val process = ProcessBuilder(binaryPath).redirectErrorStream(true).start()
            try {
                val writer = BufferedWriter(OutputStreamWriter(process.outputStream))
                val reader = BufferedReader(InputStreamReader(process.inputStream))

                fun send(cmd: String) {
                    writer.write(cmd)
                    writer.newLine()
                    writer.flush()
                }

                send("uci")
                send("setoption name Threads value 2")
                send("setoption name Hash value 32")
                send("isready")
                send("position fen $fen")
                send("go movetime ${moveTimeMs.coerceIn(50, 3000)}")

                val lines = ArrayList<String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    lines.add(line)
                    if (line.startsWith("bestmove ")) break
                }
                send("quit")
                parseUciOutput(lines)
            } finally {
                process.destroy()
            }
        }

    companion object {
        fun parseUciOutput(lines: List<String>): EngineMoveResult? {
            var lastScore = "0.0"
            var lastDepth = 0
            var bestMove: String? = null

            for (line in lines) {
                if (line.startsWith("info ")) {
                    val tokens = line.split(" ")
                    val depthIdx = tokens.indexOf("depth")
                    if (depthIdx >= 0 && depthIdx + 1 < tokens.size) {
                        lastDepth = tokens[depthIdx + 1].toIntOrNull() ?: lastDepth
                    }
                    val scoreIdx = tokens.indexOf("score")
                    if (scoreIdx >= 0 && scoreIdx + 2 < tokens.size) {
                        val type = tokens[scoreIdx + 1]
                        val rawVal = tokens[scoreIdx + 2].toIntOrNull()
                        if (rawVal != null) {
                            lastScore = when (type) {
                                "cp" -> {
                                    val pawns = rawVal / 100.0
                                    if (pawns >= 0) "+%.1f".format(pawns) else "%.1f".format(pawns)
                                }
                                "mate" -> "Mat $rawVal"
                                else -> lastScore
                            }
                        }
                    }
                } else if (line.startsWith("bestmove ")) {
                    bestMove = line.split(" ").getOrNull(1)?.takeIf { it != "(none)" }
                }
            }
            return bestMove?.let { EngineMoveResult(it, lastScore, lastDepth) }
        }
    }
}

/**
 * 0-Token Chess Coach & Autoplay Plugin for Chess.com and Lichess.
 */
class ChessCoachPlugin : LocalPlugin {
    override val id: String = "chess_coach_stockfish"
    override val displayName: String = "Satranç Koçu (Stockfish 19 • 0 Token)"

    private val chessPackages = setOf(
        "com.chess",
        "org.lichess.mobileapp",
        "com.chess.clock"
    )

    override fun canHandle(userIntent: String, foregroundPackage: String): Boolean {
        val lower = userIntent.lowercase()
        return foregroundPackage in chessPackages ||
            lower.contains("satranç") ||
            lower.contains("chess") ||
            lower.contains("stockfish")
    }
}
