package com.androidcode.app.termux

import android.graphics.Paint
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.androidcode.app.Brain
import com.androidcode.app.ui.Page
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.roundToInt

private const val TERM_BG = 0xFF0B0E14.toInt()
private const val TERM_FG = 0xFFE6EDF3.toInt()
private const val TERM_BRIGHT = 0xFFFFFFFF.toInt()
private const val TERM_CURSOR = 0xFF7EE787.toInt()

@Composable
fun TerminalScreen(brain: Brain, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runtime = brain.embedded
    val sessions = TerminalSessions.sessions
    val active = sessions.firstOrNull { it.id == TerminalSessions.activeId } ?: sessions.firstOrNull()
    val installed = runtime.installed
    val pending = TerminalSessions.pending

    LaunchedEffect(Unit) {
        if (!runtime.installed && !runtime.installing) runtime.ensureInstalled()
    }
    LaunchedEffect(installed, pending) {
        if (!installed) return@LaunchedEffect
        if (pending != null) {
            TerminalSessions.pending = null
            TerminalSessions.newSession(context, runtime, pending.command, pending.workdir)
        } else if (TerminalSessions.sessions.isEmpty()) {
            TerminalSessions.newSession(context, runtime)
        }
    }

    Page(
        "Terminal",
        back,
        actions = {
            if (installed) {
                IconButton({
                    TerminalSessions.newSession(context, runtime)
                }) { Icon(Icons.Outlined.Add, "New terminal session") }
                IconButton({
                    active?.let { TerminalSessions.close(it, context) }
                }, enabled = active != null) { Icon(Icons.Outlined.Close, "Close session") }
            }
        },
    ) { mod ->
        Column(mod.imePadding().navigationBarsPadding()) {
            if (!installed) {
                TerminalInstallPanel(runtime, scope)
            } else if (active == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No terminal session", style = MaterialTheme.typography.titleMedium)
                        TextButton({
                            TerminalSessions.newSession(context, runtime)
                        }) { Text("Start a shell") }
                    }
                }
            } else {
                if (sessions.size > 1) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (s in sessions) {
                            val selected = s.id == active.id
                            val label = s.emulator.title.ifBlank { s.title }.take(24)
                            Surface(
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.clip(RoundedCornerShape(14.dp))
                                    .clickable { TerminalSessions.select(s.id) },
                            ) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                }
                TerminalSurface(active, runtime, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TerminalInstallPanel(runtime: EmbeddedTermux, scope: kotlinx.coroutines.CoroutineScope) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Setting up Termux inside Aurora Code", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(10.dp))
        if (runtime.installing) {
            CircularProgressIndicator(Modifier.size(42.dp), strokeWidth = 3.dp)
            Spacer(Modifier.height(12.dp))
            Text(
                "${(runtime.progress * 100).roundToInt()}% · ${runtime.status}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            runtime.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
            }
            TextButton({ scope.launch { runtime.ensureInstalled() } }) { Text("Install Termux runtime") }
        }
    }
}

@Composable
private fun TerminalSurface(session: TerminalSession, runtime: EmbeddedTermux, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val density = LocalDensity.current
    val imm = remember(context) { context.getSystemService(InputMethodManager::class.java) }
    val emulator = session.emulator

    var inputView by remember { mutableStateOf<TerminalInputView?>(null) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var dragAccum by remember { mutableFloatStateOf(0f) }

    val textPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = 32f
        }
    }
    val rectPaint = remember { Paint().apply { style = Paint.Style.FILL } }
    val cursorPaint = remember {
        Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
    }
    val fontSizePx = with(density) { 13.sp.toPx() }
    textPaint.textSize = fontSizePx
    val cellW = textPaint.measureText("M").coerceAtLeast(1f)
    val cellH = textPaint.fontSpacing.coerceAtLeast(1f)
    val padX = with(density) { 4.dp.toPx() }
    val padY = with(density) { 4.dp.toPx() }

    fun focusAndShowKeyboard() {
        val view = inputView ?: return
        view.requestFocus()
        view.post { runCatching { imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT) } }
    }

    fun focusOnly() {
        inputView?.requestFocus()
    }

    fun sendText(text: String) {
        if (text.isEmpty()) return
        if (ctrlArmed) {
            ctrlArmed = false
            val mapped = buildString {
                for (ch in text) {
                    val code = when (ch) {
                        in 'a'..'z' -> ch.uppercaseChar().code
                        else -> ch.code
                    }
                    when {
                        ch == ' ' -> append('\u0000')
                        ch == '?' -> append('\u007f')
                        code in 0x40..0x5F -> append((code - 0x40).toChar())
                        else -> append(ch)
                    }
                }
            }
            session.write(mapped)
        } else {
            session.write(text)
        }
        emulator.scrollToBottom()
    }

    fun sendRaw(text: String) {
        ctrlArmed = false
        session.write(text)
        emulator.scrollToBottom()
    }

    fun sendKeyCode(code: Int) {
        val app = emulator.applicationCursorKeys
        val prefix = if (app) "\u001bO" else "\u001b["
        when (code) {
            KeyEvent.KEYCODE_DEL -> sendText("\u007f")
            KeyEvent.KEYCODE_FORWARD_DEL -> sendRaw("\u001b[3~")
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> sendRaw("\r")
            KeyEvent.KEYCODE_TAB -> sendRaw("\t")
            KeyEvent.KEYCODE_ESCAPE -> sendRaw("\u001b")
            KeyEvent.KEYCODE_DPAD_UP -> sendRaw(prefix + "A")
            KeyEvent.KEYCODE_DPAD_DOWN -> sendRaw(prefix + "B")
            KeyEvent.KEYCODE_DPAD_RIGHT -> sendRaw(prefix + "C")
            KeyEvent.KEYCODE_DPAD_LEFT -> sendRaw(prefix + "D")
            KeyEvent.KEYCODE_MOVE_HOME -> sendRaw("\u001b[H")
            KeyEvent.KEYCODE_MOVE_END -> sendRaw("\u001b[F")
            KeyEvent.KEYCODE_PAGE_UP -> sendRaw("\u001b[5~")
            KeyEvent.KEYCODE_PAGE_DOWN -> sendRaw("\u001b[6~")
        }
    }

    // Keep the emulator's grid and the PTY window size in sync with the canvas.
    LaunchedEffect(session.id, canvasSize, cellW, cellH) {
        if (canvasSize.width <= 0 || canvasSize.height <= 0) return@LaunchedEffect
        val cols = floor((canvasSize.width - 2 * padX) / cellW).toInt().coerceAtLeast(2)
        val rows = floor((canvasSize.height - 2 * padY) / cellH).toInt().coerceAtLeast(2)
        session.resize(rows, cols)
    }

    Column(modifier.background(Color(TERM_BG))) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Canvas(
                Modifier.fillMaxSize()
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(session.id) {
                        detectTapGestures(onTap = {
                            focusAndShowKeyboard()
                            emulator.scrollToBottom()
                        })
                    }
                    .pointerInput(session.id, cellH) {
                        detectDragGestures(
                            onDragStart = { dragAccum = 0f },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragAccum += dragAmount.y
                                val lines = (dragAccum / cellH).toInt()
                                if (lines != 0) {
                                    dragAccum -= lines * cellH
                                    emulator.scrollBy(lines)
                                }
                            },
                        )
                    },
            ) {
                // Reading revision subscribes this draw pass to terminal output.
                val revision = emulator.revision
                if (revision < 0) return@Canvas
                val native = drawContext.canvas.nativeCanvas
                native.drawColor(TERM_BG)
                val rows = emulator.rows
                val cols = emulator.cols
                cursorPaint.strokeWidth = 1.5.dp.toPx()

                for (r in 0 until rows) {
                    val row = emulator.displayRow(r) ?: continue
                    val yTop = padY + r * cellH

                    // Background runs first so glyphs sit on top of them.
                    var c = 0
                    while (c < cols) {
                        val cell = row.getOrNull(c) ?: break
                        val inverse = cell.flags and TerminalEmulator.INVERSE != 0
                        val bg = when {
                            inverse -> if (cell.fg == -1) TERM_FG else cell.fg
                            cell.bg != -1 -> cell.bg
                            else -> -1
                        }
                        if (bg == -1) {
                            c++
                            continue
                        }
                        var end = c + 1
                        while (end < cols) {
                            val next = row.getOrNull(end) ?: break
                            val inv = next.flags and TerminalEmulator.INVERSE != 0
                            val nb = when {
                                inv -> if (next.fg == -1) TERM_FG else next.fg
                                next.bg != -1 -> next.bg
                                else -> -1
                            }
                            if (nb != bg) break
                            end++
                        }
                        rectPaint.color = bg
                        native.drawRect(
                            padX + c * cellW, yTop,
                            padX + end * cellW, yTop + cellH,
                            rectPaint,
                        )
                        c = end
                    }

                    // Foreground glyphs.
                    for (c2 in 0 until cols) {
                        val cell = row.getOrNull(c2) ?: break
                        val isSpace = cell.cp == 0 || cell.cp == ' '.code
                        val hasLine = cell.flags and (TerminalEmulator.UNDERLINE or TerminalEmulator.STRIKE) != 0
                        if (isSpace && !hasLine) continue
                        val inverse = cell.flags and TerminalEmulator.INVERSE != 0
                        val fg = when {
                            inverse -> if (cell.bg == -1) TERM_BG else cell.bg
                            cell.fg != -1 -> cell.fg
                            cell.flags and TerminalEmulator.BOLD != 0 -> TERM_BRIGHT
                            else -> TERM_FG
                        }
                        textPaint.color = fg
                        textPaint.isFakeBoldText = cell.flags and TerminalEmulator.BOLD != 0
                        textPaint.isUnderlineText = cell.flags and TerminalEmulator.UNDERLINE != 0
                        textPaint.isStrikeThruText = cell.flags and TerminalEmulator.STRIKE != 0
                        val glyph = String(Character.toChars(cell.cp))
                        native.drawText(glyph, padX + c2 * cellW, yTop - textPaint.ascent(), textPaint)
                    }
                }
                textPaint.isFakeBoldText = false
                textPaint.isUnderlineText = false
                textPaint.isStrikeThruText = false

                if (session.alive && emulator.cursorVisible && emulator.scrollOffset == 0) {
                    val left = padX + emulator.cursorCol * cellW
                    val top = padY + emulator.cursorRow * cellH
                    cursorPaint.color = TERM_CURSOR
                    native.drawRect(left, top, left + cellW, top + cellH, cursorPaint)
                }
            }
            AndroidView(
                factory = { ctx ->
                    TerminalInputView(ctx).also { v ->
                        v.onText = { text -> sendText(text) }
                        v.onKey = { code -> sendKeyCode(code) }
                        inputView = v
                    }
                },
                update = { v ->
                    v.onText = { text -> sendText(text) }
                    v.onKey = { code -> sendKeyCode(code) }
                },
                onRelease = { v ->
                    if (inputView === v) inputView = null
                },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .size(1.dp),
            )
        }

        // Extra keys row, scrollable sideways on narrow phones.
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF111827))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KeyButton("ESC") { sendRaw("\u001b"); focusOnly() }
            KeyButton("CTRL", active = ctrlArmed) { ctrlArmed = !ctrlArmed; focusOnly() }
            KeyButton("TAB") { sendRaw("\t"); focusOnly() }
            KeyButton("←") { sendKeyCode(KeyEvent.KEYCODE_DPAD_LEFT); focusOnly() }
            KeyButton("↑") { sendKeyCode(KeyEvent.KEYCODE_DPAD_UP); focusOnly() }
            KeyButton("↓") { sendKeyCode(KeyEvent.KEYCODE_DPAD_DOWN); focusOnly() }
            KeyButton("→") { sendKeyCode(KeyEvent.KEYCODE_DPAD_RIGHT); focusOnly() }
            KeyButton("HOME") { sendRaw("\u001b[H"); focusOnly() }
            KeyButton("END") { sendRaw("\u001b[F"); focusOnly() }
            KeyButton("PGUP") { sendRaw("\u001b[5~"); focusOnly() }
            KeyButton("PGDN") { sendRaw("\u001b[6~"); focusOnly() }
            KeyButton("^C") { sendRaw("\u0003"); focusOnly() }
            KeyButton("^D") { sendRaw("\u0004"); focusOnly() }
            KeyButton("PASTE") {
                val text = clipboard.getText()?.text.orEmpty()
                if (text.isNotEmpty()) {
                    if (emulator.bracketedPaste) session.write("\u001b[200~$text\u001b[201~")
                    else session.write(text)
                    emulator.scrollToBottom()
                }
                focusOnly()
            }
            KeyButton("⤓") { emulator.scrollToBottom(); focusAndShowKeyboard() }
            KeyButton("⌨") { focusAndShowKeyboard() }
            KeyButton("COPIAR") {
                val text = emulator.visibleText()
                if (text.isNotEmpty()) clipboard.setText(AnnotatedString(text))
                focusOnly()
            }
        }
        if (!session.alive) {
            Row(
                Modifier.fillMaxWidth().background(Color(0xFF1F2937)).padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Session ended (code ${session.exitCode ?: "?"})",
                    color = Color(0xFFD1D5DB),
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton({
                    TerminalSessions.close(session, context)
                    TerminalSessions.newSession(context, runtime)
                }) { Text("New session") }
            }
        }
    }
}

@Composable
private fun KeyButton(label: String, active: Boolean = false, onClick: () -> Unit) {
    val bg = if (active) MaterialTheme.colorScheme.primaryContainer else Color(0xFF273244)
    val fg = if (active) MaterialTheme.colorScheme.onPrimaryContainer else Color(0xFFE5E7EB)
    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick),
    ) {
        Text(
            label,
            color = fg,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
        )
    }
}
