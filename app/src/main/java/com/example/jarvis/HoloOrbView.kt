package com.example.jarvis

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class OrbState(val label: String) {
    IDLE("STANDBY"), LISTENING("LISTENING"), THINKING("THINKING"), SPEAKING("SPEAKING")
}

/** Núcleo holográfico animado. Toca el orbe para silenciar a JARVIS mientras habla. */
class HoloOrbView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    private var state = OrbState.IDLE
    private var target = 0f
    private var level = 0f
    private var phase = 0f

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 6000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedFraction
            level += (target - level) * 0.2f
            invalidate()
        }
    }

    fun setState(value: OrbState) {
        state = value
        if (value != OrbState.LISTENING) target = 0f
    }

    /** rmsdB del reconocedor de voz (aprox. -2 a 10). */
    fun setLevel(rmsdB: Float) {
        target = (rmsdB.coerceIn(0f, 10f)) / 10f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) * 0.27f
        val tau = (2 * PI).toFloat()
        val active = state != OrbState.IDLE
        val pulse = 1f + 0.04f * sin(phase * tau * 3) + level * 0.14f +
            (if (state == OrbState.SPEAKING) 0.05f * sin(phase * tau * 7) else 0f)

        // anillos giratorios
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * d
        paint.color = Color.argb(if (active) 130 else 80, 50, 190, 255)
        paint.pathEffect = DashPathEffect(floatArrayOf(2f * d, 7f * d), 0f)
        canvas.save(); canvas.rotate(phase * 360f, cx, cy)
        canvas.drawCircle(cx, cy, r * 1.62f, paint)
        canvas.restore()
        paint.pathEffect = null
        canvas.save(); canvas.rotate(-phase * 540f, cx, cy)
        paint.strokeWidth = 2.2f * d
        paint.color = Color.argb(150, 70, 220, 255)
        val b1 = cx - r * 1.28f; val b2 = cy - r * 1.28f; val b3 = cx + r * 1.28f; val b4 = cy + r * 1.28f
        canvas.drawArc(b1, b2, b3, b4, 0f, 70f, false, paint)
        canvas.drawArc(b1, b2, b3, b4, 120f, 70f, false, paint)
        canvas.drawArc(b1, b2, b3, b4, 240f, 70f, false, paint)
        canvas.restore()
        paint.strokeWidth = 1.2f * d
        paint.color = Color.argb(90, 50, 190, 255)
        canvas.drawCircle(cx, cy, r * 1.05f * pulse, paint)

        // arco principal: gira más rápido al pensar
        paint.strokeWidth = 3f * d
        paint.color = if (state == OrbState.LISTENING) Color.WHITE else Color.rgb(67, 218, 255)
        val spin = if (state == OrbState.THINKING) phase * 1440f else phase * 120f
        canvas.drawArc(cx - r * 1.15f, cy - r * 1.15f, cx + r * 1.15f, cy + r * 1.15f,
            spin, if (state == OrbState.THINKING) 100f else 250f, false, paint)

        // núcleo
        val rr = r * pulse
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            cx, cy, rr,
            intArrayOf(Color.argb(230, 90, 238, 255), Color.argb(100, 20, 110, 190), Color.TRANSPARENT),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, rr, paint)
        paint.shader = null

        // barras de espectro
        val bars = 56
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 2f * d
        paint.color = Color.argb(190, 70, 220, 255)
        val inner = r * 1.42f
        for (i in 0 until bars) {
            val a = i * tau / bars
            val amp = when (state) {
                OrbState.LISTENING -> level * (0.4f + 0.6f * ((i * 7) % 11) / 10f)
                OrbState.THINKING -> 0.5f + 0.5f * sin(phase * tau * 2 - i * 0.45f)
                OrbState.SPEAKING -> 0.5f + 0.5f * sin(phase * tau * 5 + i * 0.9f)
                OrbState.IDLE -> 0.08f
            }.coerceIn(0f, 1f)
            val len = (3f + 14f * amp) * d
            canvas.drawLine(
                cx + cos(a) * inner, cy + sin(a) * inner,
                cx + cos(a) * (inner + len), cy + sin(a) * (inner + len), paint
            )
        }

        paint.style = Paint.Style.FILL
        paint.strokeCap = Paint.Cap.BUTT
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 11f * d
        paint.letterSpacing = 0.2f
        canvas.drawText(state.label, cx, cy + 4f * d, paint)
        paint.letterSpacing = 0f
    }
}
