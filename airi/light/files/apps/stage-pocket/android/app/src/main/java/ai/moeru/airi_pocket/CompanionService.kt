package ai.moeru.airi_pocket

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Keeps AIRI on the screen, over the home screen and over other apps.
 *
 * The app has one WebView, which draws the character and runs the chat, her voice and her ears. While the app is
 * behind, this service holds that WebView in a small window, so she keeps moving, listening and working. The app takes
 * the WebView back when it comes to the front.
 */
class CompanionService : Service() {
    companion object {
        private const val TAG = "AiriCompanion"
        private const val PREFS = "companion"
        private const val CHANNEL = "companion"
        internal const val WINDOW_TITLE = "AIRI"
        private const val HIDE = "ai.moeru.airi_pocket.HIDE_COMPANION"
        // The number of starts in ten minutes after which she waits for a tap, so a broken character cannot loop.
        private const val MAX_RELAUNCHES = 3
        private val SIZES = listOf(120 to 190, 165 to 260, 220 to 345)

        @Volatile
        var instance: CompanionService? = null
            private set

        fun isEnabled(context: Context) = preferences(context).getBoolean("enabled", true)

        fun setEnabled(context: Context, enabled: Boolean) {
            preferences(context).edit().putBoolean("enabled", enabled).apply()
            sync(context)
        }

        /** Starts or stops the service to match the owner's choice. Safe to call at any time. */
        fun sync(context: Context) {
            val intent = Intent(context, CompanionService::class.java)
            if (!isEnabled(context) || !Settings.canDrawOverlays(context)) {
                Log.i(TAG, "The companion stays off: enabled ${isEnabled(context)}, over other apps ${Settings.canDrawOverlays(context)}")
                context.stopService(intent)
                return
            }
            runCatching { context.startForegroundService(intent) }
                .onFailure { Log.w(TAG, "Android did not allow the companion to start now", it) }
        }

        private fun preferences(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { preferences(this) }
    private lateinit var windows: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var root: LinearLayout
    private lateinit var stage: FrameLayout
    private lateinit var slot: FrameLayout
    private lateinit var doll: AnimatedChibiView
    private lateinit var talkButton: TextView
    private lateinit var controls: LinearLayout
    private lateinit var bubble: LinearLayout
    private lateinit var bubbleText: TextView
    private lateinit var answers: LinearLayout

    private var web: WebView? = null
    private var question: ((Boolean) -> Unit)? = null
    private var questionWindow: Dialog? = null
    private val relaunches = ArrayDeque<Long>()
    private var pingSentAt = 0L

    /** True while the character's window belongs to this service and not to the app. */
    val holdsStage get() = web != null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        enterForeground()
        windows = getSystemService(WINDOW_SERVICE) as WindowManager
        buildWindow()
        runCatching { windows.addView(root, params) }.onFailure {
            Log.w(TAG, "The companion window could not open", it)
            stopSelf()
            return
        }
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
        })
        // While the app is in front she is already on the screen.
        if (MainActivity.inFront) root.visibility = View.GONE
        MainActivity.current?.handStageToCompanion()
        handler.postDelayed(bringBackLater, 4000)
        handler.postDelayed(checkAliveLater, 30_000)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == HIDE) {
            setEnabled(this, false)
            return START_NOT_STICKY
        }
        // Again on each start: Android allows the microphone only from a start while the app is in front.
        enterForeground()
        return START_STICKY
    }

    // The app left the list of recent apps. The window stays, and she comes back into it.
    override fun onTaskRemoved(rootIntent: Intent?) {
        handler.postDelayed(bringBackLater, 1500)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        place()
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screenReceiver) }
        answer(false)
        MainActivity.current?.takeStageBack()
        dropStage()
        runCatching { windows.removeView(root) }
        super.onDestroy()
    }

    // region The character

    fun holdStage(view: WebView) {
        (view.parent as? ViewGroup)?.removeView(view)
        web = view
        pingSentAt = 0
        slot.removeAllViews()
        // Hidden until the page says that only the character shows, so its menus never flash on the home screen.
        slot.alpha = 0f
        doll.visibility = View.VISIBLE
        slot.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.visibility = View.VISIBLE
        tell("enter()")
    }

    /** Gives the WebView back. The window hides, because the app shows her now. */
    fun releaseStage(): WebView? {
        val view = web
        if (view != null) tell("leave()")
        dropStage()
        root.visibility = View.GONE
        showControls(false)
        return view
    }

    /** Forgets the WebView without a new home, for example before Android destroys it. */
    fun dropStage() {
        slot.removeAllViews()
        web = null
        pingSentAt = 0
        doll.visibility = View.VISIBLE
    }

    /** The WebView is lost. The drawn girl stands in until the app has started again. */
    fun lostStage() {
        dropStage()
        root.visibility = View.VISIBLE
        handler.postDelayed(bringBackLater, 1500)
    }

    fun setReady(ready: Boolean) {
        if (web == null) return
        slot.animate().alpha(if (ready) 1f else 0f).setDuration(200).start()
        doll.visibility = if (ready) View.GONE else View.VISIBLE
        if (ready) relaunches.clear()
    }

    private fun tell(call: String) {
        web?.evaluateJavascript("window.__airiCompanion && window.__airiCompanion.$call", null)
    }

    private val bringBackLater = Runnable { bringBack() }
    private val checkAliveLater = Runnable { checkAlive() }

    // Starts the app again behind the home screen when nothing draws her. The app goes to the back at once, see MainActivity.
    private fun bringBack() {
        handler.removeCallbacks(bringBackLater)
        if (web != null || MainActivity.current != null || instance !== this) return
        root.visibility = View.VISIBLE
        val power = getSystemService(POWER_SERVICE) as PowerManager
        val keyguard = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        // The unlock runs this again.
        if (!power.isInteractive || keyguard.isKeyguardLocked) return

        val now = SystemClock.elapsedRealtime()
        while (relaunches.isNotEmpty() && now - relaunches.first() > 600_000) relaunches.removeFirst()
        if (relaunches.size >= MAX_RELAUNCHES) {
            say("Tap me to wake me up.", 0)
            return
        }
        relaunches.addLast(now)
        MainActivity.behindRequestedAt = now
        runCatching { startActivity(openIntent().addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)) }
    }

    // A frozen page answers nothing. Ending its engine makes MainActivity build a new one.
    private fun checkAlive() {
        handler.postDelayed(checkAliveLater, 15_000)
        val view = web ?: return
        if (!(getSystemService(POWER_SERVICE) as PowerManager).isInteractive) {
            pingSentAt = 0
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (pingSentAt != 0L) {
            if (now - pingSentAt > 40_000 && Build.VERSION.SDK_INT >= 29) {
                pingSentAt = 0
                CrashReport.note(this, "froze on the home screen, started again")
                view.webViewRenderProcess?.terminate()
            }
            return
        }
        pingSentAt = now
        view.evaluateJavascript("1") { pingSentAt = 0 }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handler.postDelayed(bringBackLater, 1000)
        }
    }

    // endregion

    // region What she says and asks

    /** Shows text above her. It hides after [hideAfterMs], or stays when that is 0. An open question stays instead. */
    fun say(text: String, hideAfterMs: Long) {
        if (question != null) return
        handler.removeCallbacks(hideBubble)
        if (text.isBlank()) {
            bubble.visibility = View.GONE
            return
        }
        bubbleText.text = text
        answers.visibility = View.GONE
        bubble.visibility = View.VISIBLE
        if (hideAfterMs > 0) handler.postDelayed(hideBubble, hideAfterMs)
    }

    private val hideBubble = Runnable { if (question == null) bubble.visibility = View.GONE }

    /** Asks the owner to allow an action. No answer in time means no. */
    fun ask(text: String, done: (Boolean) -> Unit) {
        answer(false)
        handler.removeCallbacks(hideBubble)
        question = done
        // Some screens, such as the Android settings, hide windows over other apps. They cannot hide this one.
        questionWindow = AiriAccessibilityService.instance?.showQuestion(text, ::answer)
        if (questionWindow != null) {
            bubble.visibility = View.GONE
            handler.postDelayed(noAnswer, 60_000)
            return
        }
        bubbleText.text = text
        answers.visibility = View.VISIBLE
        bubble.visibility = View.VISIBLE
        handler.postDelayed(noAnswer, 60_000)
    }

    private val noAnswer = Runnable { answer(false) }

    private fun answer(allowed: Boolean) {
        val done = question ?: return
        question = null
        handler.removeCallbacks(noAnswer)
        questionWindow?.let { runCatching { it.dismiss() } }
        questionWindow = null
        bubble.visibility = View.GONE
        done(allowed)
    }

    fun setTalking(state: String) {
        talkButton.text = when (state) {
            "listening" -> "\uD83D\uDC42"
            "thinking" -> "\uD83D\uDCAD"
            else -> "\uD83C\uDFA4"
        }
        talkButton.contentDescription = if (state == "off") "Talk to AIRI" else "Stop talking to AIRI"
        talkButton.background = pill(if (state == "off") Color.argb(200, 40, 40, 52) else Color.rgb(219, 68, 122))
    }

    // endregion

    // region The window

    /** Moves her away when a touch for another app would land on her. */
    fun stepAside(x: Float, y: Float) {
        val moved = java.util.concurrent.CountDownLatch(1)
        handler.post {
            val place = IntArray(2).also(root::getLocationOnScreen)
            val area = Rect(place[0], place[1], place[0] + root.width, place[1] + root.height)
            if (root.visibility == View.VISIBLE && area.contains(x.toInt(), y.toInt())) {
                val screen = resources.displayMetrics
                if (x < screen.widthPixels / 2) params.x = screen.widthPixels - root.width else params.x = 0
                // On the same side a wide bubble can still cover the point, so she also moves up or down.
                if (root.width > screen.widthPixels / 2) params.y = if (y > screen.heightPixels / 2) screen.heightPixels - root.height else 0
                place()
            }
            handler.postDelayed(moved::countDown, 60)
        }
        moved.await(600, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun buildWindow() {
        params = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // From the bottom, so she keeps her place while the bubble above her grows.
            gravity = Gravity.BOTTOM or Gravity.START
            title = WINDOW_TITLE
            x = prefs.getInt("x", dp(8))
            y = prefs.getInt("y", dp(180))
        }

        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        buildBubble()
        root.addView(bubble, LinearLayout.LayoutParams(dp(230), ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) })

        stage = FrameLayout(this)
        doll = AnimatedChibiView(this)
        slot = FrameLayout(this)
        // The page is only a picture here. Describing it for AIRI's own accessibility service would slow her down.
        slot.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        stage.addView(doll, FrameLayout.LayoutParams(dp(110), dp(127), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        stage.addView(slot, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        stage.addView(touchLayer(), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        talkButton = round("", "") { tell("toggleTalk()") }
        setTalking("off")
        stage.addView(talkButton, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.BOTTOM or Gravity.END))

        controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        controls.addView(round("\u2328", "Write to AIRI") { openApp() }, small())
        controls.addView(round("\u2922", "Change her size") { nextSize() }, small())
        controls.addView(round("\u2715", "Hide AIRI") { setEnabled(this, false) }, small())
        stage.addView(controls, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))

        root.addView(stage)
        applySize()
    }

    private fun buildBubble() {
        bubbleText = TextView(this).apply {
            setTextColor(Color.rgb(35, 35, 45))
            textSize = 14f
            maxLines = 6
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        fun choice(label: String, color: Int, allowed: Boolean) = TextView(this).apply {
            text = label
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = pill(color)
            setOnClickListener { answer(allowed) }
        }
        answers = LinearLayout(this).apply {
            setPadding(dp(8), 0, dp(8), dp(8))
            addView(choice("No", Color.rgb(95, 95, 110), false), LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
            addView(choice("Yes", Color.rgb(219, 68, 122), true), LinearLayout.LayoutParams(0, dp(42), 1f))
        }
        bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.argb(242, 255, 255, 255))
            }
            visibility = View.GONE
            addView(bubbleText)
            addView(answers)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun touchLayer() = View(this).apply {
        contentDescription = "AIRI. Drag to move her, tap for her buttons, tap twice to open the app."
        val slop = ViewConfiguration.get(this@CompanionService).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragged = false
        var lastTap = 0L
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragged = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (dragged || abs(dx) > slop || abs(dy) > slop) {
                        dragged = true
                        params.x = startX + dx.toInt()
                        params.y = startY - dy.toInt()
                        place()
                    }
                }
                MotionEvent.ACTION_UP -> if (dragged) {
                    prefs.edit().putInt("x", params.x).putInt("y", params.y).apply()
                } else if (event.eventTime - lastTap < 350) {
                    openApp()
                } else {
                    lastTap = event.eventTime
                    if (web == null) openApp() else showControls(controls.visibility != View.VISIBLE)
                    doll.wave()
                }
            }
            true
        }
    }

    private val hideControls = Runnable { showControls(false) }

    private fun showControls(show: Boolean) {
        handler.removeCallbacks(hideControls)
        controls.visibility = if (show) View.VISIBLE else View.GONE
        if (show) handler.postDelayed(hideControls, 6000)
    }

    private fun nextSize() {
        prefs.edit().putInt("size", (sizeIndex() + 1) % SIZES.size).apply()
        applySize()
        place()
        showControls(true)
    }

    private fun sizeIndex() = prefs.getInt("size", 1).coerceIn(SIZES.indices)

    private fun applySize() {
        val (width, height) = SIZES[sizeIndex()]
        stage.layoutParams = LinearLayout.LayoutParams(dp(width), dp(height))
    }

    private fun place() {
        val screen = resources.displayMetrics
        params.x = params.x.coerceIn(0, (screen.widthPixels - stage.layoutParams.width).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (screen.heightPixels - stage.layoutParams.height).coerceAtLeast(0))
        if (root.isAttachedToWindow) runCatching { windows.updateViewLayout(root, params) }
    }

    private fun round(label: String, description: String, action: () -> Unit) = TextView(this).apply {
        text = label
        contentDescription = description
        textSize = 17f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = pill(Color.argb(200, 40, 40, 52))
        setOnClickListener { action() }
    }

    private fun small() = LinearLayout.LayoutParams(dp(36), dp(36)).apply { bottomMargin = dp(6) }

    private fun pill(color: Int) = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat()
        setColor(color)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    // endregion

    private fun openIntent() = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun openApp() {
        showControls(false)
        MainActivity.behindRequestedAt = 0L
        runCatching { startActivity(openIntent()) }
    }

    private fun enterForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "AIRI on your screen", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, openIntent(), PendingIntent.FLAG_IMMUTABLE)
        val hide = PendingIntent.getService(this, 1, Intent(this, CompanionService::class.java).setAction(HIDE), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("AIRI is on your screen")
            .setContentText("Tap to open AIRI")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Hide her", hide).build())
            .setOngoing(true)
            .build()

        val microphone = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val base = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        val types = if (microphone && Build.VERSION.SDK_INT >= 30) base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else base
        runCatching {
            if (types == 0) startForeground(1, notification) else startForeground(1, notification, types)
        }.onFailure {
            // Android refuses the microphone while the app is behind. She still stays on the screen without it.
            runCatching { if (base == 0) startForeground(1, notification) else startForeground(1, notification, base) }
        }
    }
}

/** Brings her back after the phone starts, and after an update of the app. */
class CompanionBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = CompanionService.sync(context)
}
