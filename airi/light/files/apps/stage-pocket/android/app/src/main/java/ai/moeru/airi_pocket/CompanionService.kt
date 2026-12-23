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
import android.content.res.ColorStateList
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
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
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
        internal const val CONTROLS_TITLE = "AIRI controls"
        // Her height in dp. The largest one also depends on the screen, see maxHeight.
        private const val MIN_HEIGHT = 120
        private const val DEFAULT_HEIGHT = 300
        // Below this she would be so faint that nobody finds her again.
        private const val MIN_OPACITY = 20
        // A second tap this soon belongs to the first one, so two quick taps do not start and stop her.
        private const val SAME_TAP_MS = 350L
        private const val CONTROLS_MS = 8000L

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

    // Not named `handler`, `left` or `bottom`: inside a view builder those names mean the ones of the view.
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { preferences(this) }
    private lateinit var windows: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var root: LinearLayout
    private lateinit var stage: FrameLayout
    private lateinit var slot: FrameLayout
    private lateinit var doll: AnimatedChibiView
    private lateinit var figure: FrameLayout
    private lateinit var badge: TextView
    private lateinit var touch: View
    private lateinit var controls: LinearLayout
    private lateinit var sizeBar: SeekBar
    private lateinit var opacityBar: SeekBar
    private lateinit var bubble: LinearLayout
    private lateinit var bubbleText: TextView
    private lateinit var answers: LinearLayout

    private var web: WebView? = null
    private var question: ((Boolean) -> Unit)? = null
    private var questionWindow: Dialog? = null
    private val relaunches = ArrayDeque<Long>()
    private var pingSentAt = 0L
    private var ready = false

    // Where she stands and how tall she is, in pixels from the left and the bottom of the screen, and in dp.
    private var fromLeft = 0
    private var fromBottom = 0
    private var tall = DEFAULT_HEIGHT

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
        main.postDelayed(bringBackLater, 4000)
        main.postDelayed(checkAliveLater, 30_000)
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
        main.postDelayed(bringBackLater, 1500)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        showControls(false)
        fromLeft = prefs.getInt("x", fromLeft)
        fromBottom = prefs.getInt("y", fromBottom)
        tall = prefs.getInt("height", DEFAULT_HEIGHT)
        resize()
    }

    override fun onDestroy() {
        instance = null
        main.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screenReceiver) }
        answer(false)
        MainActivity.current?.takeStageBack()
        dropStage()
        showControls(false)
        runCatching { windows.removeView(root) }
        super.onDestroy()
    }

    // region The character

    fun holdStage(view: WebView) {
        (view.parent as? ViewGroup)?.removeView(view)
        web = view
        ready = false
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
        ready = false
        pingSentAt = 0
        doll.visibility = View.VISIBLE
    }

    /** The WebView is lost. The drawn girl stands in until the app has started again. */
    fun lostStage() {
        dropStage()
        root.visibility = View.VISIBLE
        main.postDelayed(bringBackLater, 1500)
    }

    fun setReady(ready: Boolean) {
        if (web == null) return
        this.ready = ready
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
        main.removeCallbacks(bringBackLater)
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
        main.postDelayed(checkAliveLater, 15_000)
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
            main.postDelayed(bringBackLater, 1000)
        }
    }

    // endregion

    // region What she says and asks

    /** Shows text above her. It hides after [hideAfterMs], or stays when that is 0. An open question stays instead. */
    fun say(text: String, hideAfterMs: Long) {
        if (question != null) return
        main.removeCallbacks(hideBubble)
        if (text.isBlank()) {
            bubble.visibility = View.GONE
            return
        }
        bubbleText.text = text
        answers.visibility = View.GONE
        bubble.visibility = View.VISIBLE
        if (hideAfterMs > 0) main.postDelayed(hideBubble, hideAfterMs)
    }

    private val hideBubble = Runnable { if (question == null) bubble.visibility = View.GONE }

    /** Asks the owner to allow an action. No answer in time means no. */
    fun ask(text: String, done: (Boolean) -> Unit) {
        answer(false)
        main.removeCallbacks(hideBubble)
        question = done
        // Some screens, such as the Android settings, hide windows over other apps. They cannot hide this one.
        questionWindow = AiriAccessibilityService.instance?.showQuestion(text, ::answer)
        if (questionWindow != null) {
            bubble.visibility = View.GONE
            main.postDelayed(noAnswer, 60_000)
            return
        }
        bubbleText.text = text
        answers.visibility = View.VISIBLE
        bubble.visibility = View.VISIBLE
        main.postDelayed(noAnswer, 60_000)
    }

    private val noAnswer = Runnable { answer(false) }

    private fun answer(allowed: Boolean) {
        val done = question ?: return
        question = null
        main.removeCallbacks(noAnswer)
        questionWindow?.let { runCatching { it.dismiss() } }
        questionWindow = null
        bubble.visibility = View.GONE
        done(allowed)
    }

    /** A small sign beside her head shows that she listens or thinks. */
    fun setTalking(state: String) {
        badge.text = if (state == "listening") "\uD83D\uDC42" else "\uD83D\uDCAD"
        badge.visibility = if (state == "off") View.GONE else View.VISIBLE
        touch.contentDescription = if (state == "off") "AIRI. Tap to talk to her, hold to change her, drag to move her."
        else "AIRI is $state. Tap to stop her."
    }

    private fun toggleTalk() {
        showControls(false)
        when {
            web == null -> openApp()
            ready -> tell("toggleTalk()")
            else -> say("One moment, I am still waking up.", 3000)
        }
    }

    // endregion

    // region The window

    /** Makes room when a touch for another app would land on her. */
    fun stepAside(x: Float, y: Float) {
        val moved = java.util.concurrent.CountDownLatch(1)
        main.post {
            showControls(false)
            var wait = 60L
            val place = IntArray(2).also(root::getLocationOnScreen)
            val area = Rect(place[0], place[1], place[0] + root.width, place[1] + root.height)
            if (root.visibility == View.VISIBLE && area.contains(x.toInt(), y.toInt())) {
                val screen = resources.displayMetrics.widthPixels
                if (root.width <= screen / 2) {
                    fromLeft = if (x < screen / 2) screen - stage.layoutParams.width else 0
                } else {
                    // Too wide to clear the point, so the touch goes through her for a moment. Android 12 and later
                    // allow that only through a window with an opacity of at most 0.8.
                    params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    params.alpha = 0.7f
                    main.removeCallbacks(touchableAgain)
                    main.postDelayed(touchableAgain, 1000)
                    // Android needs longer to apply this than to move her.
                    wait = 250
                }
                place()
            }
            main.postDelayed(moved::countDown, wait)
        }
        moved.await(600, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private val touchableAgain = Runnable {
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        params.alpha = 1f
        place()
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
            title = WINDOW_TITLE
        }
        fromLeft = prefs.getInt("x", dp(8))
        fromBottom = prefs.getInt("y", dp(120))
        tall = prefs.getInt("height", DEFAULT_HEIGHT)

        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        buildBubble()
        root.addView(bubble, LinearLayout.LayoutParams(dp(230), ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) })

        stage = FrameLayout(this)
        doll = AnimatedChibiView(this)
        slot = FrameLayout(this)
        // The page is only a picture here. Describing it for AIRI's own accessibility service would slow her down.
        slot.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        figure = FrameLayout(this)
        figure.alpha = opacity() / 100f
        figure.addView(doll)
        figure.addView(slot)
        stage.addView(figure, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        badge = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            background = pill(Color.rgb(219, 68, 122))
        }
        stage.addView(badge, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP or Gravity.END))
        touch = touchLayer()
        stage.addView(touch, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setTalking("off")
        root.addView(stage, LinearLayout.LayoutParams(0, 0))
        buildControls()
        resize()
    }

    // Holding her opens this. It has its own window, because a slider must not move while she grows.
    private fun buildControls() {
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.argb(245, 255, 255, 255))
            }
        }
        val full = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        fun row(label: String, bar: SeekBar) = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@CompanionService).apply {
                text = label
                textSize = 14f
                setTextColor(Color.rgb(35, 35, 45))
            }, LinearLayout.LayoutParams(dp(62), wrap))
            addView(bar, LinearLayout.LayoutParams(0, dp(44), 1f))
        }
        sizeBar = slider("Her size", { showSize(MIN_HEIGHT + it) }) {
            prefs.edit().putInt("height", tall).putInt("x", fromLeft).putInt("y", fromBottom).apply()
            resize()
            val place = controls.layoutParams as? WindowManager.LayoutParams
            if (place != null && place.gravity != controlsSide()) {
                place.gravity = controlsSide()
                runCatching { windows.updateViewLayout(controls, place) }
            }
        }
        opacityBar = slider("Her opacity", { figure.alpha = (MIN_OPACITY + it) / 100f }) {
            prefs.edit().putInt("opacity", MIN_OPACITY + opacityBar.progress).apply()
        }
        controls.addView(row("Size", sizeBar), LinearLayout.LayoutParams(full, wrap))
        controls.addView(row("Opacity", opacityBar), LinearLayout.LayoutParams(full, wrap))
        controls.addView(LinearLayout(this).apply {
            addView(choice("Hide her", Color.rgb(95, 95, 110)) { setEnabled(this@CompanionService, false) }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
            addView(choice("Open AIRI", Color.rgb(219, 68, 122)) { openApp() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        }, LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(6) })
    }

    private fun slider(name: String, change: (Int) -> Unit, save: () -> Unit) = SeekBar(this).apply {
        contentDescription = name
        progressTintList = ColorStateList.valueOf(Color.rgb(219, 68, 122))
        thumbTintList = progressTintList
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) = main.removeCallbacks(hideControls)

            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) change(value)
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                save()
                main.postDelayed(hideControls, CONTROLS_MS)
            }
        })
    }

    private fun choice(label: String, color: Int, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 15f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = pill(color)
        setOnClickListener { action() }
    }

    private fun buildBubble() {
        bubbleText = TextView(this).apply {
            setTextColor(Color.rgb(35, 35, 45))
            textSize = 14f
            maxLines = 6
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        answers = LinearLayout(this).apply {
            setPadding(dp(8), 0, dp(8), dp(8))
            addView(choice("No", Color.rgb(95, 95, 110)) { answer(false) }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
            addView(choice("Yes", Color.rgb(219, 68, 122)) { answer(true) }, LinearLayout.LayoutParams(0, dp(42), 1f))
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
        val slop = ViewConfiguration.get(this@CompanionService).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragged = false
        var held = false
        var lastTap = 0L
        val hold = Runnable {
            held = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            showControls(true)
        }
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = fromLeft
                    startY = fromBottom
                    dragged = false
                    held = false
                    main.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (dragged || abs(dx) > slop || abs(dy) > slop) {
                        dragged = true
                        main.removeCallbacks(hold)
                        fromLeft = startX + dx.toInt()
                        fromBottom = startY - dy.toInt()
                        place()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(hold)
                    if (dragged) {
                        prefs.edit().putInt("x", fromLeft).putInt("y", fromBottom).apply()
                    } else if (!held && event.eventTime - lastTap > SAME_TAP_MS) {
                        lastTap = event.eventTime
                        doll.wave()
                        toggleTalk()
                    }
                }
                MotionEvent.ACTION_CANCEL -> main.removeCallbacks(hold)
            }
            true
        }
    }

    private val hideControls = Runnable { showControls(false) }

    private fun showControls(show: Boolean) {
        main.removeCallbacks(hideControls)
        if (!show) {
            if (controls.parent != null) runCatching { windows.removeViewImmediate(controls) }
            return
        }
        main.postDelayed(hideControls, CONTROLS_MS)
        if (controls.parent != null) return
        sizeBar.max = maxHeight() - MIN_HEIGHT
        sizeBar.progress = shownHeight() - MIN_HEIGHT
        opacityBar.max = 100 - MIN_OPACITY
        opacityBar.progress = opacity() - MIN_OPACITY
        val place = WindowManager.LayoutParams(
            dp(300),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            title = CONTROLS_TITLE
            gravity = controlsSide()
            y = dp(12)
        }
        runCatching { windows.addView(controls, place) }.onFailure { Log.w(TAG, "Her controls could not open", it) }
    }

    // Above her while there is room. Otherwise at the bottom, where it can cover her legs but never her face.
    private fun controlsSide(): Int {
        val above = resources.displayMetrics.heightPixels - fromBottom - stage.layoutParams.height
        return (if (above > dp(180)) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
    }

    private fun opacity() = prefs.getInt("opacity", 100).coerceIn(MIN_OPACITY, 100)

    // Room stays for her words above her.
    private fun maxHeight() = (resources.displayMetrics.run { heightPixels / density } * 0.7f).toInt().coerceAtLeast(MIN_HEIGHT + 1)

    private fun shownHeight() = tall.coerceIn(MIN_HEIGHT, maxHeight())

    /** Shows her at another height while the finger is on the slider. The page only draws again at the end. */
    private fun showSize(height: Int) {
        val drawnWidth = slot.width
        val drawnHeight = slot.height
        val center = fromLeft + stage.layoutParams.width / 2
        tall = height
        layOut(center)
        if (drawnHeight == 0) return
        slot.layoutParams = FrameLayout.LayoutParams(drawnWidth, drawnHeight, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        slot.pivotX = drawnWidth / 2f
        slot.pivotY = drawnHeight.toFloat()
        slot.scaleX = stage.layoutParams.height / drawnHeight.toFloat()
        slot.scaleY = slot.scaleX
    }

    /** Gives her the chosen size. */
    private fun resize() {
        layOut(fromLeft + stage.layoutParams.width / 2)
        slot.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        slot.scaleX = 1f
        slot.scaleY = 1f
    }

    // She is tall and narrow, so a narrow window leaves more of the screen free for touches.
    private fun layOut(center: Int) {
        val height = dp(shownHeight())
        val width = height / 2
        // At the first call the stage has no size yet, and `fromLeft` is already right.
        if (stage.layoutParams.width > 0) fromLeft = center - width / 2
        stage.layoutParams = LinearLayout.LayoutParams(width, height)
        doll.layoutParams = FrameLayout.LayoutParams(width, width * 180 / 156, Gravity.BOTTOM)
        place()
    }

    private fun place() {
        val screen = resources.displayMetrics
        val width = stage.layoutParams.width
        fromLeft = fromLeft.coerceIn(0, (screen.widthPixels - width).coerceAtLeast(0))
        fromBottom = fromBottom.coerceIn(0, (screen.heightPixels - stage.layoutParams.height).coerceAtLeast(0))
        // The window grows up and towards the middle of the screen when her words show, so she keeps her place.
        val side = if (fromLeft + width / 2 > screen.widthPixels / 2) Gravity.RIGHT else Gravity.LEFT
        params.gravity = Gravity.BOTTOM or side
        params.x = if (side == Gravity.RIGHT) screen.widthPixels - fromLeft - width else fromLeft
        params.y = fromBottom
        root.gravity = side
        if (root.isAttachedToWindow) runCatching { windows.updateViewLayout(root, params) }
    }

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
