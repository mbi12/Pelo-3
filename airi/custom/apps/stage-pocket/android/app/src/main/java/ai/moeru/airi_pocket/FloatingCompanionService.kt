package ai.moeru.airi_pocket

import android.app.Service
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.sin

/** Native, animated chibi companion overlay. No Google Play Services required. */
class FloatingCompanionService : Service() {
    private lateinit var windowManager: WindowManager
    private var bubble: View? = null
    private lateinit var params: WindowManager.LayoutParams

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val container = FrameLayout(this)
        val avatar = AnimatedChibiView(this)
        avatar.contentDescription = "Animated AIRI girl. Drag to move, tap to open AIRI, long press to close."
        container.addView(avatar, FrameLayout.LayoutParams(148, 172))
        params = WindowManager.LayoutParams(
            156, 180,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 16; y = 180 }

        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragged = false
        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { downX = event.rawX; downY = event.rawY; startX = params.x; startY = params.y; dragged = false; avatar.setTouchMood(true); true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt(); val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) dragged = true
                    params.x = (startX + dx).coerceAtLeast(0); params.y = (startY + dy).coerceAtLeast(0)
                    try { windowManager.updateViewLayout(container, params) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    avatar.setTouchMood(false)
                    if (event.action == MotionEvent.ACTION_UP && !dragged) {
                        avatar.wave()
                        container.postDelayed({
                            val launch = packageManager.getLaunchIntentForPackage(packageName)
                            launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            if (launch != null) startActivity(launch)
                        }, 350)
                    }
                    true
                }
                else -> true
            }
        }
        container.setOnLongClickListener { stopSelf(); Toast.makeText(this, "Floating companion hidden", Toast.LENGTH_SHORT).show(); true }
        bubble = container
        try { windowManager.addView(container, params) } catch (_: Exception) { stopSelf() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY
    override fun onDestroy() { bubble?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }; bubble = null; super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
}

/** Simple native animated anime-style girl drawing, so the overlay works without a bundled Live2D runtime. */
private class AnimatedChibiView(context: android.content.Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var started = System.currentTimeMillis()
    private var happy = false
    private var waving = false
    private var touch = false

    fun setTouchMood(value: Boolean) { touch = value; invalidate() }
    fun wave() { waving = true; postInvalidate(); postDelayed({ waving = false; invalidate() }, 1300) }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        val t = (System.currentTimeMillis() - started) / 1000f
        val breathe = sin(t * 2.0f) * 2.0f
        val hairSwing = sin(t * 1.4f) * 3.5f
        val blink = (sin(t * 2.6f) > 0.985f) || touch
        canvas.save()
        canvas.translate(w * .5f, h * .48f + breathe)
        // soft shadow
        p.color = 0x33000000; canvas.drawOval(RectF(-43f, 67f, 43f, 82f), p)
        // legs and shoes
        p.color = Color.rgb(38, 43, 62); canvas.drawRoundRect(RectF(-23f, 39f, -5f, 70f), 8f, 8f, p); canvas.drawRoundRect(RectF(5f, 39f, 23f, 70f), 8f, 8f, p)
        p.color = Color.rgb(245, 190, 199); canvas.drawRoundRect(RectF(-27f, 64f, -3f, 75f), 7f, 7f, p); canvas.drawRoundRect(RectF(3f, 64f, 27f, 75f), 7f, 7f, p)
        // waving arm
        p.color = Color.rgb(255, 220, 202)
        if (waving) { canvas.save(); canvas.rotate(sin(t * 17f) * 22f, 29f, 5f); canvas.drawRoundRect(RectF(24f, -5f, 36f, 28f), 6f, 6f, p); canvas.restore() }
        else canvas.drawRoundRect(RectF(24f, -5f, 36f, 28f), 6f, 6f, p)
        canvas.drawRoundRect(RectF(-36f, -5f, -24f, 28f), 6f, 6f, p)
        // dress/body
        p.color = Color.rgb(255, 218, 232); canvas.drawRoundRect(RectF(-27f, -12f, 27f, 46f), 18f, 18f, p)
        p.color = Color.rgb(255, 246, 250); canvas.drawRoundRect(RectF(-9f, -10f, 9f, 34f), 6f, 6f, p)
        // hair back and side locks
        p.color = Color.rgb(76, 43, 75); canvas.drawRoundRect(RectF(-39f, -64f + hairSwing, 39f, 22f), 29f, 29f, p)
        canvas.drawRoundRect(RectF(-37f, -35f, -25f, 34f + hairSwing), 8f, 8f, p); canvas.drawRoundRect(RectF(25f, -35f, 37f, 34f - hairSwing), 8f, 8f, p)
        // face
        p.color = Color.rgb(255, 224, 207); canvas.drawOval(RectF(-29f, -58f, 29f, -5f), p)
        // bangs
        p.color = Color.rgb(91, 51, 83); canvas.drawOval(RectF(-31f, -67f, 31f, -31f), p); p.color = Color.rgb(255, 224, 207); canvas.drawOval(RectF(-24f, -47f, 24f, -7f), p)
        p.color = Color.rgb(91, 51, 83); canvas.drawOval(RectF(-28f, -62f, 28f, -35f), p)
        // eyes / blink
        if (!blink) {
            p.color = Color.rgb(69, 48, 88); canvas.drawOval(RectF(-17f, -31f, -8f, -17f), p); canvas.drawOval(RectF(8f, -31f, 17f, -17f), p)
            p.color = Color.WHITE; canvas.drawCircle(-12f, -27f, 3f, p); canvas.drawCircle(13f, -27f, 3f, p)
        } else { p.color = Color.rgb(69, 48, 88); p.strokeWidth = 2.4f; canvas.drawLine(-17f, -23f, -8f, -23f, p); canvas.drawLine(8f, -23f, 17f, -23f, p) }
        // blush and smile
        p.color = 0x55F08095; canvas.drawOval(RectF(-25f, -19f, -15f, -13f), p); canvas.drawOval(RectF(15f, -19f, 25f, -13f), p)
        p.color = Color.rgb(171, 76, 100); p.strokeWidth = 2f; p.style = Paint.Style.STROKE; canvas.drawArc(RectF(-5f, -17f, 5f, -9f), 10f, 160f, false, p); p.style = Paint.Style.FILL
        // bow
        p.color = Color.rgb(255, 125, 174); canvas.drawCircle(24f, -54f, 8f, p); canvas.drawCircle(34f, -54f, 8f, p); p.color = Color.rgb(255, 190, 215); canvas.drawCircle(29f, -54f, 4f, p)
        canvas.restore()
        postInvalidateDelayed(40)
    }
}
