package org.aetherlinux.ui.terminal

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.GestureDetector
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import kotlin.math.max
import org.aetherlinux.engine.terminal.CellStyle
import org.aetherlinux.engine.terminal.KeyEncoder
import org.aetherlinux.engine.terminal.TermColor
import org.aetherlinux.engine.terminal.TerminalKey
import org.aetherlinux.session.LinuxSession

/**
 * Zeichnet eine [LinuxSession] und nimmt Tastatur-Eingaben entgegen
 * (Hardware-Tastatur über onKeyDown, Bildschirmtastatur über eine eigene
 * InputConnection). Ein klassischer View statt Compose-Text: Raster-genaues
 * Zeichnen und direkte Kontrolle über die Eingabemethode.
 */
@SuppressLint("ViewConstructor")
class TerminalView(context: Context) : View(context) {

    var session: LinuxSession? = null
        set(value) {
            field = value
            scrollOffset = 0
            value?.let { resizeSession(it) }
            invalidate()
        }

    /** Einmalige Modifikatoren aus der Zusatztastenleiste. */
    var ctrlLatched = false
    var altLatched = false
    var onModifiersConsumed: () -> Unit = {}

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
    }
    private val bgPaint = Paint()
    private var cellWidth = 1f
    private var cellHeight = 1f
    private var baseline = 0f
    private var scrollOffset = 0
    private var scrollRemainder = 0f

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            requestFocus()
            context.getSystemService(InputMethodManager::class.java)?.showSoftInput(this@TerminalView, 0)
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            scrollBy(dy)
            return true
        }
    })

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        updateMetrics()
    }

    private fun updateMetrics() {
        val fm = textPaint.fontMetrics
        cellWidth = max(1f, textPaint.measureText("M"))
        cellHeight = max(1f, fm.descent - fm.ascent + fm.leading)
        baseline = -fm.ascent
    }

    fun setTextSizeSp(sp: Float) {
        textPaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
        updateMetrics()
        session?.let { resizeSession(it) }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        session?.let { resizeSession(it) }
    }

    private fun resizeSession(s: LinuxSession) {
        if (width == 0 || height == 0) return
        val cols = (width / cellWidth).toInt().coerceIn(1, 1000)
        val rows = (height / cellHeight).toInt().coerceIn(1, 1000)
        s.resize(cols, rows)
    }

    private fun scrollBy(dy: Float) {
        val s = session ?: return
        scrollRemainder += dy
        val lines = (scrollRemainder / cellHeight).toInt()
        if (lines != 0) {
            scrollRemainder -= lines * cellHeight
            scrollOffset = (scrollOffset - lines).coerceIn(0, s.scrollbackSize())
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(BACKGROUND)
        val s = session ?: return
        val snap = s.snapshot(scrollOffset)
        for ((row, runs) in snap.lines.withIndex()) {
            var col = 0
            val y = row * cellHeight
            for (run in runs) {
                val (fg, bg) = colors(run.style)
                val x = col * cellWidth
                val len = run.text.codePointCount(0, run.text.length)
                if (bg != BACKGROUND) {
                    bgPaint.color = bg
                    canvas.drawRect(x, y, x + len * cellWidth, y + cellHeight, bgPaint)
                }
                if (run.text.isNotBlank()) {
                    textPaint.color = fg
                    textPaint.isFakeBoldText = run.style.bold
                    textPaint.textSkewX = if (run.style.italic) -0.2f else 0f
                    textPaint.isUnderlineText = run.style.underline
                    // Zeichenweise, damit Ersatzschriften das Raster nicht verschieben.
                    var i = 0
                    var c = col
                    while (i < run.text.length) {
                        val cp = run.text.codePointAt(i)
                        val n = Character.charCount(cp)
                        if (cp != ' '.code) canvas.drawText(run.text, i, i + n, c * cellWidth, y + baseline, textPaint)
                        i += n
                        c++
                    }
                }
                col += len
            }
        }
        if (snap.cursorVisible && snap.cursorRow in 0 until snap.rows && hasFocus()) {
            bgPaint.color = CURSOR
            val x = snap.cursorColumn * cellWidth
            val y = snap.cursorRow * cellHeight
            canvas.drawRect(x, y, x + cellWidth, y + cellHeight, bgPaint.apply { alpha = 160 })
            bgPaint.alpha = 255
        }
    }

    private fun colors(style: CellStyle): Pair<Int, Int> {
        var fg = resolve(style.foreground, FOREGROUND, style.bold)
        var bg = resolve(style.background, BACKGROUND, false)
        if (style.inverse) fg = bg.also { bg = fg }
        return fg to bg
    }

    private fun resolve(color: TermColor, default: Int, bright: Boolean): Int = when (color) {
        TermColor.Default -> default
        is TermColor.Rgb -> Color.rgb(color.rgb shr 16 and 0xFF, color.rgb shr 8 and 0xFF, color.rgb and 0xFF)
        is TermColor.Indexed -> palette(if (bright && color.index < 8) color.index + 8 else color.index)
    }

    // --- Eingabe ---
    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                sendText(text.toString())
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                repeat(max(1, beforeLength)) { send(KeyEncoder.encode(TerminalKey.BACKSPACE, false)) }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) onKeyDown(event.keyCode, event)
                return true
            }
        }
    }

    private fun sendText(text: String) {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val bytes = if (cp == '\n'.code) byteArrayOf('\r'.code.toByte()) else KeyEncoder.encodeChar(cp, ctrl = ctrlLatched, alt = altLatched)
            send(bytes)
        }
        consumeModifiers()
    }

    fun paste(text: String) {
        val s = session ?: return
        send(KeyEncoder.paste(text, s.bracketedPaste))
    }

    private fun consumeModifiers() {
        if (ctrlLatched || altLatched) {
            ctrlLatched = false
            altLatched = false
            onModifiersConsumed()
        }
    }

    fun sendKey(key: TerminalKey) {
        val s = session ?: return
        send(KeyEncoder.encode(key, s.applicationCursorKeys, ctrl = ctrlLatched, alt = altLatched))
        consumeModifiers()
    }

    private fun send(bytes: ByteArray) {
        val s = session ?: return
        if (scrollOffset != 0) { scrollOffset = 0; invalidate() }
        s.write(bytes)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val s = session ?: return super.onKeyDown(keyCode, event)
        val ctrl = event.isCtrlPressed || ctrlLatched
        val alt = event.isAltPressed || altLatched
        val key = SPECIAL_KEYS[keyCode]
        if (key != null) {
            send(KeyEncoder.encode(key, s.applicationCursorKeys, shift = event.isShiftPressed, alt = alt, ctrl = ctrl))
            consumeModifiers()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK) return super.onKeyDown(keyCode, event)
        // Strg+Umschalt+V: Einfügen übernimmt die Oberfläche; hier nur Zeichen.
        val meta = event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv()
        val cp = event.getUnicodeChar(meta)
        if (cp > 0) {
            send(KeyEncoder.encodeChar(cp, ctrl = ctrl, alt = alt))
            consumeModifiers()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = gestures.onTouchEvent(event) || super.onTouchEvent(event)

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_CLASS_POINTER) && event.action == MotionEvent.ACTION_SCROLL) {
            scrollBy(-event.getAxisValue(MotionEvent.AXIS_VSCROLL) * cellHeight * 3)
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    companion object {
        private val BACKGROUND = Color.rgb(0x12, 0x14, 0x18)
        private val FOREGROUND = Color.rgb(0xE6, 0xE6, 0xE6)
        private val CURSOR = Color.rgb(0x9E, 0xC8, 0xFF)

        private val BASE16 = intArrayOf(
            0x000000, 0xCD3131, 0x0DBC79, 0xE5E510, 0x2472C8, 0xBC3FBC, 0x11A8CD, 0xE5E5E5,
            0x666666, 0xF14C4C, 0x23D18B, 0xF5F543, 0x3B8EEA, 0xD670D6, 0x29B8DB, 0xFFFFFF,
        )

        /** xterm-256-Palette. */
        fun palette(index: Int): Int {
            val rgb = when {
                index < 16 -> BASE16[index]
                index < 232 -> {
                    val i = index - 16
                    val steps = intArrayOf(0, 95, 135, 175, 215, 255)
                    (steps[i / 36] shl 16) or (steps[(i / 6) % 6] shl 8) or steps[i % 6]
                }
                else -> { val v = 8 + (index - 232) * 10; (v shl 16) or (v shl 8) or v }
            }
            return Color.rgb(rgb shr 16 and 0xFF, rgb shr 8 and 0xFF, rgb and 0xFF)
        }

        private val SPECIAL_KEYS = mapOf(
            KeyEvent.KEYCODE_ENTER to TerminalKey.ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER to TerminalKey.ENTER,
            KeyEvent.KEYCODE_DEL to TerminalKey.BACKSPACE, KeyEvent.KEYCODE_FORWARD_DEL to TerminalKey.DELETE,
            KeyEvent.KEYCODE_TAB to TerminalKey.TAB, KeyEvent.KEYCODE_ESCAPE to TerminalKey.ESCAPE,
            KeyEvent.KEYCODE_DPAD_UP to TerminalKey.UP, KeyEvent.KEYCODE_DPAD_DOWN to TerminalKey.DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT to TerminalKey.LEFT, KeyEvent.KEYCODE_DPAD_RIGHT to TerminalKey.RIGHT,
            KeyEvent.KEYCODE_MOVE_HOME to TerminalKey.HOME, KeyEvent.KEYCODE_MOVE_END to TerminalKey.END,
            KeyEvent.KEYCODE_PAGE_UP to TerminalKey.PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN to TerminalKey.PAGE_DOWN,
            KeyEvent.KEYCODE_INSERT to TerminalKey.INSERT,
            KeyEvent.KEYCODE_F1 to TerminalKey.F1, KeyEvent.KEYCODE_F2 to TerminalKey.F2, KeyEvent.KEYCODE_F3 to TerminalKey.F3,
            KeyEvent.KEYCODE_F4 to TerminalKey.F4, KeyEvent.KEYCODE_F5 to TerminalKey.F5, KeyEvent.KEYCODE_F6 to TerminalKey.F6,
            KeyEvent.KEYCODE_F7 to TerminalKey.F7, KeyEvent.KEYCODE_F8 to TerminalKey.F8, KeyEvent.KEYCODE_F9 to TerminalKey.F9,
            KeyEvent.KEYCODE_F10 to TerminalKey.F10, KeyEvent.KEYCODE_F11 to TerminalKey.F11, KeyEvent.KEYCODE_F12 to TerminalKey.F12,
        )
    }
}
