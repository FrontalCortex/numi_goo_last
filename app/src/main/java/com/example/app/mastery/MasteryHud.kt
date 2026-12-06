package com.example.app.mastery

import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import com.example.app.R
import com.example.app.appString

/**
 * Tur sırasında ders ekranının üstündeki ustalık göstergeleri: kupa sayacı, seri rozeti ve sayaca
 * uçan "+15". Görünümler kodda ekleniyor; ders yerleşimine dokunulmuyor.
 */
class MasteryHud(
    private val root: ConstraintLayout,
    cups: Int,
    streak: Int,
    /** Sayacın ikonu: mevcut ligin kupası ([MasteryLeagueDialogs.badgeRes]). */
    @androidx.annotation.DrawableRes cupIcon: Int,
) {

    private val context = root.context
    private val density = context.resources.displayMetrics.density
    private val gold = ContextCompat.getColor(context, R.color.lesson_center_gold)
    private val parent = ConstraintLayout.LayoutParams.PARENT_ID

    private val counter = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 15f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        gravity = Gravity.CENTER
        val icon = ContextCompat.getDrawable(context, cupIcon)
        icon?.setBounds(0, 0, dp(24), dp(24))
        setCompoundDrawablesRelative(icon, null, null, null)
        compoundDrawablePadding = dp(6)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = pill()
        text = cups.toString()
    }

    private val flame = ImageView(context).apply { setImageResource(R.drawable.streak_flame_ic) }
    private val label = TextView(context).apply {
        setTextColor(gold)
        textSize = 17f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private val badge = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), dp(3), dp(12), dp(3))
        background = pill()
        addView(flame, LinearLayout.LayoutParams(dp(26), dp(26)))
        addView(label)
        visibility = View.INVISIBLE
    }
    private var flamePulse: ValueAnimator? = null
    /** Seri rozeti görünmeli mi (üstü örtülüyken hatırlanır). */
    private var streakShown = false
    /** Kural kitabı açık: göstergeler gizli, kitap her şeyin üstünde kalsın. */
    private var covered = false
    private val flying = ArrayList<View>()

    init {
        add(counter) {
            topToTop = parent
            endToEnd = parent
            topMargin = dp(TOP_DP)
        }
        add(badge) {
            topToTop = parent
            startToStart = parent
            endToEnd = parent
            topMargin = dp(TOP_DP)
        }
        if (streak >= MasteryRules.STREAK_START) showStreak(streak)
    }

    /** @param gained Bu cevabın kupası (yanlışta 0: seri söner, sayaç değişmez). */
    fun onAnswer(gained: Int, streak: Int, total: Int) {
        if (gained <= 0) {
            hideStreak()
            return
        }
        // Seri başlamadan bir önceki doğruda küçük alev: "bir tane daha".
        if (streak >= MasteryRules.STREAK_START - 1) showStreak(streak)
        fly(gained, total)
    }

    private fun showStreak(streak: Int) {
        val running = streak >= MasteryRules.STREAK_START
        label.text = if (running) appString(R.string.ui_ustalik_seri_x, streak) else "\u200Ex$streak"
        badge.animate().cancel()
        streakShown = true
        badge.visibility = if (covered) View.INVISIBLE else View.VISIBLE
        badge.alpha = 1f
        badge.scaleX = 0.4f
        badge.scaleY = 0.4f
        val size = if (running) 1f else 0.8f
        badge.animate().scaleX(size).scaleY(size).setDuration(350L)
            .setInterpolator(OvershootInterpolator(3f)).start()
        flamePulse?.cancel()
        flamePulse = null
        flame.scaleX = 1f
        flame.scaleY = 1f
        if (running) {
            flamePulse = ValueAnimator.ofFloat(1f, 1.3f, 1f).apply {
                duration = 700L
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener {
                    flame.scaleX = it.animatedValue as Float
                    flame.scaleY = it.animatedValue as Float
                }
                start()
            }
        }
    }

    private fun hideStreak() {
        streakShown = false
        flamePulse?.cancel()
        flamePulse = null
        badge.animate().cancel()
        if (badge.visibility != View.VISIBLE) return
        badge.animate().alpha(0f).setDuration(250L)
            .withEndAction { badge.visibility = View.INVISIBLE }.start()
    }

    private fun fly(gained: Int, total: Int) {
        val text = TextView(context).apply {
            this.text = "\u200E+$gained"
            setTextColor(gold)
            textSize = if (gained > MasteryRules.CUPS_PER_CORRECT) 34f else 26f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setShadowLayer(12f, 0f, 0f, gold)
            alpha = 0f
            if (covered) visibility = View.INVISIBLE
        }
        flying += text
        add(text) {
            topToTop = parent
            bottomToBottom = parent
            startToStart = parent
            endToEnd = parent
            verticalBias = 0.32f
        }
        text.animate().alpha(1f).setDuration(150L).withEndAction {
            val dx = (counter.x + counter.width / 2f) - (text.x + text.width / 2f)
            val dy = (counter.y + counter.height / 2f) - (text.y + text.height / 2f)
            text.animate()
                .translationX(dx).translationY(dy).scaleX(0.4f).scaleY(0.4f)
                .setStartDelay(200L).setDuration(450L)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction {
                    flying.remove(text)
                    root.removeView(text)
                    counter.text = total.toString()
                    counter.scaleX = 1.35f
                    counter.scaleY = 1.35f
                    counter.animate().scaleX(1f).scaleY(1f).setDuration(250L).start()
                }
                .start()
        }.start()
    }

    /**
     * Kural kitabı açılınca göstergeler gizlenir (kitap onların üstünde kalsın),
     * kapanınca geri gelir. Seri rozeti yalnız seri sürüyorsa döner.
     */
    fun setCovered(value: Boolean) {
        if (covered == value) return
        covered = value
        val shown = if (value) View.INVISIBLE else View.VISIBLE
        counter.visibility = shown
        flying.forEach { it.visibility = shown }
        badge.visibility = if (!value && streakShown) View.VISIBLE else View.INVISIBLE
    }

    fun destroy() {
        flamePulse?.cancel()
        flamePulse = null
        (flying + counter + badge).forEach { it.animate().cancel() }
        flying.clear()
    }

    private fun add(view: View, constraints: ConstraintLayout.LayoutParams.() -> Unit) {
        view.elevation = dp(20).toFloat()
        view.outlineProvider = null
        root.addView(
            view,
            ConstraintLayout.LayoutParams(
                ConstraintLayout.LayoutParams.WRAP_CONTENT,
                ConstraintLayout.LayoutParams.WRAP_CONTENT,
            ).apply(constraints),
        )
    }

    private fun pill() = GradientDrawable().apply {
        cornerRadius = 30f * density
        setColor(ContextCompat.getColor(context, R.color.background_color))
        setStroke(dp(2), gold)
    }

    private fun dp(value: Int) = (value * density).toInt()

    private companion object {
        /** İlerleme çubuğunun altı. */
        const val TOP_DP = 42
    }
}
