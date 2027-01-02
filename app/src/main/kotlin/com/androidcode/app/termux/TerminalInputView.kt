package com.androidcode.app.termux

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection

/**
 * Invisible focused view that exposes an InputConnection to the soft keyboard.
 * Character input goes straight to the terminal; backspace and modifier keys
 * also arrive as key events instead of editing a real text field.
 */
class TerminalInputView(context: Context) : View(context) {
    var onText: ((String) -> Unit)? = null
    var onKey: ((Int) -> Unit)? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // Hardware keyboards and some IMEs deliver keys here instead of through
        // the InputConnection. Leave system navigation keys to Android.
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_APP_SWITCH -> return false
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                onKey?.invoke(KeyEvent.KEYCODE_ENTER); return true
            }
            KeyEvent.KEYCODE_DEL -> { onKey?.invoke(KeyEvent.KEYCODE_DEL); return true }
        }
        val ch = event?.unicodeChar
        if (ch != null && ch != 0) {
            val ctrl = event.isCtrlPressed
            val text = if (ctrl) {
                val c = ch
                when {
                    c in 'a'.code..'z'.code -> ((c - 'a'.code + 1).toChar()).toString()
                    else -> String(Character.toChars(ch))
                }
            } else {
                String(Character.toChars(ch))
            }
            onText?.invoke(text)
            return true
        }
        onKey?.invoke(keyCode)
        return true
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        // Visible password suppresses suggestions and composing regions, which
        // gives a terminal raw per-key input on most soft keyboards.
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_ENTER_ACTION
        return object : BaseInputConnection(this@TerminalInputView, false) {
            private var composingSent = ""

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val value = text?.toString().orEmpty()
                if (composingSent.isNotEmpty()) {
                    if (value.startsWith(composingSent)) {
                        val suffix = value.removePrefix(composingSent)
                        if (suffix.isNotEmpty()) onText?.invoke(suffix)
                    } else if (value.isEmpty()) {
                        repeat(composingSent.length) { onKey?.invoke(KeyEvent.KEYCODE_DEL) }
                    } else {
                        repeat(composingSent.length) { onKey?.invoke(KeyEvent.KEYCODE_DEL) }
                        onText?.invoke(value)
                    }
                    composingSent = ""
                } else if (value.isNotEmpty()) {
                    onText?.invoke(value)
                }
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val value = text?.toString().orEmpty()
                when {
                    value.startsWith(composingSent) -> {
                        val suffix = value.removePrefix(composingSent)
                        if (suffix.isNotEmpty()) onText?.invoke(suffix)
                    }
                    composingSent.startsWith(value) -> {
                        repeat(composingSent.length - value.length) { onKey?.invoke(KeyEvent.KEYCODE_DEL) }
                    }
                    else -> {
                        repeat(composingSent.length) { onKey?.invoke(KeyEvent.KEYCODE_DEL) }
                        if (value.isNotEmpty()) onText?.invoke(value)
                    }
                }
                composingSent = value
                return true
            }

            override fun finishComposingText(): Boolean {
                composingSent = ""
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (composingSent.isNotEmpty()) {
                    val keep = (composingSent.length - beforeLength).coerceAtLeast(0)
                    composingSent = composingSent.take(keep)
                }
                repeat(beforeLength.coerceIn(0, 64)) { onKey?.invoke(KeyEvent.KEYCODE_DEL) }
                return true
            }

            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
                return deleteSurroundingText(beforeLength, afterLength)
            }

            override fun sendKeyEvent(event: KeyEvent?): Boolean {
                if (event == null) return false
                if (event.action == KeyEvent.ACTION_DOWN) onKey?.invoke(event.keyCode)
                return true
            }

            override fun performEditorAction(actionCode: Int): Boolean {
                onKey?.invoke(KeyEvent.KEYCODE_ENTER)
                return true
            }
        }
    }
}
