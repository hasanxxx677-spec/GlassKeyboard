package com.glass.kb
import android.animation.ValueAnimator
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import android.widget.OverScroller
import android.os.SystemClock
import android.view.inputmethod.InputMethodManager
import android.graphics.*
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

class Keyboard : InputMethodService() {
    private lateinit var board: Board
    private val ui = Handler(Looper.getMainLooper())
    override fun onCreateInputView(): View { board = Board(this); return board }
    override fun onStartInputView(i: EditorInfo?, r: Boolean) { board.reset() }

    override fun onUpdateSelection(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int) {
        super.onUpdateSelection(a, b, c, d, e, f)
        if (::board.isInitialized) board.suggest()
    }

    fun secret(): Boolean {
        val t = currentInputEditorInfo?.inputType ?: return false
        val v = t and InputType.TYPE_MASK_VARIATION
        return v == InputType.TYPE_TEXT_VARIATION_PASSWORD || v == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            v == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            (t and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER && v == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    fun translate() {
        if (secret()) return
        val src = currentInputConnection?.getTextBeforeCursor(240, 0)?.toString() ?: return
        if (src.isBlank()) return
        val pair = if (src.any { it in '\u0600'..'\u06FF' }) "ar|en" else "en|ar"
        board.status = "..."; board.invalidate()
        thread {
            val out = try {
                val u = "https://api.mymemory.translated.net/get?q=" + URLEncoder.encode(src, "UTF-8") +
                    "&langpair=" + URLEncoder.encode(pair, "UTF-8")
                val j = JSONObject(URL(u).readText())
                if (j.optInt("responseStatus") == 200) j.getJSONObject("responseData").getString("translatedText") else null
            } catch (e: Exception) { null }
            ui.post {
                val c = currentInputConnection
                if (out != null && c != null && c.getTextBeforeCursor(src.length, 0)?.toString() == src) {
                    c.beginBatchEdit(); c.deleteSurroundingText(src.length, 0); c.commitText(out, 1); c.endBatchEdit()
                    board.status = "ترجمة"
                } else board.status = "تعذّرت الترجمة، حاول مجدداً"
                board.invalidate()
            }
        }
    }
}

class Key(val id: String, val r: RectF, var press: Float = 0f, var t0: Long = 0L, var tx: Float = 0f, var ty: Float = 0f)

class Board(private val s: Keyboard) : View(s) {
    var status = "ترجمة"
    private var arabic = true
    private var numbers = false
    private var shift = false
    private var emoji = false
    private var tab = 1
    private var intro = 1f
    private var held = false
    private var startX = 0f
    private var popAt = 0L
    private var tabX = 0f
    private var opening: ValueAnimator? = null
    private val clip = Path()
    private val pool = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
    private val tapSound = tone("tap", 1750.0, 300.0)
    private val delSound = tone("del", 1250.0, 260.0)
    private val modSound = tone("mod", 950.0, 240.0)

    private fun tone(name: String, f: Double, decay: Double): Int {
        val n = 700
        val b = java.nio.ByteBuffer.allocate(44 + n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray()).putInt(16)
        b.putShort(1).putShort(1).putInt(44100).putInt(88200).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(n * 2)
        val rnd = java.util.Random(5)
        var low = 0.0
        for (i in 0 until n) {
            val t = i / 44100.0
            val noise = rnd.nextDouble() * 2 - 1
            low += .35 * (noise - low)
            val v = (kotlin.math.sin(6.2832 * f * t) * .45 + low * .7 * kotlin.math.exp(-t * 700)) *
                kotlin.math.exp(-t * decay) * minOf(1.0, i / 12.0)
            b.putShort((v.coerceIn(-1.0, 1.0) * 24000).toInt().toShort())
        }
        val file = java.io.File(s.cacheDir, "$name.wav")
        file.writeBytes(b.array())
        return pool.load(file.path, 1)
    }

    private val prefs = s.getSharedPreferences("kb", Context.MODE_PRIVATE)
    private var sugg = listOf<String>()
    private var clipMode = false
    private var opened = false
    private val clips = mutableListOf<String>()
    private val common = ("السلام عليكم ورحمة الله مرحبا اهلا كيف حالك الحمد لله شكرا تمام ماشي هلق بدي شو ليش وين متى كيفك منيح كتير شوي لسا خلص يعني انا انت هو هي نحن اليوم بكرا مبارح صباح مساء الخير النور حبيبي اخي صديقي ممكن طيب يلا عفوا تكرم ان شاء بس مع على من الى في هذا هاد " +
        "the and you that have for not with this but what hello thanks please good morning night how are yes okay love today tomorrow where when why who can will just like know").split(" ")

    private fun word(): String = s.currentInputConnection?.getTextBeforeCursor(30, 0)?.toString()
        ?.takeLastWhile { it.isLetter() } ?: ""

    private fun near(a: String, b: String): Boolean {
        if (a.length != b.length || a == b) return false
        val diff = a.indices.filter { a[it] != b[it] }
        return diff.size == 1 || (diff.size == 2 && diff[1] == diff[0] + 1 && a[diff[0]] == b[diff[1]] && a[diff[1]] == b[diff[0]])
    }

    fun suggest() {
        val w = if (s.secret()) "" else word()
        sugg = if (w.isEmpty()) emptyList() else {
            val learned = prefs.all.filterKeys { it.startsWith("w:") }.entries
                .sortedByDescending { it.value as? Int ?: 0 }.map { it.key.substring(2) }
            val all = (learned + common).distinct()
            (all.filter { it.startsWith(w, true) && it != w } + all.filter { w.length > 2 && near(w, it) })
                .distinct().take(2).let { listOf(w) + it }
        }
        invalidate()
    }

    private fun learn() {
        val w = word()
        if (w.length > 1 && !s.secret()) prefs.edit().putInt("w:$w", prefs.getInt("w:$w", 0) + 1).apply()
    }

    private fun recents() = (prefs.getString("recent", "") ?: "").split(" ").filter { it.isNotEmpty() }

    private fun remember(e: String) {
        prefs.edit().putString("recent", (listOf(e) + recents().filter { it != e }).take(32).joinToString(" ")).apply()
    }

    private fun grabClip() {
        try {
            val cm = s.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clipData = cm.primaryClip ?: return
            if (clipData.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) return
            val t = clipData.getItemAt(0).coerceToText(s)?.toString() ?: return
            if (t.isBlank()) return
            clips.remove(t); clips.add(0, t)
            while (clips.size > 3) clips.removeAt(clips.size - 1)
        } catch (_: Exception) {}
    }

    private fun click(id: String) {
        val audio = s.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val sound = when (id) {
            "⌫" -> delSound
            "space", "⏎", "⇧", "123", "أب", "abc", "😊", "mic", "tr", "clip", "size" -> modSound
            else -> tapSound
        }
        pool.play(sound, .85f, .85f, 1, 0, 1f)
    }
    private val keys = mutableListOf<Key>()
    private var down: Key? = null
    private val sizes = floatArrayOf(.9f, 1f, 1.1f)
    private var d = resources.displayMetrics.density *
        floatArrayOf(.9f, 1f, 1.1f)[s.getSharedPreferences("kb", Context.MODE_PRIVATE).getInt("size", 1).coerceIn(0, 2)]
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val alt = mapOf("د" to "ذ", "ي" to "ئ", "ا" to "أ", "ل" to "لا", "ى" to "آ", "ه" to "إ")
    private val tabs = listOf("🕘", "😀", "👋", "🐻", "🍔", "⚽", "🚗", "💡", "❤️", "🏳️")
    private val ranges = listOf(
        "1F600-1F64F 1F910-1F92F 1F970-1F97A 1F9D0 1FAE0-1FAE9 1F47B-1F480 1F4A9",
        "1F440-1F478 1F90C-1F90F 1F918-1F91F 1F930-1F93E 1F9B5-1F9BB 1F9D1-1F9DF 1FAF0-1FAF8 270A-270D 261D",
        "1F400-1F43F 1F980-1F9AE 1F330-1F344 1FAB0-1FABF",
        "1F345-1F37F 1F950-1F96F 1F9C0-1F9CB 1FAD0-1FADC",
        "1F380-1F3D3 1F93F-1F94F 1FA70-1FA89 1F3AE-1F3B4",
        "1F680-1F6FF 1F3D4-1F3F0 1F300-1F321 2708 26F5 26FD",
        "1F484-1F4FF 1F507-1F53D 1F56F-1F5FA 1F9E0-1F9FF 1FA90-1FAAF 231A-231B 23F0 260E 2702 270F",
        "2763-2764 1F9E1 1F90D-1F90E 1FA75-1FA77 1F493-1F49F 2600-2604 2614-2615 2648-2653 267B 267F 26A0-26A1 26AA-26AB 26D4 2705 2714 2716 2728 274C 274E 2753-2757 2795-2797 2B05-2B07 2B1B-2B1C 2B50 2B55 1F7E0-1F7EB 1F6AB"
    )
    private val cache = HashMap<Int, List<String>>()
    private val scroller = OverScroller(s)
    private var velocity: VelocityTracker? = null
    private var scroll = 0f
    private var inGrid = false
    private var dragging = false
    private var gridY = 0f
    private var gridStart = 0f
    private var picked = -1
    private val gridTop get() = 48 * d
    private val gridBottom get() = 216 * d

    private fun emojis(tabIndex: Int): List<String> = if (tabIndex == 0) recents() else cache.getOrPut(tabIndex) {
        val t = tabIndex - 1
        val test = Paint()
        if (t == ranges.size) {
            val flags = mutableListOf<String>()
            for (a in 0x1F1E6..0x1F1FF) for (b in 0x1F1E6..0x1F1FF) {
                val f = String(Character.toChars(a)) + String(Character.toChars(b))
                if (test.hasGlyph(f)) flags.add(f)
            }
            flags
        } else {
            val out = LinkedHashSet<String>()
            for (part in ranges[t].split(" ")) {
                val ends = part.split("-").map { it.toInt(16) }
                for (cp in ends.first()..ends.last()) {
                    var e = String(Character.toChars(cp))
                    if (Build.VERSION.SDK_INT >= 28) {
                        if (!UCharacter.hasBinaryProperty(cp, UProperty.EMOJI)) continue
                        if (!UCharacter.hasBinaryProperty(cp, UProperty.EMOJI_PRESENTATION)) e += "\uFE0F"
                    }
                    if (test.hasGlyph(e)) out.add(e)
                }
            }
            out.toList()
        }
    }

    private fun maxScroll() = (((emojis(tab).size + 7) / 8) * 42 * d - (gridBottom - gridTop)).coerceAtLeast(0f)

    private fun gridTouch(e: MotionEvent): Boolean {
        val action = e.actionMasked
        if (action == MotionEvent.ACTION_DOWN && emoji && e.y >= gridTop && e.y < gridBottom) {
            release()
            inGrid = true
            dragging = !scroller.isFinished
            scroller.forceFinished(true)
            gridY = e.y; gridStart = scroll
            val i = ((e.y - gridTop + scroll) / (42 * d)).toInt() * 8 + (e.x / (width / 8f)).toInt().coerceIn(0, 7)
            picked = if (!dragging && i < emojis(tab).size) i else -1
            velocity = VelocityTracker.obtain().apply { addMovement(e) }
            invalidate()
            return true
        }
        if (!inGrid) return false
        velocity?.addMovement(e)
        if (action == MotionEvent.ACTION_MOVE) {
            if (kotlin.math.abs(e.y - gridY) > 8 * d) { dragging = true; picked = -1 }
            if (dragging) scroll = (gridStart - (e.y - gridY)).coerceIn(0f, maxScroll())
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (action == MotionEvent.ACTION_UP && picked >= 0) {
                click("emoji")
                val chosen = emojis(tab)[picked]
                s.currentInputConnection?.commitText(chosen, 1)
                remember(chosen)
            } else if (dragging) {
                velocity?.computeCurrentVelocity(1000)
                val vy = velocity?.yVelocity ?: 0f
                scroller.fling(0, scroll.toInt(), 0, -vy.toInt(), 0, 0, 0, maxScroll().toInt())
            }
            velocity?.recycle(); velocity = null
            inGrid = false; picked = -1
        }
        invalidate()
        return true
    }

    private val repeat = object : Runnable {
        override fun run() { s.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL); postDelayed(this, 60) }
    }
    private val longPress = Runnable {
        val a = alt[down?.id]
        if (a != null) { held = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); invalidate() }
    }

    fun reset() { status = "ترجمة"; emoji = false; numbers = false; clipMode = false; opened = false; grabClip(); build(); suggest() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (326 * d).toInt())
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = build()

    private fun add(id: String, l: Float, t: Float, r: Float, b: Float) { keys.add(Key(id, RectF(l, t, r, b))) }

    fun build() {
        keys.clear()
        if (width == 0) return
        val w = width.toFloat()
        val rh = 56 * d
        val top = 48 * d
        val bottom = top + 3 * rh
        if (clipMode) {
            clips.forEachIndexed { i, _ -> add("c$i", 8 * d, top + i * rh, w - 8 * d, top + (i + 1) * rh) }
            add("abc", 8 * d, bottom, w * .48f, bottom + rh)
            add("wipe", w * .52f, bottom, w - 8 * d, bottom + rh)
        } else if (emoji) {
            val cell = w / tabs.size
            tabs.forEachIndexed { i, _ -> add("tab$i", cell * i, 4 * d, cell * (i + 1), 42 * d) }
            add("abc", 0f, bottom, w * .22f, bottom + rh)
            add("space", w * .22f, bottom, w * .78f, bottom + rh)
            add("⌫", w * .78f, bottom, w, bottom + rh)
        } else {
            val rows = when {
                numbers -> listOf("1234567890", "-/:;()$&@\"", ".,?!'؟،_+")
                arabic -> listOf("ضصثقفغعهخحج", "شسيبلاتنمكط", "ءؤرىةوزظد")
                else -> listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
            }.map { row -> row.map { it.toString() } }
            val unit = (w - 4 * d) / if (arabic || numbers) 11f else 10f
            rows.forEachIndexed { i, row ->
                val y = top + i * rh
                var x = (w - unit * row.size) / 2
                if (i == 2) {
                    val side = if (arabic || numbers) unit * 1.45f else w * .125f
                    if (!arabic && !numbers) add("⇧", 2 * d, y, 2 * d + side, y + rh)
                    add("⌫", w - 2 * d - side, y, w - 2 * d, y + rh)
                    if (arabic || numbers) x = 2 * d
                }
                for (k in row) { add(k, x, y, x + unit, y + rh); x += unit }
            }
            add(if (numbers) "أب" else "123", 2 * d, bottom, w * .255f, bottom + rh)
            add("space", w * .255f, bottom, w * .745f, bottom + rh)
            add("⏎", w * .745f, bottom, w - 2 * d, bottom + rh)
        }
        if (!emoji) {
            if (!clipMode) for (i in 0..2) add("s$i", 104 * d + i * (w - 166 * d) / 3, 6 * d, 104 * d + (i + 1) * (w - 166 * d) / 3, 42 * d)
            add("size", 58 * d, 2 * d, 100 * d, 44 * d)
            add("tr", 4 * d, 2 * d, 60 * d, 44 * d)
            add("clip", w - 60 * d, 2 * d, w - 4 * d, 44 * d)
        }
        add("😊", 0f, bottom + rh, w * .25f, height.toFloat())
        add("mic", w * .75f, bottom + rh, w, height.toFloat())

        opening?.cancel()
        opening = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 620
            addUpdateListener { intro = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun text(c: Canvas, t: String, x: Float, y: Float, size: Float, color: Int) {
        paint.color = color; paint.textSize = size
        c.drawText(t, x, y - (paint.ascent() + paint.descent()) / 2, paint)
    }

    private fun icon(c: Canvas, id: String, x: Float, y: Float) {
        paint.color = Color.WHITE
        paint.strokeWidth = 1.8f * d; paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND
        paint.style = Paint.Style.STROKE
        val p = Path()
        fun m(a: Float, b: Float) = p.moveTo(x + a * d, y + b * d)
        fun l(a: Float, b: Float) = p.lineTo(x + a * d, y + b * d)
        when (id) {
            "⇧" -> {
                m(0f, -10f); l(10f, 0f); l(5f, 0f); l(5f, 8f); l(-5f, 8f); l(-5f, 0f); l(-10f, 0f); p.close()
                if (shift) paint.style = Paint.Style.FILL_AND_STROKE
            }
            "⌫" -> {
                // شكل أنظف ومتوازن مع باقي الأزرار
                m(-11.5f, 0f); l(-5f, -7.5f); l(10.5f, -7.5f); l(10.5f, 7.5f); l(-5f, 7.5f); p.close()
                m(-0.5f, -3.2f); l(5.5f, 3.2f); m(5.5f, -3.2f); l(-0.5f, 3.2f)
            }
            "size" -> {
                m(-9f, 9f); l(9f, -9f); m(1f, -9f); l(9f, -9f); l(9f, -1f); m(-9f, 1f); l(-9f, 9f); l(-1f, 9f)
            }
            "tr" -> {
                p.addCircle(x, y, 10 * d, Path.Direction.CW)
                p.addOval(x - 4.5f * d, y - 10 * d, x + 4.5f * d, y + 10 * d, Path.Direction.CW)
                m(-10f, 0f); l(10f, 0f)
            }
            "clip" -> {
                p.addRoundRect(x - 8 * d, y - 8 * d, x + 8 * d, y + 11 * d, 3 * d, 3 * d, Path.Direction.CW)
                p.addRoundRect(x - 4 * d, y - 11 * d, x + 4 * d, y - 5 * d, 2 * d, 2 * d, Path.Direction.CW)
                m(-4f, 0f); l(4f, 0f); m(-4f, 5f); l(2f, 5f)
            }
            "⏎" -> { m(2f, -8f); l(10f, -8f); l(10f, 3f); l(-10f, 3f); m(-5f, -2f); l(-10f, 3f); l(-5f, 8f) }
            "mic" -> {
                paint.strokeWidth = 2.4f * d
                p.addArc(x - 9 * d, y - 9 * d, x + 9 * d, y + 7 * d, 0f, 180f)
                m(0f, 7f); l(0f, 13f); m(-7f, 13f); l(7f, 13f)
            }
        }
        c.drawPath(p, paint)
        paint.style = Paint.Style.FILL
        if (id == "mic") c.drawRoundRect(x - 4.5f * d, y - 14 * d, x + 4.5f * d, y + 2 * d, 4.5f * d, 4.5f * d, paint)
        if (id == "😊") {
            c.drawCircle(x, y, 13 * d, paint)
            paint.color = Color.parseColor("#1F1F1F")
            c.drawCircle(x - 4.5f * d, y - 4 * d, 2 * d, paint)
            c.drawCircle(x + 4.5f * d, y - 4 * d, 2 * d, paint)
            c.drawArc(x - 8 * d, y - 6 * d, x + 8 * d, y + 9 * d, 0f, 180f, true, paint)
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val now = SystemClock.uptimeMillis()
        var moving = false
        val round = 46 * d
        val rise = 1 - (intro / .6f).coerceIn(0f, 1f)
        c.save()
        if (!opened) { c.translate(0f, rise * rise * rise * 60 * d); if (intro >= 1f) opened = true }
        paint.style = Paint.Style.FILL
        paint.color = Color.BLACK
        paint.shader = LinearGradient(0f, 0f, 0f, h, Color.parseColor("#141416"), Color.parseColor("#050506"), Shader.TileMode.CLAMP)
        c.drawRoundRect(0f, 0f, w, h + round, round, round, paint)
        // لمعة ناعمة على حواف الكيبورد فقط
        paint.style = Paint.Style.STROKE; paint.strokeWidth = d
        paint.shader = LinearGradient(0f, 0f, 0f, h,
            intArrayOf(Color.parseColor("#48FFFFFF"), Color.parseColor("#12FFFFFF"), Color.parseColor("#08FFFFFF")),
            null, Shader.TileMode.CLAMP)
        c.drawRoundRect(d / 2, d / 2, w - d / 2, h + round, round, round, paint)
        paint.shader = null; paint.style = Paint.Style.FILL

        if (!emoji && status != "ترجمة") {
            text(c, if (status == "...") "جارٍ الترجمة…" else status, w / 2, 23 * d, 13 * d, Color.parseColor("#B0FFFFFF"))
        }

        if (emoji) {
            if (scroller.computeScrollOffset()) { scroll = scroller.currY.toFloat(); moving = true }
            val list = emojis(tab)
            val cw = w / 8
            val ch = 42 * d
            c.save(); c.clipRect(0f, gridTop, w, gridBottom)
            var i = (scroll / ch).toInt() * 8
            while (i < list.size) {
                val y = gridTop + (i / 8) * ch - scroll
                if (y > gridBottom) break
                val x = (i % 8) * cw
                if (i == picked) {
                    paint.color = Color.parseColor("#28FFFFFF")
                    c.drawRoundRect(x + 3 * d, y + 2 * d, x + cw - 3 * d, y + ch - 2 * d, 14 * d, 14 * d, paint)
                }
                text(c, list[i], x + cw / 2, y + ch / 2, 27 * d, Color.WHITE)
                i++
            }
            c.restore()
        }

        for (k in keys) {
            val r = RectF(k.r)
            val press = k.press.coerceIn(0f, 1f)
            if (k.id.length == 2 && k.id[0] == 's' && k.id[1].isDigit()) {
                val word = sugg.getOrNull(k.id[1] - '0')
                if (word != null && status == "ترجمة") {
                    if (press > 0f) {
                        paint.color = Color.argb((45 * press).toInt(), 255, 255, 255)
                        c.drawRoundRect(r, 8 * d, 8 * d, paint)
                    }
                    text(c, word.take(12), r.centerX(), r.centerY(), 16 * d, Color.WHITE)
                }
                continue
            }
            val dist = kotlin.math.abs(k.r.centerX() - w / 2) / w
            val q = ((intro - (k.r.top / h) * .28f - dist * .3f) / .55f).coerceIn(0f, 1f)
            val ease = 1 - (1 - q) * (1 - q) * (1 - q)
            r.offset(0f, (1 - ease) * 26 * d)
            r.inset(r.width() * .12f * (1 - ease), r.height() * .12f * (1 - ease))
            val x = r.centerX()
            val y = r.centerY()
            val white = Color.argb((255 * ease).toInt(), 255, 255, 255)

            if (k.id.startsWith("tab")) {
                if (k.id == "tab$tab") {
                    tabX = if (tabX == 0f) x else tabX + (x - tabX) * .25f
                    if (kotlin.math.abs(x - tabX) > 1f) moving = true
                    paint.color = Color.parseColor("#26FFFFFF")
                    c.drawCircle(tabX, y, 18 * d, paint)
                }
                text(c, tabs[k.id.substring(3).toInt()], x, y, 19 * d, Color.WHITE)
                continue
            }
            if (k.id == "tr" || k.id == "size" || k.id == "clip" || k.id == "😊" || k.id == "mic") {
                c.save(); c.scale(1 - .12f * press, 1 - .12f * press, x, y)
                icon(c, k.id, x, y)
                c.restore()
                continue
            }

            if (clipMode && k.id.length == 2 && k.id[0] == 'c') {
                r.inset(0f, 4 * d)
                paint.color = Color.argb((255 * ease).toInt(), 38, 38, 42)
                c.drawRoundRect(r, 10 * d, 10 * d, paint)
                val t = clips.getOrNull(k.id[1] - '0')?.replace('\n', ' ') ?: ""
                text(c, if (t.length > 34) t.take(34) + "…" else t, x, y, 15 * d, white)
                continue
            }
            r.inset(2.5f * d, 4.5f * d)
            r.inset(1.5f * d * press, 1.5f * d * press)
            val side = k.id in listOf("⇧", "⌫", "⏎", "123", "أب", "abc", "wipe")
            val base = if (side) 23 else 40
            val shade = base + (34 * press).toInt()
            paint.color = Color.argb((255 * ease).toInt(), shade, shade, shade + 3)
            c.drawRoundRect(r, 7 * d, 7 * d, paint)

            if (k.id == "⇧" || k.id == "⌫" || k.id == "⏎") { icon(c, k.id, x, y); continue }
            if (k.id == "space") {
                text(c, if (arabic) "العربية" else "English", x, y, 12 * d, Color.parseColor("#66FFFFFF"))
                continue
            }
            val label = when {
                k.id == "abc" -> if (arabic) "أب" else "ABC"
                k.id == "wipe" -> "مسح الحافظة"
                shift -> k.id.uppercase()
                else -> k.id
            }
            text(c, label, x, y, (if (label.length > 1) 16 else 22) * d, white)
            alt[k.id]?.let { text(c, it, r.right - 6 * d, r.top + 8 * d, 8.5f * d, Color.parseColor("#80FFFFFF")) }
        }

        if (clipMode && clips.isEmpty()) text(c, "الحافظة فاضية، انسخ شي أولاً", w / 2, 130 * d, 15 * d, Color.parseColor("#80FFFFFF"))

        val k = down
        if (k != null && k.id.length == 1 && k.id !in listOf("⌫", "⇧", "⏎")) {
            val q = ((now - popAt) / 120f).coerceIn(0f, 1f)
            if (q < 1f) moving = true
            val scale = .6f + .4f * q + .14f * kotlin.math.sin(q * 3.1416f)
            val cx = k.r.centerX().coerceIn(28 * d, w - 28 * d)
            val t = (k.r.top - 46 * d).coerceAtLeast(2 * d)
            val pop = RectF(cx - 24 * d, t, cx + 24 * d, t + 48 * d)
            c.save(); c.scale(scale, scale, cx, pop.bottom)
            paint.color = Color.parseColor("#3C3C40")
            c.drawRoundRect(pop, 10 * d, 10 * d, paint)
            val label = if (held) alt[k.id] ?: k.id else if (shift) k.id.uppercase() else k.id
            text(c, label, cx, pop.centerY(), 28 * d, Color.WHITE)
            c.restore()
        }
        c.restore()
        if (moving) postInvalidateOnAnimation()
    }

    private fun voice() {
        val imm = s.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val v = imm.enabledInputMethodList.firstOrNull { it.id.contains("voice", true) || it.id.contains("googlequicksearchbox") }
        if (v != null && Build.VERSION.SDK_INT >= 28) s.switchInputMethod(v.id)
        else { status = "الإملاء الصوتي غير متاح"; invalidate() }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (gridTouch(e)) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                release()
                val x = e.getX(e.actionIndex); val y = e.getY(e.actionIndex)
                val k = keys.firstOrNull { it.r.contains(x, y) } ?: return true
                down = k; k.press = 1f; held = false; startX = x
                popAt = SystemClock.uptimeMillis(); k.t0 = popAt; k.tx = x; k.ty = y
                click(k.id)
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (k.id == "⌫") { s.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL); postDelayed(repeat, 400) }
                else if (alt.containsKey(k.id)) postDelayed(longPress, 320)
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                if (down?.id == "space" && kotlin.math.abs(e.x - startX) > 50 * d) {
                    down?.press = 0f; down = null
                    arabic = !arabic; shift = false; build()
                } else release()
            }
            MotionEvent.ACTION_CANCEL -> { down?.press = 0f; down = null; removeCallbacks(repeat); removeCallbacks(longPress); invalidate() }
        }
        return true
    }

    private fun release() {
        val k = down ?: return
        down = null; removeCallbacks(repeat); removeCallbacks(longPress)
        ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 280
            interpolator = OvershootInterpolator(2.2f)
            addUpdateListener { k.press = it.animatedValue as Float; invalidate() }
            start()
        }
        val c = s.currentInputConnection ?: return
        when {
            k.id == "⌫" -> {}
            k.id == "⇧" -> { shift = !shift; invalidate() }
            k.id == "mic" -> voice()
            k.id == "tr" -> s.translate()
            k.id == "clip" -> { clipMode = !clipMode; if (clipMode) grabClip(); build() }
            k.id == "size" -> {
                val next = (prefs.getInt("size", 1) + 1) % 3
                prefs.edit().putInt("size", next).apply()
                d = resources.displayMetrics.density * sizes[next]
                status = listOf("حجم صغير", "حجم متوسط", "حجم كبير")[next]
                requestLayout(); build()
                postDelayed({ status = "ترجمة"; invalidate() }, 1200)
            }
            k.id == "wipe" -> {
                clips.clear()
                if (Build.VERSION.SDK_INT >= 28) (s.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).clearPrimaryClip()
                build()
            }
            clipMode && k.id.length == 2 && k.id[0] == 'c' -> {
                clips.getOrNull(k.id[1] - '0')?.let { c.commitText(it, 1) }
                clipMode = false; build()
            }
            k.id.length == 2 && k.id[0] == 's' && k.id[1].isDigit() -> {
                val chosen = sugg.getOrNull(k.id[1] - '0')
                if (chosen != null && status == "ترجمة") {
                    c.beginBatchEdit(); c.deleteSurroundingText(word().length, 0); c.commitText(chosen, 1)
                    learn(); c.commitText(" ", 1); c.endBatchEdit()
                }
            }
            k.id == "123" || k.id == "أب" -> { numbers = !numbers; build() }
            k.id == "😊" -> { emoji = !emoji; clipMode = false; build() }
            k.id == "abc" -> { emoji = false; clipMode = false; build() }
            k.id.startsWith("tab") -> { tab = k.id.substring(3).toInt(); scroll = 0f; scroller.forceFinished(true); invalidate() }
            k.id == "space" -> { learn(); c.commitText(" ", 1) }
            k.id == "⏎" -> if (!s.sendDefaultEditorAction(true)) s.sendKeyChar('\n')
            else -> {
                val t = if (held) alt[k.id] ?: k.id else if (shift) k.id.uppercase() else k.id
                c.commitText(t, 1)
                if (shift) { shift = false; invalidate() }
            }
        }
    }
}
