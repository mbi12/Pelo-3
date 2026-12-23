package com.adetkov.droid

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class DroidApp : Application() {
    lateinit var store: Store
    lateinit var runner: Runner
    lateinit var backend: Backend
    lateinit var speech: Speech
    lateinit var voiceMatch: VoiceMatch
    lateinit var setup: Setup
    lateinit var prefs: Prefs
    /** Without root: pairing with Wireless debugging and Droid's helper. */
    lateinit var adb: AdbHelper
    private val shellHost by lazy { ShellHost(adb) }
    /** How Droid reaches Android now: as root, or through its helper as the shell user (see [Setup]). */
    val host: Host get() = if (setup.state.value.access == Access.ADB) shellHost else RootHost
    /** UI visibility, so a finished chat the user is looking at doesn't notify. */
    @Volatile var resumed = false
        set(v) { field = v; if (v) main.removeCallbacks(releaseVoiceMatch) }
    @Volatile var openChat: String? = null
    /** The assistant's screenshot of the app it opened over, on its way from [AssistSession] to the panel. */
    val assistShot = MutableStateFlow<Attachment?>(null)
    /** The app the assistant was opened over (its name), or null: the home screen, Droid, or not known (Android 14). */
    @Volatile var assistOver: String? = null
    fun isVisible(id: String) = resumed && openChat == id

    /**
     * First thing in [onCreate]: one handler for both kinds of uncaught error. A fatal (main-thread) crash writes
     * its stack trace to `startup-crash.log` before the process dies, so the next launch can say what stopped it
     * (without this, a launch crash on a phone with no `adb` is invisible); then it goes on to the fatal handler as
     * before. A bug in background work (a reader, a writer, a picture saved, an executor's task) is only logged,
     * never the end of the app: an uncaught exception on any other thread would otherwise kill the process, and with
     * it every chat's run (the agent going on without the app, its chat "Interrupted").
     */
    private fun installErrorHandlers() {
        val fatal = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            if (t === Looper.getMainLooper().thread) {
                runCatching {
                    val frames = e.stackTrace.take(12).joinToString("\n") { "  at $it" }
                    java.io.File(filesDir, CRASH_LOG).writeText(
                        "${java.util.Date()}\n${e.javaClass.name}: ${e.message}\n$frames")
                }
                fatal?.uncaughtException(t, e)
            } else {
                android.util.Log.e("Droid", "background error on ${t.name}", e)
            }
        }
    }

    /** Whether a launch marker was already there when this process started: the previous launch died before its first frame. */
    internal var launchMarkerPreExisted = false

    /**
     * Earliest possible point: a marker in filesDir, cleared only once the first frame has drawn (see Root). If the
     * process dies before that — a native crash, a hang, a constructor failure — the marker is still there on the
     * next launch, so the app can say it died before opening even when no Java crash was recorded. A marker this
     * process just wrote is not a failure: only one that pre-existed counts.
     */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // The handler goes here, not onCreate: an activity can die during creation (before onCreate runs), and its
        // crash should still be recorded for the next launch to show.
        installErrorHandlers()
        runCatching {
            val marker = java.io.File(base.filesDir, LAUNCH_MARKER)
            launchMarkerPreExisted = marker.isFile
            if (!launchMarkerPreExisted) marker.writeText("${java.util.Date()}")
        }
    }

    /** Writes the launch marker if attachBaseContext did not (its write is best-effort). */
    internal fun ensureLaunchMarker() {
        runCatching { val m = java.io.File(filesDir, LAUNCH_MARKER); if (!m.isFile) m.writeText("${java.util.Date()}") }
    }

    override fun onCreate() {
        super.onCreate()
        Strings.app = this
        prefs = Prefs(this).also { it.applyTheme() }
        store = Store(filesDir.resolve("conversations.json"))
        adb = AdbHelper(this)
        backend = defaultBackend(this) { host }
        // New chats go to the agent picked in Settings, or else to one that can take them (see SetupState.engineFor)
        runner = Runner(store, backend, { prefs.model(it) }, { setup.state.value.engineFor(prefs.engine.value) },
            shown = { Shown.dir(this, it) }, inUse = ::screenInUse, inFront = ::appInFront, holdScreen = ::holdScreen,
            commands = { prefs.commands(it) }, keepCommands = { e, names -> prefs.setCommands(e, names) })
        speech = Speech(filesDir.resolve("models"))
        voiceMatch = VoiceMatch(this)
        // Voice match's misses start over at any unlock, not just one into Droid (this process lives on: the assistant
        // service is bound).
        registerUnlockReceiver()
        // (registerUnlockReceiver is below: the unlock broadcast needs no flag before Android 13.)
        clearRunNotifications(this)  // no run is up in a new process
        setup = Setup(this).also { it.refreshOnStart() }
        // What the agent asks of the app with its `droid` command: pages to put somewhere, wake-ups, notifications.
        // Each request in its own guard: one that fails (a full list of alarms, a spec it can't use) is logged, and the
        // next is still heard (an error ending a listener would drop every later request without a word).
        val bg = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        fun <T> listen(requests: kotlinx.coroutines.flow.Flow<T>, handle: (T) -> Unit) = bg.launch {
            requests.collect { r -> try { handle(r) } catch (e: Exception) { android.util.Log.e("Droid", "agent request", e) } }
        }
        listen(runner.pages) { (conv, page) -> presentPage(this, conv, page) }
        listen(runner.wakes) { Later.schedule(this, it) }
        listen(runner.unwakes) { (conv, id) -> Later.cancelFor(this, conv, id) }
        listen(runner.notes) { (conv, spec) -> Notify.prepare(this, conv, spec) }
        listen(runner.says) { (_, text) -> main.post { say(text) } }
        listen(runner.looks) { l -> LookPage.handle(this, l) }
        bg.launch { Later.restore(this@DroidApp) }  // this process may be the phone starting again
        bg.launch { Updates.check(this@DroidApp) }
        runner.keepChats(now = true)  // the agent's text of every chat, as this app has them
    }

    /**
     * Says [text] out loud for the agent (`droid say`): Droid's own voice when it's set up and speaks the language, else
     * the phone's text-to-speech ([Speaker]), so it can talk to anyone. Main thread.
     */
    // RECEIVER_NOT_EXPORTED and the three-argument registerReceiver are Android 13+ (API 33); on the P40's
    // Android 11 the two-argument form is the only one that exists, and a system broadcast needs no flag.
    @Suppress("DEPRECATION")
    private fun registerUnlockReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) = voiceMatch.resetIfUnlocked()
        }
        if (android.os.Build.VERSION.SDK_INT >= 33)
            registerReceiver(receiver, IntentFilter(Intent.ACTION_USER_PRESENT), RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, IntentFilter(Intent.ACTION_USER_PRESENT))
    }

    private fun say(text: String) = voice.speak("say", text)  // (its voice is freed once unused a while: see Speech.used)
    private val voice by lazy { Speaker(this, speech) }

    // The speech models free themselves once unused a while (see Speech.used). Voice match's goes a while after the app
    // leaves the screen, so asking again soon doesn't wait for it to load.
    private val main = Handler(Looper.getMainLooper())
    private val releaseVoiceMatch = Runnable { voiceMatch.release() }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            main.removeCallbacks(releaseVoiceMatch)
            main.postDelayed(releaseVoiceMatch, KEEP_VOICE_MATCH_MS)
        }
    }

    private companion object {
        const val KEEP_VOICE_MATCH_MS = 5 * 60_000L
        const val CRASH_LOG = "startup-crash.log"
        const val LAUNCH_MARKER = "launch-marker"
    }
}
