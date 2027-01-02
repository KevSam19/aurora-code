package com.androidcode.app.termux

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/** One character cell of the terminal grid. Colors are ARGB, -1 = default. */
class TermCell(
    var cp: Int = ' '.code,
    var fg: Int = -1,
    var bg: Int = -1,
    var flags: Int = 0,
) {
    fun copyFrom(o: TermCell) {
        cp = o.cp; fg = o.fg; bg = o.bg; flags = o.flags
    }
    fun set(c: Int, f: Int, b: Int, fl: Int) {
        cp = c; fg = f; bg = b; flags = fl
    }
}

/**
 * A compact VT100/xterm-compatible screen buffer and escape-sequence parser.
 * It intentionally focuses on what interactive Linux programs need: cursor
 * addressing, erase/insert/delete, scroll regions, alternate screen, SGR
 * colors (16/256/truecolor), UTF-8 input and scrollback.
 */
class TerminalEmulator(rows: Int = 24, cols: Int = 80, private val maxHistory: Int = 2000) {
    private inner class Buffer(rows: Int, cols: Int) {
        var rows = rows
        var cols = cols
        var grid: Array<Array<TermCell>> = Array(rows) { blankRow(cols, -1) }
        var cx = 0
        var cy = 0
        var scrollTop = 0
        var scrollBottom = rows - 1
        var savedX = 0
        var savedY = 0
        var savedFg = -1
        var savedBg = -1
        var savedFlags = 0
        var pendingWrap = false

        fun resize(newRows: Int, newCols: Int) {
            if (newRows == rows && newCols == cols) return
            val ng = Array(newRows) { r ->
                if (r < rows) {
                    val old = grid[r]
                    Array(newCols) { c -> if (c < cols) old[c] else TermCell() }
                } else Array(newCols) { TermCell() }
            }
            grid = ng
            rows = newRows
            cols = newCols
            cx = cx.coerceIn(0, newCols - 1)
            cy = cy.coerceIn(0, newRows - 1)
            savedX = savedX.coerceIn(0, newCols - 1)
            savedY = savedY.coerceIn(0, newRows - 1)
            scrollTop = 0
            scrollBottom = newRows - 1
            pendingWrap = false
        }

        fun clearAll(bg: Int = -1) {
            for (r in 0 until rows) grid[r] = blankRow(cols, bg)
            cx = 0; cy = 0; pendingWrap = false
        }
    }

    private var rowsCount = rows.coerceAtLeast(2)
    private var colsCount = cols.coerceAtLeast(2)
    private val main = Buffer(rowsCount, colsCount)
    private val alt = Buffer(rowsCount, colsCount)
    private var buf: Buffer = main
    private var altActive = false
    private val history = ArrayDeque<Array<TermCell>>()

    // Modes and style
    var title by androidx.compose.runtime.mutableStateOf("")
        private set
    var cursorVisible = true
    var applicationCursorKeys = false
    var bracketedPaste = false
    var autoWrap = true
    var insertMode = false
    private var fg = -1
    private var bg = -1
    private var flags = 0
    private var lastPrinted = ' '.code

    // Parser
    private enum class PState { GROUND, ESC, ESC_CHARSET, CSI, OSC, OSC_ESC, STRING, STRING_ESC }
    private var state = PState.GROUND
    private val seq = StringBuilder()
    private val utf8 = ByteArray(4)
    private var utf8Len = 0

    var revision by mutableIntStateOf(0)
        private set
    var scrollOffset by mutableIntStateOf(0)
        private set

    var onResponse: ((String) -> Unit)? = null
    var onBell: (() -> Unit)? = null
    private var lastDataReceived = 0L

    val rows: Int get() = rowsCount
    val cols: Int get() = colsCount
    val cursorRow: Int get() = buf.cy
    val cursorCol: Int get() = buf.cx
    val onAltScreen: Boolean get() = altActive
    val historySize: Int get() = history.size

    fun currentStyleFg(): Int = fg
    fun currentStyleBg(): Int = bg

    private fun blankRow(cols: Int, bgColor: Int): Array<TermCell> = Array(cols) { TermCell(' '.code, -1, bgColor, 0) }

    private fun bump() {
        revision++
    }

    fun resize(newRows: Int, newCols: Int) {
        val r = newRows.coerceAtLeast(2)
        val c = newCols.coerceAtLeast(2)
        if (r == rowsCount && c == colsCount) return
        rowsCount = r
        colsCount = c
        main.resize(r, c)
        alt.resize(r, c)
        scrollOffset = 0
        bump()
    }

    fun reset() {
        main.clearAll()
        alt.clearAll()
        main.scrollTop = 0; main.scrollBottom = rowsCount - 1
        alt.scrollTop = 0; alt.scrollBottom = rowsCount - 1
        history.clear()
        buf = main
        altActive = false
        fg = -1; bg = -1; flags = 0
        autoWrap = true; insertMode = false; cursorVisible = true
        applicationCursorKeys = false; bracketedPaste = false
        scrollOffset = 0
        utf8Len = 0
        state = PState.GROUND
        bump()
    }

    fun scrollBy(delta: Int) {
        if (altActive) return
        val max = history.size
        scrollOffset = (scrollOffset + delta).coerceIn(0, max)
        bump()
    }

    fun scrollToBottom() {
        if (scrollOffset != 0) {
            scrollOffset = 0
            bump()
        }
    }

    /** Text of the currently visible rows, useful for copying from the terminal. */
    fun visibleText(): String = buildString {
        for (r in 0 until rowsCount) {
            val row = displayRow(r) ?: continue
            val line = buildString {
                for (c in 0 until colsCount) {
                    val cell = row.getOrNull(c) ?: break
                    val cp = cell.cp
                    append(if (cp <= 0 || cp > 0x10FFFF) ' ' else String(Character.toChars(cp)))
                }
            }.trimEnd()
            if (isNotEmpty() || line.isNotEmpty()) append(line).append('\n')
        }
    }.trimEnd('\n')

    /** Visible line, taking scrollback into account. */
    fun displayRow(screenRow: Int): Array<TermCell>? {
        if (screenRow < 0 || screenRow >= rowsCount) return null
        val off = scrollOffset
        if (off > 0) {
            val histRow = history.size - off + screenRow
            if (histRow in 0 until history.size) return history[histRow]
            val gridRow = screenRow - off
            if (gridRow in 0 until rowsCount) return buf.grid[gridRow]
            return null
        }
        return buf.grid[screenRow]
    }

    /** Feeds raw bytes from the PTY. Must be called on the main thread. */
    fun append(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size) {
        lastDataReceived = System.currentTimeMillis()
        var i = offset
        val end = offset + length
        while (i < end) {
            val b = bytes[i].toInt() and 0xFF
            i++
            if (utf8Len > 0) {
                if (b in 0x80..0xBF) {
                    utf8[utf8Len++] = b.toByte()
                    val need = expectedUtf8Len(utf8[0].toInt() and 0xFF)
                    if (utf8Len == need) {
                        val cp = decodeUtf8(utf8, need)
                        utf8Len = 0
                        handlePrintable(cp)
                    }
                    continue
                }
                // Broken sequence: emit a replacement and fall through to treat b
                // as a fresh ASCII byte or UTF-8 lead byte.
                utf8Len = 0
                handlePrintable(0xFFFD)
            }
            when {
                b < 0x80 -> processByte(b)
                b in 0xC2..0xF4 -> {
                    utf8[0] = b.toByte()
                    utf8Len = 1
                }
                else -> handlePrintable(0xFFFD)
            }
        }
        bump()
    }

    private fun expectedUtf8Len(lead: Int): Int = when {
        lead in 0xC2..0xDF -> 2
        lead in 0xE0..0xEF -> 3
        lead in 0xF0..0xF4 -> 4
        else -> 1
    }

    private fun decodeUtf8(buf: ByteArray, len: Int): Int {
        return when (len) {
            2 -> ((buf[0].toInt() and 0x1F) shl 6) or (buf[1].toInt() and 0x3F)
            3 -> ((buf[0].toInt() and 0x0F) shl 12) or ((buf[1].toInt() and 0x3F) shl 6) or (buf[2].toInt() and 0x3F)
            4 -> ((buf[0].toInt() and 0x07) shl 18) or ((buf[1].toInt() and 0x3F) shl 12) or
                ((buf[2].toInt() and 0x3F) shl 6) or (buf[3].toInt() and 0x3F)
            else -> 0xFFFD
        }.let { cp ->
            when {
                cp in 0xD800..0xDFFF -> 0xFFFD
                cp > 0x10FFFF -> 0xFFFD
                cp < 0x20 -> 0xFFFD
                else -> cp
            }
        }
    }

    private fun processByte(b: Int) {
        when (state) {
            PState.GROUND -> when {
                b == 0x1B -> { state = PState.ESC; seq.setLength(0) }
                b == 0x0D -> { buf.cx = 0; buf.pendingWrap = false; scrollToBottomIfNeeded() }
                b == 0x0A || b == 0x0B || b == 0x0C -> { lineFeed(); buf.pendingWrap = false }
                b == 0x08 -> { if (buf.cx > 0) buf.cx--; buf.pendingWrap = false }
                b == 0x09 -> { tab(); buf.pendingWrap = false }
                b == 0x07 -> onBell?.invoke()
                b == 0x0E || b == 0x0F -> {}
                b == 0x18 || b == 0x1A -> { state = PState.GROUND; seq.setLength(0) }
                b < 0x20 || b == 0x7F -> {}
                else -> { handlePrintable(if (b < 0) 0xFFFD else b) }
            }
            PState.ESC -> {
                when (b) {
                    0x5B -> { state = PState.CSI; seq.setLength(0) }        // [
                    0x5D -> { state = PState.OSC; seq.setLength(0) }        // ]
                    0x50, 0x5E, 0x5F -> { state = PState.STRING; seq.setLength(0) } // P ^ _
                    0x28, 0x29, 0x2A, 0x2B, 0x2D, 0x2E, 0x2F -> { state = PState.ESC_CHARSET }
                    0x37 -> { saveCursor(); state = PState.GROUND }         // 7
                    0x38 -> { restoreCursor(); state = PState.GROUND }      // 8
                    0x44 -> { lineFeed(); state = PState.GROUND }           // D
                    0x45 -> { buf.cx = 0; lineFeed(); state = PState.GROUND } // E
                    0x4D -> { reverseIndex(); state = PState.GROUND }       // M
                    0x63 -> { reset(); state = PState.GROUND }              // c
                    0x48 -> { state = PState.GROUND }                       // H tab stop
                    0x3D, 0x3E -> { state = PState.GROUND }                 // = > keypad
                    else -> state = PState.GROUND
                }
            }
            PState.ESC_CHARSET -> { state = PState.GROUND }
            PState.CSI -> {
                if (b in 0x20..0x3F) {
                    if (seq.length < 512) seq.append(b.toChar())
                } else if (b in 0x40..0x7E) {
                    handleCsi(seq.toString(), b.toChar())
                    state = PState.GROUND
                } else if (b == 0x1B) {
                    state = PState.ESC
                } else {
                    state = PState.GROUND
                }
            }
            PState.OSC -> {
                if (b == 0x07) { finishOsc(); state = PState.GROUND }
                else if (b == 0x1B) state = PState.OSC_ESC
                else if (seq.length < 1024) seq.append(b.toChar())
            }
            PState.OSC_ESC -> {
                if (b == '\\'.code) { finishOsc(); state = PState.GROUND }
                else { state = PState.GROUND }
            }
            PState.STRING -> {
                if (b == 0x07) state = PState.GROUND
                else if (b == 0x1B) state = PState.STRING_ESC
            }
            PState.STRING_ESC -> {
                state = if (b == '\\'.code) PState.GROUND else PState.STRING
            }
        }
    }

    private fun scrollToBottomIfNeeded() {
        // Typing/input returns the viewport to the bottom.
        if (scrollOffset != 0) { scrollOffset = 0; bump() }
    }

    private fun finishOsc() {
        val s = seq.toString()
        val idx = s.indexOf(';')
        if (idx >= 0) {
            val code = s.substring(0, idx)
            val value = s.substring(idx + 1)
            if (code == "0" || code == "2") title = value
        }
        seq.setLength(0)
    }

    private fun handlePrintable(cp: Int) {
        if (state != PState.GROUND) {
            // A printable char while in ESC state aborts the sequence and prints.
            state = PState.GROUND
        }
        scrollToBottomIfNeeded()
        if (buf.pendingWrap) {
            if (autoWrap) { buf.cx = 0; lineFeed() }
            buf.pendingWrap = false
        }
        if (insertMode) {
            val row = buf.grid[buf.cy]
            for (c in buf.cols - 1 downTo buf.cx + 1) row[c].copyFrom(row[c - 1])
        }
        val cell = buf.grid[buf.cy][buf.cx]
        cell.cp = cp
        cell.fg = fg
        cell.bg = bg
        cell.flags = flags
        lastPrinted = cp
        if (buf.cx < buf.cols - 1) {
            buf.cx++
        } else if (autoWrap) {
            buf.pendingWrap = true
        }
    }

    private fun tab() {
        val next = ((buf.cx / 8) + 1) * 8
        buf.cx = next.coerceAtMost(buf.cols - 1)
    }

    private fun lineFeed() {
        if (buf.cy == buf.scrollBottom) scrollUp(1)
        else if (buf.cy < buf.rows - 1) buf.cy++
    }

    private fun reverseIndex() {
        if (buf.cy == buf.scrollTop) scrollDown(1)
        else if (buf.cy > 0) buf.cy--
    }

    private fun scrollUp(n: Int) {
        val top = buf.scrollTop
        val bottom = buf.scrollBottom
        if (top < 0 || bottom >= buf.rows || top >= bottom) return
        val count = n.coerceAtMost(bottom - top + 1)
        if (buf === main && top == 0) {
            for (i in 0 until count) {
                if (history.size >= maxHistory) history.removeFirst()
                history.addLast(buf.grid[i])
            }
            if (scrollOffset > 0) scrollOffset = (scrollOffset + count).coerceAtMost(history.size)
        }
        for (r in top..(bottom - count)) buf.grid[r] = buf.grid[r + count]
        for (r in (bottom - count + 1)..bottom) buf.grid[r] = blankRow(buf.cols, -1)
    }

    private fun scrollDown(n: Int) {
        val top = buf.scrollTop
        val bottom = buf.scrollBottom
        if (top < 0 || bottom >= buf.rows || top >= bottom) return
        val count = n.coerceAtMost(bottom - top + 1)
        for (r in bottom downTo (top + count)) buf.grid[r] = buf.grid[r - count]
        for (r in top until (top + count)) buf.grid[r] = blankRow(buf.cols, -1)
    }

    private fun saveCursor() {
        buf.savedX = buf.cx; buf.savedY = buf.cy
        buf.savedFg = fg; buf.savedBg = bg; buf.savedFlags = flags
    }

    private fun restoreCursor() {
        buf.cx = buf.savedX.coerceIn(0, buf.cols - 1)
        buf.cy = buf.savedY.coerceIn(0, buf.rows - 1)
        fg = buf.savedFg; bg = buf.savedBg; flags = buf.savedFlags
        buf.pendingWrap = false
    }

    private fun clearRange(row: Int, from: Int, to: Int) {
        val r = buf.grid[row]
        for (c in from.coerceAtLeast(0)..to.coerceAtMost(buf.cols - 1)) {
            r[c].set(' '.code, -1, bg, 0)
        }
    }

    private fun enterAlt(save: Boolean, clear: Boolean) {
        if (save) saveCursor()
        altActive = true
        buf = alt
        if (clear) alt.clearAll()
        scrollOffset = 0
    }

    private fun leaveAlt(restore: Boolean) {
        if (!altActive) return
        altActive = false
        buf = main
        if (restore) restoreCursor()
        scrollOffset = 0
    }

    private fun handleCsi(raw: String, final: Char) {
        var paramsStr = raw
        val privatePrefix = when {
            paramsStr.startsWith("?") -> { paramsStr = paramsStr.substring(1); '?' }
            paramsStr.startsWith(">") -> { paramsStr = paramsStr.substring(1); '>' }
            paramsStr.startsWith("=") -> { paramsStr = paramsStr.substring(1); '=' }
            paramsStr.startsWith("<") -> { paramsStr = paramsStr.substring(1); '<' }
            else -> ' '
        }
        val parts = if (paramsStr.isEmpty()) emptyList() else paramsStr.split(';').map { it.substringBefore(':') }
        fun num(i: Int, def: Int): Int = parts.getOrNull(i)?.toIntOrNull() ?: def
        fun count(i: Int = 0, def: Int = 1): Int = num(i, def).let { if (it <= 0) 1 else it }

        if (privatePrefix == '?') {
            when (final) {
                'h', 'l' -> {
                    val on = final == 'h'
                    for (p in parts) when (p.toIntOrNull()) {
                        1 -> applicationCursorKeys = on
                        7 -> autoWrap = on
                        25 -> cursorVisible = on
                        47 -> if (on) enterAlt(false, false) else leaveAlt(false)
                        1047 -> if (on) enterAlt(false, true) else { leaveAlt(false); alt.clearAll() }
                        1048 -> if (on) saveCursor() else restoreCursor()
                        1049 -> if (on) enterAlt(true, true) else { leaveAlt(true); alt.clearAll() }
                        2004 -> bracketedPaste = on
                    }
                }
                'n' -> { /* DEC private status report: ignore */ }
            }
            return
        }
        if (privatePrefix == '>' || privatePrefix == '=' || privatePrefix == '<') return

        when (final) {
            'A' -> { buf.cy = (buf.cy - count()).coerceAtLeast(0); buf.pendingWrap = false }
            'B' -> { buf.cy = (buf.cy + count()).coerceAtMost(buf.rows - 1); buf.pendingWrap = false }
            'C' -> { buf.cx = (buf.cx + count()).coerceAtMost(buf.cols - 1); buf.pendingWrap = false }
            'D' -> { buf.cx = (buf.cx - count()).coerceAtLeast(0); buf.pendingWrap = false }
            'E' -> { buf.cy = (buf.cy + count()).coerceAtMost(buf.rows - 1); buf.cx = 0; buf.pendingWrap = false }
            'F' -> { buf.cy = (buf.cy - count()).coerceAtLeast(0); buf.cx = 0; buf.pendingWrap = false }
            'G', '`' -> { buf.cx = (count() - 1).coerceIn(0, buf.cols - 1); buf.pendingWrap = false }
            'd' -> { buf.cy = (count() - 1).coerceIn(0, buf.rows - 1); buf.pendingWrap = false }
            'H', 'f' -> {
                val r = num(0, 1); val c = num(1, 1)
                buf.cy = (r - 1).coerceIn(0, buf.rows - 1)
                buf.cx = (c - 1).coerceIn(0, buf.cols - 1)
                buf.pendingWrap = false
            }
            'J' -> {
                when (num(0, 0)) {
                    0 -> {
                        clearRange(buf.cy, buf.cx, buf.cols - 1)
                        for (r in buf.cy + 1 until buf.rows) buf.grid[r] = blankRow(buf.cols, -1)
                    }
                    1 -> {
                        for (r in 0 until buf.cy) buf.grid[r] = blankRow(buf.cols, -1)
                        clearRange(buf.cy, 0, buf.cx)
                    }
                    2, 3 -> {
                        for (r in 0 until buf.rows) buf.grid[r] = blankRow(buf.cols, -1)
                        if (num(0, 0) == 3) { history.clear(); scrollOffset = 0 }
                    }
                }
            }
            'K' -> {
                when (num(0, 0)) {
                    0 -> clearRange(buf.cy, buf.cx, buf.cols - 1)
                    1 -> clearRange(buf.cy, 0, buf.cx)
                    2 -> clearRange(buf.cy, 0, buf.cols - 1)
                }
            }
            'X' -> clearRange(buf.cy, buf.cx, buf.cx + count() - 1)
            '@' -> {
                val n = count()
                val row = buf.grid[buf.cy]
                for (c in buf.cols - 1 downTo buf.cx + n) row[c].copyFrom(row[c - n])
                for (c in buf.cx until (buf.cx + n).coerceAtMost(buf.cols)) row[c].set(' '.code, -1, -1, 0)
            }
            'P' -> {
                val n = count()
                val row = buf.grid[buf.cy]
                for (c in buf.cx until buf.cols - n) row[c].copyFrom(row[c + n])
                for (c in (buf.cols - n).coerceAtLeast(buf.cx) until buf.cols) row[c].set(' '.code, -1, -1, 0)
            }
            'L' -> {
                if (buf.cy in buf.scrollTop..buf.scrollBottom) {
                    val top = buf.cy; val bottom = buf.scrollBottom; val n = count()
                    for (r in bottom downTo top + n) buf.grid[r] = buf.grid[r - n]
                    for (r in top until (top + n).coerceAtMost(bottom + 1)) buf.grid[r] = blankRow(buf.cols, -1)
                }
            }
            'M' -> {
                if (buf.cy in buf.scrollTop..buf.scrollBottom) {
                    val top = buf.cy; val bottom = buf.scrollBottom; val n = count()
                    for (r in top..bottom - n) buf.grid[r] = buf.grid[r + n]
                    for (r in (bottom - n + 1).coerceAtLeast(top)..bottom) buf.grid[r] = blankRow(buf.cols, -1)
                }
            }
            'S' -> scrollUp(count())
            'T' -> scrollDown(count())
            'r' -> {
                val top = (num(0, 1) - 1).coerceIn(0, buf.rows - 2)
                val bottom = (num(1, buf.rows) - 1).coerceIn(top + 1, buf.rows - 1)
                buf.scrollTop = top; buf.scrollBottom = bottom
                buf.cx = 0; buf.cy = 0; buf.pendingWrap = false
            }
            's' -> saveCursor()
            'u' -> restoreCursor()
            'm' -> handleSgr(paramsStr)
            'b' -> repeat(count())
            'n' -> when (num(0, 0)) {
                5 -> onResponse?.invoke("\u001b[0n")
                6 -> onResponse?.invoke("\u001b[${buf.cy + 1};${buf.cx + 1}R")
            }
            'c' -> if (num(0, 0) == 0) onResponse?.invoke("\u001b[?1;2c")
            't' -> {}
        }
    }

    private fun repeat(n: Int) {
        val c = lastPrinted
        for (i in 0 until n.coerceAtMost(1024)) {
            val cp = c
            if (buf.pendingWrap) {
                if (autoWrap) { buf.cx = 0; lineFeed() }
                buf.pendingWrap = false
            }
            val cell = buf.grid[buf.cy][buf.cx]
            cell.cp = cp; cell.fg = fg; cell.bg = bg; cell.flags = flags
            if (buf.cx < buf.cols - 1) buf.cx++ else if (autoWrap) buf.pendingWrap = true
        }
    }

    private fun handleSgr(raw: String) {
        val tokens = if (raw.isEmpty()) listOf("0") else raw.replace(':', ';').split(';')
        val vals = tokens.map { it.toIntOrNull() ?: 0 }
        var i = 0
        while (i < vals.size) {
            val v = vals[i]
            when {
                v == 0 -> { fg = -1; bg = -1; flags = 0 }
                v == 1 -> flags = flags or BOLD
                v == 2 -> flags = flags or DIM
                v == 3 -> flags = flags or ITALIC
                v == 4 -> flags = flags or UNDERLINE
                v == 7 -> flags = flags or INVERSE
                v == 9 -> flags = flags or STRIKE
                v == 22 -> flags = flags and (BOLD or DIM).inv()
                v == 23 -> flags = flags and ITALIC.inv()
                v == 24 -> flags = flags and UNDERLINE.inv()
                v == 27 -> flags = flags and INVERSE.inv()
                v == 29 -> flags = flags and STRIKE.inv()
                v in 30..37 -> fg = palette8(v - 30)
                v in 40..47 -> bg = palette8(v - 40)
                v == 39 -> fg = -1
                v == 49 -> bg = -1
                v in 90..97 -> fg = palette8(8 + v - 90)
                v in 100..107 -> bg = palette8(8 + v - 100)
                v == 38 || v == 48 -> {
                    val isFg = v == 38
                    val mode = vals.getOrNull(i + 1)
                    if (mode == 5) {
                        val n = vals.getOrNull(i + 2) ?: 0
                        val c = color256(n)
                        if (isFg) fg = c else bg = c
                        i += 2
                    } else if (mode == 2) {
                        val r = vals.getOrNull(i + 2) ?: 0
                        val g = vals.getOrNull(i + 3) ?: 0
                        val b = vals.getOrNull(i + 4) ?: 0
                        val c = argb(r, g, b)
                        if (isFg) fg = c else bg = c
                        i += 4
                    }
                }
            }
            i++
        }
    }

    companion object {
        const val BOLD = 1
        const val DIM = 2
        const val ITALIC = 4
        const val UNDERLINE = 8
        const val INVERSE = 16
        const val STRIKE = 32

        fun argb(r: Int, g: Int, b: Int): Int =
            (0xFF shl 24) or ((r.coerceIn(0, 255)) shl 16) or ((g.coerceIn(0, 255)) shl 8) or b.coerceIn(0, 255)

        private val PALETTE16 = intArrayOf(
            argb(42, 42, 42), argb(205, 49, 49), argb(13, 188, 121), argb(229, 229, 16),
            argb(36, 114, 200), argb(188, 63, 188), argb(17, 168, 205), argb(229, 229, 229),
            argb(102, 102, 102), argb(241, 76, 76), argb(35, 209, 139), argb(245, 245, 67),
            argb(59, 142, 234), argb(214, 112, 214), argb(41, 184, 219), argb(255, 255, 255),
        )
        private fun palette8(i: Int): Int = PALETTE16[i and 15]

        fun color256(n: Int): Int = when {
            n in 0..15 -> PALETTE16[n]
            n in 16..231 -> {
                val idx = n - 16
                val levels = intArrayOf(0, 95, 135, 175, 215, 255)
                argb(levels[(idx / 36) % 6], levels[(idx / 6) % 6], levels[idx % 6])
            }
            n in 232..255 -> {
                val g = 8 + (n - 232) * 10
                argb(g, g, g)
            }
            else -> -1
        }
    }
}
