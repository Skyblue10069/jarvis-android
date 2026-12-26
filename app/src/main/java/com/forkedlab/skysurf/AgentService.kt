package com.forkedlab.skysurf

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import com.forkedlab.skysurf.core.Act
import com.forkedlab.skysurf.core.Dir
import com.forkedlab.skysurf.core.Commands
import com.forkedlab.skysurf.core.Ears
import com.forkedlab.skysurf.core.Hearing
import com.forkedlab.skysurf.core.Heard
import com.forkedlab.skysurf.core.Words
import java.io.File

class AgentService : AccessibilityService() {
    private val ui = Handler(Looper.getMainLooper())
    private val ears = Ears()
    lateinit var config: Config; private set
    private lateinit var watch: Stopwatch
    lateinit var eyes: Eyes; private set
    private lateinit var hands: Hands
    private lateinit var overlay: Overlay
    private lateinit var phone: Phone
    lateinit var memory: Memory; private set
    private var answering: Inbox.Msg? = null
    private val awake by lazy { getSystemService(android.os.PowerManager::class.java).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "skysurf:listen") }
    lateinit var listener: Listener; private set
    private lateinit var mouth: Mouth
    private lateinit var words: Words
    private var lessons = ArrayDeque<String>()
    lateinit var agent: Agent; private set

    private var appsChanged: BroadcastReceiver? = null
    private var screenChanged: BroadcastReceiver? = null

    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); if (::overlay.isInitialized) overlay.turned() }

    override fun onServiceConnected() {
        config = Config(this); watch = Stopwatch(this); eyes = Eyes(this)
        overlay = Overlay(this, onPill = { if (mouth.talking) mouth.stop() else togglePill() }, onAnswer = { agent.answer(it) }, onOutsideTouch = {
            // A real finger on the screen always wins.
            if (agent.running && SystemClock.uptimeMillis() > hands.busyUntil) { agent.stop("touched the screen"); mouth.stop() }
            // Long answers can be cut off with a touch.
            else if (!agent.running && mouth.talking) mouth.stop()
        })
        hands = Hands(this, overlay, watch)
        words = Words({ d -> val at = SystemClock.uptimeMillis() - Words.HANG * 10; ui.postAtFrontOfQueue {
            if (d == "stop") { if (agent.running) { overlay.say("Stopped", Overlay.Mood.LISTENING); heard(Heard.Stop, at) } }
            else if (ears.gameMode && ears.ownMove(Dir.valueOf(d.uppercase()), at)) heard(Heard.Quick(Act.Swipe(Dir.valueOf(d.uppercase())), d), at)
        } }, ::taught)
        Words.ALL.forEach { d -> examples(d).forEach { f -> runCatching { words.learn(d, f.readShorts()) } } }
        listener = Listener(this, ears, { if (!ears.gameMode) agent.speaking(); if (lessons.isEmpty() && !asleep) overlay.say(it, Overlay.Mood.LISTENING) }, ::heard, { words.silentFor }) { overlay.say(it, Overlay.Mood.OFF) }
        listener.hints = { config.fixes.values.toList() + if (::agent.isInitialized) agent.appNames() else emptyList() }
        listener.accent = { config.accent }; listener.online = { config.online }
        listener.mic.words = words::feed; listener.mic.silent = { words.silentFor > 500 }
        mouth = Mouth(this) { talking -> listener.mute(talking) }
        phone = Phone(this, overlay); memory = Memory(this)
        agent = Agent(this, config, eyes, hands, overlay, phone, memory, watch, { mouth.say(it) }, { ears.waitingForAnswer = it })
        ears.busy = { agent.running }; ears.knowsApp = agent::knows; ears.fix = { Commands.fix(it, config.fixes) }
        ownWords()
        overlay.show()
        Thread { agent.learnApps() }.start()
        // The list goes stale when an app is installed or removed.
        registerReceiver(object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { Thread { agent.learnApps() }.start() } }.also { appsChanged = it },
            IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addAction(Intent.ACTION_PACKAGE_REMOVED); addDataScheme("package") })
        // Nobody wants a glowing bar on a sleeping phone.
        registerReceiver(object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { 
            if (i.action == Intent.ACTION_SCREEN_OFF) {
                // Coming back on can be faster than this message.
                if (!getSystemService(android.os.PowerManager::class.java).isInteractive) overlay.visible(false)
                if (listener.on) { if (config.always) { agent.stop("screen off"); quietAgain(); if (!awake.isHeld) awake.acquire(12 * 3600_000L) } else stopListening() }
            } else { overlay.visible(true); if (awake.isHeld) awake.release(); autoListen() }
        } }.also { screenChanged = it },
            IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_ON) })
        me = this
        ui.postDelayed(::autoListen, 800)
    }

    private var asleep = false
    private var triedAt = 0L

    /** Always ready: listening starts by itself, without a tap. */
    private fun autoListen() {
        if (me == null || listener.on || !config.listen) return
        if (!getSystemService(android.os.PowerManager::class.java).isInteractive || getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        startListening()
    }

    /** The game words learned by voice are used as soon as there are enough examples of each. */
    private fun ownWords() { words.on = words.ready; ears.ownWords = words.ready }

    /** Not waiting for the text of a message any more. */
    private fun quietAgain() { ears.dictating = false; answering = null; ui.removeCallbacks(giveUp) }
    private val giveUp = Runnable { dropReply() }
    private fun dropReply() { if (ears.dictating) { quietAgain(); overlay.say("Okay, another time", Overlay.Mood.LISTENING) } }

    /** "Reply": the next sentence is the message, word for word. */
    private fun reply(text: String, words: String, at: Long) {
        // No message waiting? Then it is probably about the chat on the screen.
        val m = phone.newest() ?: return agent.task(words, at)
        if (text.isNotEmpty()) return agent.reply(m, text)
        agent.stop("new command"); answering = m; ears.dictating = true
        val q = "What should I say to ${m.from}?"
        overlay.say(q, Overlay.Mood.LISTENING); if (config.speak) mouth.say(q)
        ui.removeCallbacks(giveUp); ui.postDelayed(giveUp, 25_000)
    }

    /** From the side button or the quick settings. */
    fun startTalking() { if (!listener.on) togglePill() }

    fun togglePill() {
        config.listen = !listener.on
        if (listener.on) stopListening() else startListening()
    }

    private fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            overlay.say("Allow the microphone in the app first", Overlay.Mood.OFF)
        } else {
            asleep = false; Brain(config).warmUp(); listener.start()
            if (listener.on) overlay.say("Listening", Overlay.Mood.LISTENING)
        }
    }

    private fun stopListening() {
        listener.stop(); agent.stop("pill"); mouth.stop(); ears.gameMode = false; words.teaching = null; lessons.clear(); quietAgain(); if (awake.isHeld) awake.release()
        overlay.say("Tap the dot to talk", Overlay.Mood.OFF)
    }

    /** With the microphone always open, not everything it picks up is meant for Jarvis. True means: leave this one. */
    private fun notForMe(h: Heard): Boolean {
        val said = when (h) { is Heard.Task -> h.words; is Heard.Quick -> h.words; is Heard.Maybe -> h.words; else -> "" }
        val finished = h is Heard.Task || h is Heard.Quick
        if (asleep) {
            if (h == Heard.Stop) return false
            val hello = WAKE.find(said)
            if (finished && hello != null) {
                asleep = false
                val rest = said.substring(hello.value.length)
                if (rest.isBlank()) { overlay.say("I'm listening", Overlay.Mood.LISTENING); if (config.speak) mouth.say("I'm listening") } else typed(rest)
            }
            return true
        }
        if (finished && SLEEP.containsMatchIn(said)) {
            asleep = true; agent.stop("asleep"); quietAgain()
            overlay.say("Sleeping. Say hello", Overlay.Mood.OFF)
            return true
        }
        val name = NAME.find(said)
        if (name != null) {
            if (h is Heard.Maybe) return true
            if (h is Heard.Task) {
                val rest = said.substring(name.value.length)
                if (rest.isBlank()) { overlay.say("Yes?", Overlay.Mood.LISTENING); if (config.speak) mouth.say("Yes?") } else typed(rest)
                return true
            }
            return false
        }
        // A video, music or a call is talking too. Then a task needs the name in front.
        val audio = getSystemService(android.media.AudioManager::class.java)
        val noisy = audio.isMusicActive || audio.mode != android.media.AudioManager.MODE_NORMAL
        return noisy && (h is Heard.Task || h is Heard.Maybe || h is Heard.Early)
    }

    private fun examples(d: String) = (0 until EXAMPLES).map { File(filesDir, "word_${d}_$it") }.filter { it.exists() }
    private fun File.readShorts(): ShortArray { val b = readBytes(); return ShortArray(b.size / 2) { ((b[2 * it + 1].toInt() shl 8) or (b[2 * it].toInt() and 255)).toShort() } }

    /** Asks for each game word a few times. The sound stays on the phone. */
    fun teach() {
        if (!listener.on) togglePill()
        if (!listener.on) return
        agent.stop("learning"); ears.gameMode = false; words.on = false
        // Mixed order: words said three times in a row all sound the same.
        lessons = ArrayDeque((0 until EXAMPLES).flatMap { Words.ALL })
        Words.ALL.forEach { d -> words.forget(d); examples(d).forEach(File::delete) }
        ui.postDelayed(::nextLesson, 1200)
    }
    private fun nextLesson() {
        val d = lessons.firstOrNull(); words.teaching = d
        if (d != null) { overlay.say("Say: $d   (${lessons.size} left)", Overlay.Mood.LISTENING); return }
        ownWords(); ears.reset()
        overlay.say("Learned your voice. Say: game mode", Overlay.Mood.LISTENING)
    }
    private fun taught(d: String, sound: ShortArray) {
        words.teaching = null
        ui.post {
            if (lessons.removeFirstOrNull() == null) return@post
            val b = ByteArray(sound.size * 2) { (sound[it / 2].toInt() shr (if (it % 2 == 0) 0 else 8)).toByte() }
            File(filesDir, "word_${d}_${examples(d).size}").writeBytes(b)
            ui.postDelayed(::nextLesson, 250)
        }
    }

    /** A locked phone does only what anybody holding it could do anyway. */
    private val harmless = setOf("UNLOCK", "FLASHLIGHT", "VOLUME", "MUTE", "UNMUTE", "VIBRATE", "PLAY", "PAUSE", "NEXTTRACK", "PREVTRACK", "TIME", "DATE", "BATTERY")
    private fun locked() = getSystemService(KeyguardManager::class.java).isKeyguardLocked.also { if (it) overlay.say("Unlock the phone first", Overlay.Mood.OFF) }

    /** Test builds only: write down what was understood, but do nothing. */
    var dry = false
    private fun heard(h: Heard, lastWordAt: Long, meant: Boolean = false) {
        if (BuildConfig.TESTS && h !is Heard.Maybe) { android.util.Log.i("SkysurfHeard", "${SystemClock.uptimeMillis()} last word $lastWordAt: $h"); if (dry) return }
        if (!meant && lessons.isEmpty() && notForMe(h)) return
        if ((h is Heard.Maybe || h is Heard.Early) && (lessons.isNotEmpty() || getSystemService(KeyguardManager::class.java).isKeyguardLocked)) return
        if (h != Heard.Stop && !(h is Heard.Quick && h.act is Act.Phone && h.act.what in harmless) && locked()) return
        // "stop" is one of the words to learn. Only the dot ends the lesson early.
        if (lessons.isNotEmpty()) return
        if (h !is Heard.Maybe && h !is Heard.Early) {
            turnNo++
            if (!meant && config.hasGroq && (h is Heard.Task || h is Heard.Dictated)) { listenAgain(h, lastWordAt); return }
            if (!meant) since = SystemClock.uptimeMillis()
        } else if (h is Heard.Maybe && config.hasGroq) return
        when (h) {
            Heard.Teach -> teach()
            is Heard.Maybe -> agent.prepare(h.words)
            is Heard.Early -> agent.early(h.act)
            is Heard.Dictated -> answering?.let { m -> quietAgain(); agent.reply(m, h.text) }
            is Heard.Quick -> if (h.act is Act.Phone && h.act.what == "REPLY") reply(h.act.arg, h.words, lastWordAt) else agent.quick(h.act, h.words, lastWordAt)
            is Heard.GameMode -> {
                agent.stop("game mode")
                overlay.say(if (h.on) "Game mode: left, right, up, down" else "Game mode off", Overlay.Mood.LISTENING)
            }
            Heard.Stop -> { dropReply(); agent.stop("stop"); mouth.stop() }
            is Heard.Answer -> agent.answer(h.yes)
            is Heard.Task -> agent.task(h.words, lastWordAt)
        }
    }

    /** Counts what was acted on, so a late transcript never runs after something newer was said. */
    private var turnNo = 0
    private var since = 0L
    private var lastTask = ""
    private var lastFrom = 0L

    /** The phone's recognizer is quick but often wrong. Before a model acts on a sentence, Whisper listens to the same sound. */
    private fun listenAgain(h: Heard, lastWordAt: Long) {
        val said = if (h is Heard.Dictated) h.text else (h as Heard.Task).words
        val now = SystemClock.uptimeMillis()
        // A sentence that went on after a pause comes again, longer: hear it from its start.
        val from = if (lastTask.isNotEmpty() && said.startsWith(lastTask)) lastFrom else maxOf(since, now - 15_000)
        lastTask = if (h is Heard.Task) said else ""; lastFrom = from; since = now
        val sound = listener.mic.since(now - from)
        val no = turnNo
        val names = config.fixes.values.toList() + agent.appNames()
        overlay.say(said, Overlay.Mood.THINKING)
        Thread {
            val text = Whisper.hear(config.groq, sound, Hearing.prompt(names)) { ui.post { overlay.say(it, Overlay.Mood.LISTENING) } }
            ui.post {
                if (no != turnNo || !listener.on) return@post
                val best = Commands.fix(Hearing.pick(said, text), config.fixes)
                if (h is Heard.Dictated) heard(Heard.Dictated(best), lastWordAt, true)
                else {
                    // Heard right, it may turn out to be something the phone can do by itself.
                    val e = Ears().apply { knowsApp = agent::knows }
                    val out = e.hear(best, SystemClock.uptimeMillis(), phraseOver = true).filter { it !is Heard.Maybe && it !is Heard.Early }
                    out.ifEmpty { listOf(Heard.Task(best)) }.forEach { heard(it, lastWordAt, true) }
                }
            }
        }.start()
    }

    /** A typed command goes through the same path as a spoken one, without the wait for a pause. */
    fun typed(words: String) {
        ui.post {
            val e = Ears().apply { gameMode = ears.gameMode; knowsApp = agent::knows; fix = ears.fix; waitingForAnswer = ears.waitingForAnswer }
            val now = SystemClock.uptimeMillis()
            if (ears.dictating) return@post heard(Heard.Dictated(words), now, true)
            e.hear(words, now, phraseOver = true).forEach { heard(it, now, true) }
            ears.gameMode = e.gameMode
        }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (::eyes.isInitialized && e?.packageName != packageName) eyes.lastChange = SystemClock.uptimeMillis()
        // The microphone may have been allowed only just now.
        val now = SystemClock.uptimeMillis()
        if (me != null && now - triedAt > 3000) { triedAt = now; autoListen() }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        me = null
        listOfNotNull(appsChanged, screenChanged).forEach(::unregisterReceiver)
        if (::agent.isInitialized) { agent.stop("service off"); listener.stop(); mouth.close(); overlay.remove() }
        super.onDestroy()
    }

    companion object {
        private val NAME = Regex("^\\W*(?:(?:hey|hi|ok|okay|hello) )?(?:jarvis|jervis)\\b\\W*", RegexOption.IGNORE_CASE)
        private val WAKE = Regex("^\\W*(?:hello|(?:hey|hi|ok|okay) jarvis|wake up jarvis|jarvis)(?:\\W+jarvis)?\\b\\W*", RegexOption.IGNORE_CASE)
        private val SLEEP = Regex("not talking (?:to|with) you|^\\W*(?:(?:hey |ok )?jarvis\\W+)?(?:stop listening|be quiet)\\W*(?:jarvis\\W*)?$", RegexOption.IGNORE_CASE)
        private const val EXAMPLES = 3; @Volatile var me: AgentService? = null; private set }
}
