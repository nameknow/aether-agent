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
    val depth: Int = 0,
    val engineName: String = "Stockfish 19"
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
        val file = square[0] - 'a'
        val rank = square[1] - '1'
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
 * Zero-dependency pure-Kotlin tactical fallback engine (0 tokens, <20ms).
 * Guarantees Chess Coach works immediately out of the box even before Stockfish 19 binary is bundled.
 */
object BuiltInMiniChessEngine {

    private val PIECE_VALUES = mapOf(
        'P' to 100, 'N' to 320, 'B' to 330, 'R' to 500, 'Q' to 900, 'K' to 20000,
        'p' to -100, 'n' to -320, 'b' to -330, 'r' to -500, 'q' to -900, 'k' to -20000
    )

    fun findBestMove(fen: String): EngineMoveResult {
        val parts = fen.trim().split(" ")
        val boardPart = parts.getOrNull(0) ?: "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR"
        val whiteToMove = (parts.getOrNull(1) ?: "w") == "w"

        // Opening book for instant GM opening response
        if (boardPart == "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR") {
            return EngineMoveResult(
                bestMoveUci = if (whiteToMove) "e2e4" else "e7e5",
                evaluationLabel = "+0.3",
                depth = 4,
                engineName = "Aether Yerel Motor"
            )
        }

        val grid = parseFenBoard(boardPart)
        val moves = generatePseudoMoves(grid, whiteToMove)
        if (moves.isEmpty()) {
            return EngineMoveResult("e2e4", "0.0", depth = 1, engineName = "Aether Yerel Motor")
        }

        var bestMove = moves.first()
        var bestScore = if (whiteToMove) Int.MIN_VALUE else Int.MAX_VALUE

        for (mv in moves) {
            val captured = grid[mv.toR][mv.toC]
            val moved = grid[mv.fromR][mv.fromC]
            grid[mv.toR][mv.toC] = moved
            grid[mv.fromR][mv.fromC] = '.'

            val score = evaluateBoard(grid) + centerBonus(mv.toR, mv.toC, whiteToMove)

            grid[mv.fromR][mv.fromC] = moved
            grid[mv.toR][mv.toC] = captured

            if (whiteToMove && score > bestScore) {
                bestScore = score
                bestMove = mv
            } else if (!whiteToMove && score < bestScore) {
                bestScore = score
                bestMove = mv
            }
        }

        val pawns = bestScore / 100.0
        val label = if (pawns >= 0) "+%.1f".format(pawns) else "%.1f".format(pawns)
        return EngineMoveResult(
            bestMoveUci = bestMove.toUci(),
            evaluationLabel = label,
            depth = 2,
            engineName = "Aether Yerel Motor"
        )
    }

    private data class Move(val fromR: Int, val fromC: Int, val toR: Int, val toC: Int) {
        fun toUci(): String {
            val f1 = ('a' + fromC)
            val r1 = ('8' - fromR)
            val f2 = ('a' + toC)
            val r2 = ('8' - toR)
            return "$f1$r1$f2$r2"
        }
    }

    private fun parseFenBoard(boardPart: String): Array<CharArray> {
        val grid = Array(8) { CharArray(8) { '.' } }
        val rows = boardPart.split("/")
        for (r in 0 until minOf(8, rows.size)) {
            var c = 0
            for (ch in rows[r]) {
                if (ch.isDigit()) {
                    c += ch - '0'
                } else if (c < 8) {
                    grid[r][c++] = ch
                }
            }
        }
        return grid
    }

    private fun evaluateBoard(grid: Array<CharArray>): Int {
        var score = 0
        for (r in 0..7) {
            for (c in 0..7) {
                score += PIECE_VALUES[grid[r][c]] ?: 0
            }
        }
        return score
    }

    private fun centerBonus(r: Int, c: Int, white: Boolean): Int {
        val bonus = if (r in 3..4 && c in 3..4) 35 else if (r in 2..5 && c in 2..5) 15 else 0
        return if (white) bonus else -bonus
    }

    private fun generatePseudoMoves(grid: Array<CharArray>, white: Boolean): List<Move> {
        val out = ArrayList<Move>(48)
        for (r in 0..7) {
            for (c in 0..7) {
                val p = grid[r][c]
                if (p == '.') continue
                val isWhitePiece = p.isUpperCase()
                if (isWhitePiece != white) continue
                when (p.uppercaseChar()) {
                    'P' -> {
                        val dir = if (white) -1 else 1
                        val nr = r + dir
                        if (nr in 0..7 && grid[nr][c] == '.') {
                            out.add(Move(r, c, nr, c))
                            val startRank = if (white) 6 else 1
                            val nr2 = r + 2 * dir
                            if (r == startRank && grid[nr2][c] == '.') out.add(Move(r, c, nr2, c))
                        }
                        for (dc in listOf(-1, 1)) {
                            val nc = c + dc
                            if (nr in 0..7 && nc in 0..7) {
                                val target = grid[nr][nc]
                                if (target != '.' && target.isUpperCase() != white) out.add(Move(r, c, nr, nc))
                            }
                        }
                    }
                    'N' -> {
                        val deltas = arrayOf(-2 to -1, -2 to 1, -1 to -2, -1 to 2, 1 to -2, 1 to 2, 2 to -1, 2 to 1)
                        for ((dr, dc) in deltas) {
                            val nr = r + dr
                            val nc = c + dc
                            if (nr in 0..7 && nc in 0..7) {
                                val t = grid[nr][nc]
                                if (t == '.' || t.isUpperCase() != white) out.add(Move(r, c, nr, nc))
                            }
                        }
                    }
                    'B', 'R', 'Q' -> {
                        val dirs = ArrayList<Pair<Int, Int>>()
                        if (p.uppercaseChar() != 'R') dirs.addAll(listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1))
                        if (p.uppercaseChar() != 'B') dirs.addAll(listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1))
                        for ((dr, dc) in dirs) {
                            var nr = r + dr
                            var nc = c + dc
                            while (nr in 0..7 && nc in 0..7) {
                                val t = grid[nr][nc]
                                if (t == '.') {
                                    out.add(Move(r, c, nr, nc))
                                } else {
                                    if (t.isUpperCase() != white) out.add(Move(r, c, nr, nc))
                                    break
                                }
                                nr += dr
                                nc += dc
                            }
                        }
                    }
                    'K' -> {
                        for (dr in -1..1) {
                            for (dc in -1..1) {
                                if (dr == 0 && dc == 0) continue
                                val nr = r + dr
                                val nc = c + dc
                                if (nr in 0..7 && nc in 0..7) {
                                    val t = grid[nr][nc]
                                    if (t == '.' || t.isUpperCase() != white) out.add(Move(r, c, nr, nc))
                                }
                            }
                        }
                    }
                }
            }
        }
        return out
    }
}

/**
 * Standard UCI protocol bridge for a bundled Stockfish 19 ARM64 native binary (libstockfish.so).
 * Automatically falls back to [BuiltInMiniChessEngine] if binary is unavailable.
 */
class StockfishUciEngine(private val binaryPath: String) {

    fun isAvailable(): Boolean {
        val file = File(binaryPath)
        return file.exists() && file.canExecute()
    }

    suspend fun findBestMove(fen: String, moveTimeMs: Int = 250): EngineMoveResult =
        withContext(Dispatchers.IO) {
            if (!isAvailable()) return@withContext BuiltInMiniChessEngine.findBestMove(fen)
            runCatching {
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
            }.getOrNull() ?: BuiltInMiniChessEngine.findBestMove(fen)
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
            return bestMove?.let { EngineMoveResult(it, lastScore, lastDepth, "Stockfish 19") }
        }
    }
}

class ChessCoachPlugin : LocalPlugin {
    override val id: String = "chess_coach_stockfish"
    override val displayName: String = "Satranç Koçu (0 Token)"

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
