package ai.moeru.airi_pocket

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.sin

/** A small drawn girl. She stands in while the real character loads, or when the character cannot load. */
class AnimatedChibiView(context: android.content.Context) : View(context) {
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
        canvas.scale(w / 156f, h / 180f)
        canvas.translate(156 * .5f, 180 * .48f + breathe)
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
        if (isShown) postInvalidateDelayed(40)
    }
}
