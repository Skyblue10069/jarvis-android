package com.forkedlab.skysurf

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.*
import org.json.JSONObject

@SuppressLint("SetTextI18n")
class MainActivity : Activity() {
    private lateinit var config: Config
    private lateinit var page: LinearLayout
    private lateinit var scroll: ScrollView
    private var more = false
    private val dp get() = resources.displayMetrics.density

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        config = Config(this)
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(16), px(24), px(48)) }
        scroll = ScrollView(this).apply { setBackgroundColor(PAPER); fitsSystemWindows = true; addView(page) }
        window.decorView.setBackgroundColor(PAPER)
        setContentView(scroll)
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(light, light)
    }

    override fun onResume() { super.onResume(); build() }
    override fun onWindowFocusChanged(focus: Boolean) { super.onWindowFocusChanged(focus); if (focus) build() }
    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) = build()

    private class Step(val name: String, val why: String, val done: Boolean, val go: () -> Unit)

    private fun build() {
        // The key field is under More settings, so keep that out of screenshots.
        if (more) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val at = scroll.scrollY
        page.removeAllViews()
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val steps = listOf(
            Step("Microphone", "So Jarvis can hear you", mic) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) },
            Step("Screen control", "So it can tap and type for you", AgentService.me != null) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            Step("AI keys", "Add them on your Jarvis website", config.hasKey) { openSite() },
        )
        val left = steps.count { !it.done }
        val ready = left == 0

        add(text("Jarvis", 28f, INK, true))
        add(text(if (ready) "Ready when you are" else if (left == 1) "1 step left to finish setup" else "$left steps left to finish setup", 15f, SOFT), top = 4)

        val core = Core(this, ready).apply {
            isClickable = true
            contentDescription = if (ready) "Talk to Jarvis" else "Finish setup"
            setOnClickListener {
                val s = AgentService.me
                if (ready && s != null) { moveTaskToBack(true); page.postDelayed({ s.togglePill() }, 400) }
                else steps.firstOrNull { !it.done }?.go?.invoke()
            }
        }
        page.addView(core, LinearLayout.LayoutParams(px(220), px(220)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = px(24); bottomMargin = px(24) })

        if (ready) {
            val command = field("Or type what to do", false)
            command.imeOptions = EditorInfo.IME_ACTION_GO
            command.setOnEditorActionListener { _, _, _ -> send(command.text.toString()); true }
            add(command)
        } else {
            add(text("Setup", 13f, SOFT, true))
            val list = card()
            steps.forEachIndexed { i, s ->
                if (i > 0) list.addView(line())
                list.addView(row(s.name, s.why, if (s.done) "Done" else "Set up", s.done, s.go))
            }
            add(list, top = 8)
        }

        val links = card()
        links.addView(row("Jarvis website", "Chat, agents, keys and skills", "Open", false) { openSite() })
        links.addView(line())
        val inbox = Inbox.me != null
        links.addView(row("Notifications", "Optional. Read and answer messages", if (inbox) "On" else "Turn on", inbox) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) })
        links.addView(line())
        links.addView(row("Newest version", "Download the latest Jarvis", "Get", false) {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/Skyblue10069/jarvis-android/releases/download/android/Jarvis.apk")))
        })
        links.addView(line())
        links.addView(row("More settings", "Better hearing, keys, voice, memory", if (more) "Hide" else "Show", false) { more = !more; build() })
        add(links, top = 24)

        if (more) settings()
        scroll.post { scroll.scrollTo(0, at) }
    }

    private fun settings() {
        add(text("Better hearing: free Groq key", 13f, SOFT, true), top = 24)
        val groq = field(if (config.hasGroq) "Saved. Type a new one to replace it" else "Paste a Groq key", true)
        add(groq, top = 8)
        add(button("Save Groq key") {
            if (groq.text.isNotBlank()) {
                config.groq = groq.text.toString().trim(); Toast.makeText(this, "Key saved", Toast.LENGTH_SHORT).show(); build()
            }
        }, top = 8)
        add(button("Get a free Groq key") {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://console.groq.com/keys")))
        }, top = 8)

        add(text("Claude key, optional", 13f, SOFT, true), top = 24)
        val key = field(if (config.hasClaude) "Saved. Type a new one to replace it" else "Paste a Claude key", true)
        add(key, top = 8)
        add(button("Save key") {
            if (key.text.isNotBlank()) {
                config.apiKey = key.text.toString(); Toast.makeText(this, "Key saved", Toast.LENGTH_SHORT).show(); build()
            }
        }, top = 8)

        add(text("Claude model", 13f, SOFT, true), top = 24)
        add(Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, Config.MODELS)
            setSelection(Config.MODELS.indexOf(config.model).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) { config.model = Config.MODELS[i] }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }, top = 4)

        add(text("Your English accent", 13f, SOFT, true), top = 24)
        add(Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, ACCENTS.map { it.second })
            setSelection(ACCENTS.indexOfFirst { it.first == config.accent }.coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) { config.accent = ACCENTS[i].first }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }, top = 4)

        val options = card()
        options.addView(toggle("Better hearing, uses internet", config.online) { config.online = it })
        options.addView(toggle("Talk back", config.speak) { config.speak = it })
        options.addView(toggle("Listen with the screen off", config.always) { config.always = it })
        options.addView(toggle("Show the stopwatch", config.showClock) { config.showClock = it })
        options.addView(toggle("Old way, one action per picture", config.oldWay) { config.oldWay = it })
        add(options, top = 16)

        add(text("Side button", 13f, SOFT, true), top = 24)
        add(text("In phone settings, set a double press of the side button to open \"Talk to Jarvis\".", 14f, SOFT), top = 4)

        add(text("Memory", 13f, SOFT, true), top = 24)
        val memory = AgentService.me?.memory
        if (memory == null || memory.all.isEmpty()) add(text("Nothing yet. Say \"remember this\" after something works.", 14f, SOFT), top = 4)
        else {
            val notes = card()
            memory.all.reversed().forEach { n ->
                notes.addView(row(if (n.taught) n.steps else n.words, if (n.taught) "You told me" else "Learned", "View", false) {
                    AlertDialog.Builder(this).setMessage(if (n.taught) n.steps else n.words + "\n\n" + n.steps.replace(" ;; ", "\n"))
                        .setPositiveButton("Delete") { _, _ -> memory.drop(n); build() }.setNegativeButton("Keep", null).show()
                })
            }
            add(notes, top = 8)
        }

        add(text("Game voice", 13f, SOFT, true), top = 24)
        add(button("Teach left, right, up, down and stop") {
            val s = AgentService.me
            if (s != null) { moveTaskToBack(true); page.postDelayed(s::teach, 500) }
        }, top = 8)

        add(text("Last runs", 13f, SOFT, true), top = 24)
        val runs = Stopwatch(this).last(5).lines().mapNotNull { l ->
            runCatching { JSONObject(l) }.getOrNull()?.run { "${optString("words")}\ndone in ${optLong("done")} ms, ${optString("result")}" }
        }
        add(text(runs.joinToString("\n\n").ifEmpty { "Nothing yet" }, 14f, SOFT), top = 4)
    }

    private fun send(words: String) {
        val s = AgentService.me
        if (s == null || words.isBlank()) return
        moveTaskToBack(true)
        page.postDelayed({ s.typed(words) }, 500)
    }

    private fun openSite() = startActivity(Intent(this, WebActivity::class.java))

    private fun px(v: Int) = (v * dp).toInt()
    private fun add(v: View, top: Int = 0) = page.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(top) })
    private fun text(t: String, size: Float, c: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(c); if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private fun shape(fill: Int, radius: Int, edge: Int = 0) = GradientDrawable().apply {
        cornerRadius = radius * dp; setColor(fill); if (edge != 0) setStroke(px(1), edge)
    }
    private fun press(under: GradientDrawable) = RippleDrawable(ColorStateList.valueOf(0x2238BDF8), under, under)
    private fun card() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = shape(Color.WHITE, 16, EDGE) }
    private fun line() = View(this).apply {
        setBackgroundColor(EDGE); layoutParams = LinearLayout.LayoutParams(-1, px(1)).apply { marginStart = px(16); marginEnd = px(16) }
    }
    private fun row(title: String, sub: String, action: String, done: Boolean, go: () -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = px(64)
        setPadding(px(16), px(12), px(16), px(12))
        background = press(shape(Color.TRANSPARENT, 16))
        val words = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        words.addView(text(title, 16f, INK, true).apply { maxLines = 2 })
        words.addView(text(sub, 13f, SOFT))
        addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        addView(text(action, 14f, if (done) SOFT else DEEP, true).apply { setPadding(px(12), 0, 0, 0) })
        setOnClickListener { go() }
    }
    private fun field(hintText: String, secret: Boolean) = EditText(this).apply {
        hint = hintText; setHintTextColor(SOFT); setTextColor(INK); textSize = 16f
        background = shape(Color.WHITE, 12, EDGE); setPadding(px(16), px(16), px(16), px(16))
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        if (secret) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    }
    private fun button(t: String, go: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 15f; setTextColor(Color.WHITE); stateListAnimator = null
        minHeight = px(48); background = press(shape(DEEP, 12)); setOnClickListener { go() }
    }
    private fun toggle(t: String, v: Boolean, set: (Boolean) -> Unit) = Switch(this).apply {
        text = t; textSize = 15f; setTextColor(INK); isChecked = v; minHeight = px(56); setPadding(px(16), 0, px(16), 0)
        thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(DEEP, Color.WHITE))
        trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(SKY, SOFT))
        setOnCheckedChangeListener { _, c -> set(c) }
    }

    /** The one bright thing on the screen: Jarvis's core. Rings in sky blue, with what a tap does written in it. */
    private class Core(c: Context, private val ready: Boolean) : View(c) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val x = width / 2f; val y = height / 2f; val r = width / 2f - 4 * d
            p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
            p.color = 0xFFD6EEFB.toInt(); p.strokeWidth = 1 * d; canvas.drawCircle(x, y, r, p)
            p.color = SKY; p.strokeWidth = 4 * d
            for (start in intArrayOf(-80, 40, 160)) canvas.drawArc(x - r, y - r, x + r, y + r, start.toFloat(), 70f, false, p)
            val t = r - 16 * d
            p.color = 0xFF7DD3FC.toInt(); p.strokeWidth = 2 * d
            var a = 0
            while (a < 360) { canvas.drawArc(x - t, y - t, x + t, y + t, a.toFloat(), 2f, false, p); a += 8 }
            p.style = Paint.Style.FILL; p.color = if (ready) DEEP else Color.WHITE
            canvas.drawCircle(x, y, r - 36 * d, p)
            if (!ready) { p.style = Paint.Style.STROKE; p.color = SKY; p.strokeWidth = 2 * d; canvas.drawCircle(x, y, r - 36 * d, p); p.style = Paint.Style.FILL }
            p.color = if (ready) Color.WHITE else DEEP
            p.textAlign = Paint.Align.CENTER; p.textSize = 22 * d; p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            canvas.drawText(if (ready) "Talk" else "Set up", x, y - (p.ascent() + p.descent()) / 2, p)
        }
    }

    private companion object {
        val ACCENTS = listOf("en-US" to "American", "en-GB" to "British", "en-NG" to "Nigerian, West African", "en-ZA" to "South African", "en-IN" to "Indian")
        const val PAPER = 0xFFF5FAFE.toInt()
        const val INK = 0xFF0C2A43.toInt()
        const val SOFT = 0xFF52687A.toInt()
        const val EDGE = 0xFFDCEAF4.toInt()
        const val SKY = 0xFF38BDF8.toInt()
        const val DEEP = 0xFF0369A1.toInt()
    }
}
