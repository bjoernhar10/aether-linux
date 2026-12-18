package org.aetherlinux.ui.desktop

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import org.aetherlinux.desktop.TouchMode
import org.aetherlinux.engine.desktop.Viewport
import org.aetherlinux.engine.desktop.vnc.Framebuffer
import org.aetherlinux.engine.desktop.vnc.KeyTranslator
import org.aetherlinux.engine.desktop.vnc.Keysyms
import org.aetherlinux.engine.desktop.vnc.RfbClient
import org.aetherlinux.engine.desktop.vnc.ScrollAccumulator

/**
 * Integrierter VNC-Viewer der Desktop-Sitzung (ADR-030/031).
 *
 * - Zeichnet den Framebuffer eingepasst (Seitenverhältnis bleibt), optional
 *   gezoomt; den Linux-Mauszeiger zeichnet die App selbst (Cursor-Pseudo-Kodierung).
 * - Touch: [TouchMode.DIRECT] (Tippen = Linksklick an der Stelle, langes
 *   Drücken oder Zwei-Finger-Tippen = Rechtsklick, Ziehen = Ziehen mit
 *   gedrückter Taste, zwei Finger = Scrollen, Spreizen = Zoom) oder
 *   [TouchMode.TRACKPAD] (relativer Zeiger).
 * - Maus und Trackpad: absolute Position, alle Tasten, Mausrad und
 *   Zwei-Finger-Wischen (Android 14+ meldet es als Geste).
 * - Physische Tastatur über [KeyTranslator]; Bildschirmtastatur über eine
 *   eigene InputConnection.
 * - Zwischenablage in beide Richtungen (UTF-8 über Extended Clipboard).
 * - Dynamische Auflösung: Größenänderungen der Ansicht werden (verzögert)
 *   als SetDesktopSize an den Server gemeldet.
 * - Geringe Latenz (ADR-045): ungepufferte Eingabe, Zeigerbewegungen werden zusammengefasst,
 *   solange noch eine gesendet wird; Bild der Plasma-Brücke über Shared Memory.
 * - Maus fangen ([mouseCapture]): Pointer Capture, relative Bewegungen; Strg+Alt gibt frei.
 */
@SuppressLint("ViewConstructor")
class DesktopView(context: Context) : View(context) {

    /** Zustand der Verbindung (immer auf dem Main-Thread gemeldet). */
    var onStatus: (VncConnection.Status) -> Unit = {}

    /** Wunschgröße des Desktops für eine Ansichtsgröße; null = keine Anpassung. */
    var desiredSize: (widthPx: Int, heightPx: Int) -> Pair<Int, Int>? = { _, _ -> null }

    var touchMode: TouchMode = TouchMode.DIRECT

    /** Bild beim Skalieren glätten (Einstellung Bildqualität). */
    var smoothScaling: Boolean = true
        set(value) { field = value; invalidate() }

    /** Maus fangen: relative Bewegungen ohne Android-Zeiger (Pointer Capture). */
    var mouseCapture: Boolean = false
        set(value) {
            field = value
            updateCapture()
        }

    /** Pointer Capture wurde vom System beendet (z. B. Fokusverlust, Strg+Alt). */
    var onCaptureLost: () -> Unit = {}

    /** Eingerastete Sondertasten der Sondertastenleiste (Keysyms). */
    private val stickyModifiers = LinkedHashSet<Int>()
    var onStickyChanged: (Set<Int>) -> Unit = {}

    /** Desktop-Größe hat sich geändert (Main-Thread). */
    var onFrameSize: (Int, Int) -> Unit = { _, _ -> }

    private var connection: VncConnection? = null
    @Volatile private var client: RfbClient? = null
    @Volatile private var framebuffer: Framebuffer? = null

    private var bitmap: Bitmap? = null
    private val dirtyLock = Any()
    private var dirty: RfbClient.Rect? = null
    private var viewport: Viewport? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    private var cursor: Bitmap? = null
    private var cursorHotX = 0
    private var cursorHotY = 0

    /** Zeigerposition und gedrückte Tasten (Desktop-Koordinaten, RFB-Bitmaske). */
    private var pointerX = 0
    private var pointerY = 0
    private var buttons = 0

    private val keys = KeyTranslator { accent, c -> KeyEvent.getDeadChar(accent, c) }
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    /** Zuletzt synchronisierter Text, verhindert Ping-Pong zwischen beiden Seiten. */
    private var lastClipboard: String? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(Color.BLACK)
    }

    // ---- Verbindung -----------------------------------------------------------------------

    fun connect(socket: File, password: String) {
        disconnect()
        val conn = VncConnection(socket, password, rfbListener, File(socket.parentFile, SHM_FILE)) { status ->
            post {
                when (status) {
                    is VncConnection.Status.Connected -> {
                        client = status.client
                        framebuffer = status.client.framebuffer
                        pushClipboard()
                        scheduleResize()
                        updateCapture()
                        if (Build.VERSION.SDK_INT >= 30) requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_POINTER)
                    }
                    is VncConnection.Status.Disconnected -> {
                        client = null
                    }
                    VncConnection.Status.Connecting -> Unit
                }
                onStatus(status)
            }
        }
        connection = conn
        conn.start()
    }

    fun disconnect() {
        releaseInput()
        connection?.close()
        connection = null
        client = null
    }

    private val rfbListener = object : RfbClient.Listener {
        override fun onFramebufferResized(width: Int, height: Int) {
            post {
                framebuffer = client?.framebuffer ?: framebuffer
                viewport = null
                onFrameSize(width, height)
                invalidate()
            }
        }

        override fun onFrame(dirty: RfbClient.Rect) {
            synchronized(dirtyLock) { this@DesktopView.dirty = dirty.union(this@DesktopView.dirty) }
            postInvalidateOnAnimation()
        }

        override fun onCursor(cursor: RfbClient.RemoteCursor) {
            val bmp = if (cursor.width > 0 && cursor.height > 0) {
                Bitmap.createBitmap(cursor.pixels, cursor.width, cursor.height, Bitmap.Config.ARGB_8888)
            } else null
            post {
                this@DesktopView.cursor = bmp
                cursorHotX = cursor.hotX
                cursorHotY = cursor.hotY
                invalidate()
            }
        }

        override fun onClipboard(text: String) {
            post {
                // Unveränderter Text: kein erneutes setPrimaryClip (löst sonst Listener und Hinweis-Toast aus).
                if (text == lastClipboard) return@post
                lastClipboard = text
                clipboard?.setPrimaryClip(ClipData.newPlainText("Aether Linux", text))
            }
        }

        override fun onDesktopResizeSupported() {
            post { scheduleResize() }
        }
    }

    // ---- Zeichnen -------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        val fb = framebuffer ?: return
        val bmp: Bitmap
        synchronized(fb.lock) {
            var b = bitmap
            var region = synchronized(dirtyLock) { dirty.also { dirty = null } }
            if (b == null || b.width != fb.width || b.height != fb.height) {
                b?.recycle()
                b = Bitmap.createBitmap(fb.width, fb.height, Bitmap.Config.ARGB_8888)
                bitmap = b
                viewport = null
                region = RfbClient.Rect(0, 0, fb.width, fb.height)
            }
            if (region != null) {
                val x = region.x.coerceIn(0, fb.width)
                val y = region.y.coerceIn(0, fb.height)
                val w = minOf(region.width, fb.width - x)
                val h = minOf(region.height, fb.height - y)
                if (w > 0 && h > 0) b.setPixels(fb.pixels, y * fb.width + x, fb.width, x, y, w, h)
            }
            bmp = b
        }
        val v = currentViewport() ?: return
        canvas.save()
        canvas.translate(v.left, v.top)
        canvas.scale(v.scale, v.scale)
        paint.isFilterBitmap = smoothScaling && v.scale != 1f
        canvas.drawBitmap(bmp, 0f, 0f, paint)
        cursor?.let { canvas.drawBitmap(it, (pointerX - cursorHotX).toFloat(), (pointerY - cursorHotY).toFloat(), paint) }
        canvas.restore()
    }

    private fun currentViewport(): Viewport? {
        val fb = framebuffer ?: return null
        val v = viewport
        if (v != null && v.viewWidth == width && v.viewHeight == height && v.frameWidth == fb.width && v.frameHeight == fb.height) return v
        return Viewport(width, height, fb.width, fb.height, v?.zoom ?: 1f, v?.panX ?: 0f, v?.panY ?: 0f).also { viewport = it }
    }

    fun resetZoom() {
        viewport = null
        invalidate()
    }

    /** Zoomstufe um die Bildmitte (1 = eingepasst); bei 1:1 entspricht ein Desktop-Pixel einem Bildpunkt. */
    fun setZoom(zoom: Float) {
        val v = currentViewport() ?: return
        viewport = v.zoomed(zoom / v.zoom, width / 2f, height / 2f)
        invalidate()
    }

    /** Zoom, bei dem ein Desktop-Pixel genau ein Bildschirmpixel ist (≥ 1). */
    fun pixelExactZoom(): Float {
        val v = currentViewport() ?: return 1f
        return (v.zoom / v.scale).coerceAtLeast(1f)
    }

    // ---- Dynamische Auflösung ---------------------------------------------------------------

    private val resizeRunnable = Runnable {
        val c = client ?: return@Runnable
        if (!c.desktopResizeSupported || width <= 0 || height <= 0) return@Runnable
        val (w, h) = desiredSize(width, height) ?: return@Runnable
        val fb = framebuffer ?: return@Runnable
        if (w != fb.width || h != fb.height) send { c.requestDesktopSize(w, h) }
    }

    private fun scheduleResize() {
        removeCallbacks(resizeRunnable)
        postDelayed(resizeRunnable, RESIZE_DELAY_MS)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewport = null
        scheduleResize()
    }

    /** Für geänderte Einstellungen (Skalierung, Auflösungsgrenze). */
    fun requestResize() = scheduleResize()

    // ---- Zeiger ---------------------------------------------------------------------------

    private val pointerLock = Any()
    /** Noch nicht gesendetes Zeigerereignis [Tasten, x, y]; Bewegungen ohne Tastenwechsel werden darin zusammengefasst. */
    private var queuedPointer: IntArray? = null

    private fun sendPointer() {
        val c = client ?: return
        val event = intArrayOf(buttons, pointerX, pointerY)
        synchronized(pointerLock) {
            val queued = queuedPointer
            if (queued != null && queued[0] == event[0]) {
                queued[1] = event[1]; queued[2] = event[2]
            } else {
                queuedPointer = event
                send {
                    val e = synchronized(pointerLock) {
                        if (queuedPointer === event) queuedPointer = null
                        event.copyOf()
                    }
                    c.sendPointer(e[0], e[1], e[2])
                }
            }
        }
        if (cursor != null) invalidate()
    }

    private fun moveTo(viewX: Float, viewY: Float) {
        val v = currentViewport() ?: return
        pointerX = v.toFrameX(viewX)
        pointerY = v.toFrameY(viewY)
    }

    private fun click(button: Int) {
        buttons = buttons or button
        sendPointer()
        buttons = buttons and button.inv()
        sendPointer()
    }

    /** Mausrad-Rasten: positiv = hoch bzw. links. */
    private fun wheel(vertical: Int, horizontal: Int) {
        repeat(abs(vertical)) { click(if (vertical > 0) WHEEL_UP else WHEEL_DOWN) }
        repeat(abs(horizontal)) { click(if (horizontal > 0) WHEEL_LEFT else WHEEL_RIGHT) }
    }

    override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): PointerIcon? =
        // Den Linux-Zeiger zeichnet die App; der Android-Zeiger bleibt unsichtbar.
        if (client != null) PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL) else super.onResolvePointerIcon(event, pointerIndex)

    private fun isMouse(event: MotionEvent) =
        event.isFromSource(InputDevice.SOURCE_MOUSE) && event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE

    private fun isTouchpadGesture(event: MotionEvent): Boolean = Build.VERSION.SDK_INT >= 34 &&
        (event.classification == MotionEvent.CLASSIFICATION_TWO_FINGER_SWIPE ||
            event.classification == MotionEvent.CLASSIFICATION_PINCH)

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (client == null) return super.onGenericMotionEvent(event)
        if (!event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) return super.onGenericMotionEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_ENTER -> {
                moveTo(event.x, event.y)
                buttons = mouseButtons(event)
                sendPointer()
            }
            MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> {
                moveTo(event.x, event.y)
                buttons = mouseButtons(event)
                sendPointer()
                if (!hasFocus()) requestFocus()
            }
            MotionEvent.ACTION_SCROLL -> {
                moveTo(event.x, event.y)
                wheel(wheelY.add(event.getAxisValue(MotionEvent.AXIS_VSCROLL)), wheelX.add(-event.getAxisValue(MotionEvent.AXIS_HSCROLL)))
            }
            else -> return super.onGenericMotionEvent(event)
        }
        return true
    }

    private val wheelY = ScrollAccumulator()
    private val wheelX = ScrollAccumulator()

    private fun mouseButtons(event: MotionEvent): Int {
        val s = event.buttonState
        var b = 0
        if (s and (MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_STYLUS_PRIMARY) != 0) b = b or LEFT
        if (s and MotionEvent.BUTTON_TERTIARY != 0) b = b or MIDDLE
        if (s and (MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_STYLUS_SECONDARY) != 0) b = b or RIGHT
        return b
    }

    // ---- Touch ----------------------------------------------------------------------------

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private val tapTimeout = 250L
    private val scrollStep = 24f * resources.displayMetrics.density

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downTime = 0L
    private var dragging = false
    private var longPressed = false
    private var multiTouch = false
    private var multiMoved = false
    private var pinching = false
    private var startSpan = 0f
    private var lastSpan = 0f
    private var lastFocusX = 0f
    private var lastFocusY = 0f
    private var multiStartY = 0f
    private var multiStartX = 0f
    private val touchScroll = ScrollAccumulator()
    private val touchScrollX = ScrollAccumulator()

    private val longPress = Runnable {
        longPressed = true
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        when (touchMode) {
            TouchMode.DIRECT -> {
                moveTo(downX, downY)
                click(RIGHT)
            }
            // Trackpad: langes Drücken hält die linke Taste (Ziehen).
            TouchMode.TRACKPAD -> {
                buttons = buttons or LEFT
                dragging = true
                sendPointer()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (client == null) return super.onTouchEvent(event)
        if (isTouchpadGesture(event)) return touchpadGesture(event)
        if (isMouse(event)) {
            moveTo(event.x, event.y)
            buttons = mouseButtons(event)
            sendPointer()
            if (event.actionMasked == MotionEvent.ACTION_DOWN && !hasFocus()) requestFocus()
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!hasFocus()) requestFocus()
                downX = event.x; downY = event.y
                lastX = event.x; lastY = event.y
                downTime = SystemClock.uptimeMillis()
                dragging = false; longPressed = false; multiTouch = false; multiMoved = false; pinching = false
                postDelayed(longPress, longPressTimeout)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(longPress)
                if (dragging) endDrag()
                if (!multiTouch) {
                    multiTouch = true
                    startSpan = span(event)
                    lastSpan = startSpan
                    lastFocusX = focusX(event); lastFocusY = focusY(event)
                    multiStartY = lastFocusY
                    multiStartX = lastFocusX
                    touchScroll.reset()
                    touchScrollX.reset()
                }
            }
            MotionEvent.ACTION_MOVE -> if (multiTouch) twoFingerMove(event) else oneFingerMove(event)
            MotionEvent.ACTION_POINTER_UP -> Unit
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                val quick = SystemClock.uptimeMillis() - downTime < tapTimeout + longPressTimeout
                when {
                    multiTouch -> if (!multiMoved && quick) { // Zwei-Finger-Tippen = Rechtsklick
                        if (touchMode == TouchMode.DIRECT) moveTo(downX, downY)
                        click(RIGHT)
                    }
                    dragging -> endDrag()
                    !longPressed -> {
                        if (touchMode == TouchMode.DIRECT) moveTo(event.x, event.y)
                        click(LEFT)
                    }
                }
                multiTouch = false
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (dragging) endDrag()
                multiTouch = false
            }
        }
        return true
    }

    private fun oneFingerMove(event: MotionEvent) {
        val dx = event.x - lastX
        val dy = event.y - lastY
        if (!dragging && hypot(event.x - downX, event.y - downY) < touchSlop) return
        removeCallbacks(longPress)
        when (touchMode) {
            TouchMode.DIRECT -> {
                if (!dragging && !longPressed) {
                    moveTo(downX, downY)
                    buttons = buttons or LEFT
                    dragging = true
                    sendPointer()
                }
                moveTo(event.x, event.y)
                sendPointer()
            }
            TouchMode.TRACKPAD -> {
                val v = currentViewport() ?: return
                val speed = TRACKPAD_SPEED / v.scale
                pointerX = (pointerX + dx * speed).toInt().coerceIn(0, v.frameWidth - 1)
                pointerY = (pointerY + dy * speed).toInt().coerceIn(0, v.frameHeight - 1)
                followPointer()
                sendPointer()
            }
        }
        lastX = event.x; lastY = event.y
    }

    private fun twoFingerMove(event: MotionEvent) {
        if (event.pointerCount < 2) return
        val s = span(event)
        val fx = focusX(event)
        val fy = focusY(event)
        if (!pinching && startSpan > 0 && abs(s / startSpan - 1f) > PINCH_THRESHOLD) pinching = true
        if (pinching) {
            val v = currentViewport() ?: return
            viewport = v.zoomed(if (lastSpan > 0) s / lastSpan else 1f, fx, fy).panned(fx - lastFocusX, fy - lastFocusY)
            multiMoved = true
            invalidate()
        } else {
            val dy = fy - lastFocusY
            val dx = fx - lastFocusX
            if (abs(fy - multiStartY) > touchSlop || abs(fx - multiStartX) > touchSlop || multiMoved) {
                multiMoved = true
                if (touchMode == TouchMode.DIRECT) moveTo(fx, fy)
                // Finger nach unten/rechts = Inhalt folgt = Rad hoch/links (natürliches Scrollen)
                wheel(touchScroll.add(dy / scrollStep), touchScrollX.add(dx / scrollStep))
            }
        }
        lastSpan = s
        lastFocusX = fx; lastFocusY = fy
    }

    private fun endDrag() {
        dragging = false
        buttons = buttons and LEFT.inv()
        sendPointer()
    }

    /** Trackpad-Modus mit Zoom: der sichtbare Ausschnitt folgt dem Zeiger. */
    private fun followPointer() {
        val v = currentViewport() ?: return
        if (v.zoom <= 1f) return
        val x = v.toViewX(pointerX)
        val y = v.toViewY(pointerY)
        val margin = 48f
        var dx = 0f
        var dy = 0f
        if (x < margin) dx = margin - x else if (x > width - margin) dx = width - margin - x
        if (y < margin) dy = margin - y else if (y > height - margin) dy = height - margin - y
        if (dx != 0f || dy != 0f) {
            viewport = v.panned(dx, dy)
            invalidate()
        }
    }

    /** Android-14+-Touchpad-Gesten: Zwei-Finger-Wischen = Scrollen, Spreizen = Zoom. */
    private fun touchpadGesture(event: MotionEvent): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        when (event.classification) {
            MotionEvent.CLASSIFICATION_TWO_FINGER_SWIPE -> if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                moveTo(event.x, event.y)
                val dy = event.getAxisValue(MotionEvent.AXIS_GESTURE_SCROLL_Y_DISTANCE)
                val dx = event.getAxisValue(MotionEvent.AXIS_GESTURE_SCROLL_X_DISTANCE)
                // Distanz positiv = Finger nach oben = Inhalt nach oben = Rad runter
                wheel(-wheelY.add(dy / scrollStep), -wheelX.add(dx / scrollStep))
            }
            MotionEvent.CLASSIFICATION_PINCH -> if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                val factor = event.getAxisValue(MotionEvent.AXIS_GESTURE_PINCH_SCALE_FACTOR)
                currentViewport()?.let { viewport = it.zoomed(factor, event.x, event.y); invalidate() }
            }
            else -> Unit
        }
        return true
    }

    private fun span(e: MotionEvent) = if (e.pointerCount < 2) 0f else hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
    private fun focusX(e: MotionEvent) = (0 until minOf(e.pointerCount, 2)).map { e.getX(it) }.average().toFloat()
    private fun focusY(e: MotionEvent) = (0 until minOf(e.pointerCount, 2)).map { e.getY(it) }.average().toFloat()

    // ---- Tastatur -------------------------------------------------------------------------

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = handleKey(event) || super.onKeyDown(keyCode, event)
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = handleKey(event) || super.onKeyUp(keyCode, event)

    @Deprecated("Deprecated in Java")
    override fun onKeyMultiple(keyCode: Int, repeatCount: Int, event: KeyEvent): Boolean {
        val c = client ?: return super.onKeyMultiple(keyCode, repeatCount, event)
        val text = event.characters ?: return super.onKeyMultiple(keyCode, repeatCount, event)
        sendKeys(c, keys.type(text))
        return true
    }

    /** Verarbeitet ein Tastenereignis; false = Android soll es behandeln (z. B. Lautstärke). */
    fun handleKey(event: KeyEvent): Boolean {
        val c = client ?: return false
        if (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_HOME) return false
        // Strg+Alt gibt eine gefangene Maus frei (wie bei virtuellen Maschinen).
        if (mouseCapture && event.action == KeyEvent.ACTION_DOWN && event.isCtrlPressed && event.isAltPressed &&
            event.keyCode in CAPTURE_RELEASE_KEYS
        ) {
            mouseCapture = false
            onCaptureLost()
        }
        val result = when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                val raw = event.getUnicodeChar(characterMeta(event.metaState))
                val dead = raw and KeyCharacterMap.COMBINING_ACCENT != 0
                keys.keyDown(event.keyCode, raw and KeyCharacterMap.COMBINING_ACCENT_MASK, dead)
            }
            KeyEvent.ACTION_UP -> keys.keyUp(event.keyCode)
            else -> null
        } ?: return false
        sendKeys(c, result)
        if (event.action == KeyEvent.ACTION_UP && result.isNotEmpty() && Keysyms.modifier(event.keyCode) == null) releaseSticky()
        return true
    }

    // ---- Sondertastenleiste und Tastenkombinationen ---------------------------------------

    /** Einzelne Taste (Keysym) drücken und loslassen; eingerastete Sondertasten gelten mit. */
    fun pressKey(keysym: Int) {
        val c = client ?: return
        sendKeys(c, listOf(KeyTranslator.Key(keysym, true), KeyTranslator.Key(keysym, false)))
        releaseSticky()
    }

    /** Sondertaste (Strg, Alt, Super, Umschalt) einrasten bzw. lösen. */
    fun toggleModifier(keysym: Int) {
        val c = client ?: return
        val down = stickyModifiers.add(keysym)
        if (!down) stickyModifiers.remove(keysym)
        sendKeys(c, listOf(KeyTranslator.Key(keysym, down)))
        onStickyChanged(stickyModifiers.toSet())
    }

    /** Tastenkombination: alle Tasten nacheinander drücken, in umgekehrter Reihenfolge loslassen. */
    fun sendCombo(vararg keysyms: Int) {
        val c = client ?: return
        sendKeys(c, keysyms.map { KeyTranslator.Key(it, true) } + keysyms.reversed().map { KeyTranslator.Key(it, false) })
    }

    private fun releaseSticky() {
        val c = client ?: return
        if (stickyModifiers.isEmpty()) return
        sendKeys(c, stickyModifiers.map { KeyTranslator.Key(it, false) })
        stickyModifiers.clear()
        onStickyChanged(emptySet())
    }

    /** Metazustand für die Zeichenermittlung: Strg/Meta/linkes Alt entfernen, AltGr behalten. */
    private fun characterMeta(meta: Int): Int {
        var m = meta and (KeyEvent.META_CTRL_MASK or KeyEvent.META_META_MASK).inv()
        m = if (m and KeyEvent.META_ALT_RIGHT_ON != 0) m and KeyEvent.META_ALT_LEFT_ON.inv()
        else m and KeyEvent.META_ALT_MASK.inv()
        return m
    }

    private fun sendKeys(c: RfbClient, list: List<KeyTranslator.Key>) {
        if (list.isEmpty()) return
        send { list.forEach { c.sendKey(it.keysym, it.down) } }
    }

    private fun releaseInput() {
        val c = client ?: return
        releaseSticky()
        val released = keys.releaseAll()
        val hadButtons = buttons != 0
        buttons = 0
        send {
            released.forEach { c.sendKey(it.keysym, it.down) }
            if (hadButtons) c.sendPointer(0, pointerX, pointerY)
        }
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (!gainFocus) releaseInput()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        // Android erlaubt das Lesen der Zwischenablage nur mit Fokus (ab Android 10).
        if (hasWindowFocus) pushClipboard() else releaseInput()
        updateCapture()
    }

    // ---- Maus fangen (Pointer Capture) ------------------------------------------------------

    private fun updateCapture() {
        if (mouseCapture && client != null && hasWindowFocus()) {
            if (!hasPointerCapture()) { requestFocus(); requestPointerCapture() }
        } else if (hasPointerCapture()) {
            releasePointerCapture()
        }
    }

    override fun onPointerCaptureChange(hasCapture: Boolean) {
        super.onPointerCaptureChange(hasCapture)
        if (!hasCapture && mouseCapture && !hasWindowFocus()) return // wird bei Fokus erneut angefordert
        if (!hasCapture && mouseCapture) onCaptureLost()
    }

    /** Relative Mausbewegungen: Zeiger im Desktop verschieben (Geschwindigkeit wie am Bildschirm). */
    override fun onCapturedPointerEvent(event: MotionEvent): Boolean {
        val c = client ?: return false
        if (!event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)) return false
        val v = currentViewport() ?: return true
        when (event.actionMasked) {
            MotionEvent.ACTION_SCROLL ->
                wheel(wheelY.add(event.getAxisValue(MotionEvent.AXIS_VSCROLL)), wheelX.add(-event.getAxisValue(MotionEvent.AXIS_HSCROLL)))
            else -> {
                var dx = event.x
                var dy = event.y
                for (i in 0 until event.historySize) { dx += event.getHistoricalX(i); dy += event.getHistoricalY(i) }
                pointerX = (pointerX + dx / v.scale).toInt().coerceIn(0, v.frameWidth - 1)
                pointerY = (pointerY + dy / v.scale).toInt().coerceIn(0, v.frameHeight - 1)
                buttons = mouseButtons(event)
                followPointer()
                sendPointer()
            }
        }
        return c === client
    }

    // ---- Bildschirmtastatur -----------------------------------------------------------------

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        // TYPE_NULL: die meisten Eingabemethoden senden dann Tastenereignisse.
        outAttrs.inputType = InputType.TYPE_NULL
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                client?.let { sendKeys(it, keys.type(text.toString())) }
                releaseSticky()
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                client?.let { c ->
                    val list = buildList {
                        repeat(beforeLength) { add(KeyTranslator.Key(BACKSPACE, true)); add(KeyTranslator.Key(BACKSPACE, false)) }
                    }
                    sendKeys(c, list)
                }
                return true
            }
        }
    }

    fun toggleSoftKeyboard() {
        requestFocus()
        val imm = context.getSystemService(InputMethodManager::class.java) ?: return
        if (androidx.core.view.ViewCompat.getRootWindowInsets(this)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true) {
            imm.hideSoftInputFromWindow(windowToken, 0)
        } else {
            imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    // ---- Zwischenablage ---------------------------------------------------------------------

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { pushClipboard() }

    /** Android → Linux: aktuellen Text senden, wenn er neu ist. */
    private fun pushClipboard() {
        val c = client ?: return
        val clip = try {
            clipboard?.primaryClip
        } catch (_: SecurityException) {
            null
        } ?: return
        if (clip.itemCount == 0) return
        val text = clip.getItemAt(0).coerceToText(context)?.toString() ?: return
        if (text == lastClipboard) return
        lastClipboard = text
        send { c.sendClipboard(text) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        clipboard?.addPrimaryClipChangedListener(clipListener)
    }

    override fun onDetachedFromWindow() {
        clipboard?.removePrimaryClipChangedListener(clipListener)
        removeCallbacks(resizeRunnable)
        removeCallbacks(longPress)
        disconnect()
        bitmap?.recycle()
        bitmap = null
        super.onDetachedFromWindow()
    }

    // ---- Senden ---------------------------------------------------------------------------

    /**
     * Netzwerkzugriffe sind auf dem Main-Thread verboten; Sendeaufträge laufen
     * geordnet auf einem eigenen Thread.
     */
    private fun send(block: () -> Unit) {
        sender.execute {
            try {
                block()
            } catch (_: java.io.IOException) {
                // Verbindung getrennt: wird über den Status gemeldet.
            }
        }
    }

    // Höchstens ein Thread (Reihenfolge bleibt erhalten), der im Leerlauf endet.
    private val sender = java.util.concurrent.ThreadPoolExecutor(
        0, 1, 10, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue(),
    ) { r -> Thread(r, "aether-vnc-send").apply { isDaemon = true } }

    private companion object {
        const val LEFT = 1
        const val MIDDLE = 2
        const val RIGHT = 4
        const val WHEEL_UP = 8
        const val WHEEL_DOWN = 16
        const val WHEEL_LEFT = 32
        const val WHEEL_RIGHT = 64
        const val BACKSPACE = 0xff08
        const val RESIZE_DELAY_MS = 400L
        const val TRACKPAD_SPEED = 1.5f
        const val PINCH_THRESHOLD = 0.12f
        const val SHM_FILE = "fb.shm"
        val CAPTURE_RELEASE_KEYS = setOf(
            KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT, KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT,
        )
    }
}
