package com.example.app.mastery

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.LayoutInflater
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.example.app.LessonEndMascot
import com.example.app.LessonResultSoundPlayer
import com.example.app.R
import com.example.app.RtlSupport
import com.example.app.appString
import com.example.app.databinding.FragmentLessonResultBinding
import com.example.app.homework.DepthPress

/**
 * Tur sonu: normal ders sonu panelinin yerleşimi (fragment_lesson_result) ders ekranının üstünde
 * açılır. [com.example.app.LessonResult] fragment'ı bilerek kullanılmıyor: o ders ilerlemesi, sandık
 * ve harita dönüş akışını yürütüyor. "Devam" yeni tur açar; geri tuşu ders ekranını kapatır.
 */
class MasteryResultPanel private constructor(private val binding: FragmentLessonResultBinding) {

    private val pending = ArrayList<Runnable>()
    private var counter: ValueAnimator? = null
    private var destroyed = false
    /** Kutular sayıp "Devam" açılınca bir kez (tur sonu sıralama ilerleme ekranı burada açılır). */
    private var onRevealed: (() -> Unit)? = null

    private fun later(delayMs: Long, block: () -> Unit) {
        val task = Runnable { if (!destroyed) block() }
        pending += task
        binding.root.postDelayed(task, delayMs)
    }

    fun destroy() {
        destroyed = true
        pending.forEach { binding.root.removeCallbacks(it) }
        counter?.cancel()
        listOf(binding.root, binding.totalScoreBox, binding.successRateBox, binding.claimButton)
            .forEach { it.animate().cancel() }
    }

    /** Kutular sırayla belirip sayarak dolar, sonra "Devam" açılır. */
    private fun reveal(gained: Int, bestStreak: Int) {
        showBox(binding.totalScoreBox)
        later(BOX_MS) {
            countUp(binding.totalScore, gained, "+") {
                showBox(binding.successRateBox)
                later(BOX_MS) {
                    countUp(binding.successRate, bestStreak, "x") { showButton() }
                }
            }
        }
    }

    private fun showBox(box: View) {
        box.visibility = View.VISIBLE
        box.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(BOX_MS)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    private fun countUp(view: TextView, to: Int, prefix: String, onEnd: () -> Unit) {
        counter = ValueAnimator.ofInt(0, to).apply {
            duration = COUNT_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { view.text = "\u200E$prefix${it.animatedValue}" }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (!destroyed) onEnd()
                }
            })
            start()
        }
    }

    private fun showButton() {
        binding.claimButton.visibility = View.VISIBLE
        binding.claimButton.animate().alpha(1f).setDuration(BUTTON_MS)
            .withEndAction { binding.claimButton.isEnabled = true }.start()
        onRevealed?.let { block ->
            onRevealed = null
            block()
        }
    }

    companion object {
        private const val ENTER_MS = 300L
        private const val BOX_MS = 350L
        private const val COUNT_MS = 800L
        private const val BUTTON_MS = 250L

        fun show(
            root: ConstraintLayout,
            passed: Boolean,
            correct: Int,
            gained: Int,
            bestStreak: Int,
            totalCups: Int,
            onRevealed: (() -> Unit)? = null,
            onContinue: () -> Unit,
        ): MasteryResultPanel {
            val binding = FragmentLessonResultBinding.inflate(LayoutInflater.from(root.context), root, false)
            val panel = MasteryResultPanel(binding)
            panel.onRevealed = onRevealed
            // Ders ekranının kenar boşluğu panelin çevresinde görünmesin.
            root.setPadding(0, 0, 0, 0)
            val id = ConstraintLayout.LayoutParams.PARENT_ID
            binding.root.layoutParams = ConstraintLayout.LayoutParams(0, 0).apply {
                topToTop = id
                bottomToBottom = id
                startToStart = id
                endToEnd = id
            }
            binding.root.elevation = 100f * root.resources.displayMetrics.density
            binding.root.outlineProvider = null

            binding.resultTitle.text = appString(
                if (passed) R.string.ui_ustalik_tur_gecildi else R.string.ui_ustalik_tur_bitti,
            )
            binding.resultSubtitle.visibility = View.VISIBLE
            binding.resultSubtitle.text =
                appString(R.string.ui_ustalik_dogru_x, correct, MasteryRules.ROUND_QUESTIONS) +
                    "\n" + appString(R.string.ui_ustalik_kupasi_x, totalCups)
            binding.totalScoreLabel.text = appString(R.string.ui_ustalik_kupa)
            binding.successRateLabel.text = appString(R.string.ui_ustalik_en_iyi_seri)
            binding.totalScore.text = "0"
            binding.successRate.text = "0"
            binding.claimButton.text = appString(R.string.ui_ustalik_devam)
            binding.claimButton.isEnabled = false
            DepthPress.attach(binding.claimButton)
            binding.claimButton.setOnClickListener {
                binding.claimButton.isEnabled = false
                onContinue()
            }

            root.addView(binding.root)
            binding.root.translationX = root.width.toFloat() * RtlSupport.endSign(root)
            binding.root.animate().translationX(0f).setDuration(ENTER_MS).start()
            LessonResultSoundPlayer.play(root.context)
            val emote = LessonEndMascot.nextSuccess(root.context)
            panel.later(LessonEndMascot.ENTER_DELAY_MS) { binding.mascotView.play(emote) }
            panel.later(ENTER_MS) { panel.reveal(gained, bestStreak) }
            return panel
        }
    }
}
