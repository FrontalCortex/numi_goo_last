package com.example.app.mastery

import android.animation.Animator
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.airbnb.lottie.LottieAnimationView
import com.example.app.DepthButtons
import com.example.app.R
import com.example.app.appString
import com.google.android.material.button.MaterialButton
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Tur sonu sıralama ilerleme ekranı (Duolingo tarzı) ve terfi kutlaması tek ekranda:
 * 1. Kullanıcının satırı eski sırasından yenisine kayar, geçtiği botların üstünden; geçilen satırlar
 *    aşağı iner. Sıra ve lig puanı sayarak artar.
 * 2. Terfide satır en üste varınca kısa duraklama, eski ligin kupası küçülüp söner, yenisi büyüyüp
 *    parlar, konfeti ve "Gümüş Lig'e yükseldin!". Elmas'ta ilk liderlikte kupa değişmeden parlar.
 * 3. Terfide yeni ligin tablosu açılır (kullanıcı yerinde, genelde en altta).
 *
 * Bütün akış ~3 sn; dokunmak sona atlatır. Sistemde animasyonlar kapalıysa doğrudan son hâl.
 * Model [LeagueClimb]; tasarım docs/UNITE_SONU_DONGUSU_TASARIM.md 20.
 */
object MasteryLeagueClimbScreen {

    private const val INTRO_MS = 250L
    private const val CLIMB_MS = 1100L
    private const val PAUSE_MS = 250L
    private const val PROMO_MS = 700L
    private const val HOLD_MS = 300L
    private const val TABLE_MS = 400L

    private var current: Screen? = null

    val isShowing: Boolean get() = current?.dialog?.isShowing == true

    /**
     * Tur sonu (ve debug kısayolu): bu ünitenin gösterilmemiş terfisi burada "gösterildi" diye
     * işaretlenir. Tırmanış yoksa ve terfi de yoksa ekran açılmaz, hemen [then].
     */
    fun showClimb(context: Context, unit: MasteryUnit, climb: LeagueClimb?, then: () -> Unit) {
        if (isShowing) {
            then()
            return
        }
        val pending = MasteryLeagueRepository.takePending(context, unit)
        val promo = pending?.let {
            LeagueClimb.promotionOnly(
                it.from, it.to, it.top,
                MasteryLeagueRepository.current(context, unit), MasteryLeagueRepository.now(),
                MasteryLeagueRepository.seedKey(unit),
            )
        }
        when {
            climb != null && (climb.celebrates || promo == null) -> show(context, climb, then)
            // Tırmanış terfisiz ama eskiden kalmış gösterilmemiş terfi var: önce tırmanış, sonra o.
            climb != null && promo != null -> show(context, climb) { show(context, promo, then) }
            promo != null -> show(context, promo, then)
            else -> then()
        }
    }

    /** [climb]'ı gösterir; kapanınca [then]. Terfi işaretlemesi çağıranda. */
    fun show(context: Context, climb: LeagueClimb, then: () -> Unit) {
        if (isShowing) {
            then()
            return
        }
        current = Screen(context, climb, then).also { it.open() }
    }

    /** Sistemde animasyonlar kapalı mı (geliştirici seçeneği / erişilebilirlik "animasyonları kaldır"). */
    fun animationsOff(context: Context): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        if (scale == 0f) return true
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()
    }

    private enum class Board { NONE, BEFORE, AFTER, NEW }

    private class Screen(private val context: Context, private val climb: LeagueClimb, private val then: () -> Unit) {
        val dialog = Dialog(context)
        private val density = context.resources.displayMetrics.density
        private fun dp(v: Int) = (v * density).toInt()
        private val slot = dp(56)
        private val rowHeight = dp(52)
        private val handler = Handler(Looper.getMainLooper())
        private val animators = ArrayList<Animator>()
        private var finished = false
        private var board = Board.NONE
        /** Satır görünümleri; anahtar bot kimliği, kullanıcı -1. */
        private val rows = HashMap<Int, View>()

        private val oldCup = cupView()
        private val newCup = cupView().apply { alpha = 0f }
        private val glow = View(context).apply {
            alpha = 0f
            background = GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = 62f * density
                colors = intArrayOf(
                    ContextCompat.getColor(context, R.color.lesson_center_gold),
                    Color.TRANSPARENT,
                )
            }
        }
        private val title = TextView(context).apply {
            gravity = Gravity.CENTER
            textSize = 21f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.lesson_center_gold))
        }
        private val subtitle = TextView(context).apply {
            gravity = Gravity.CENTER
            textSize = 15f
            setTextColor(Color.WHITE)
        }
        private val boardView = FrameLayout(context)
        private val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(boardView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        private val button = MaterialButton(context).apply {
            text = appString(R.string.ui_ustalik_devam)
            isAllCaps = false
            textSize = 17f
            alpha = 0f
            isEnabled = false
        }
        private val confetti = LottieAnimationView(context).apply {
            visibility = View.GONE
            isClickable = false
            repeatCount = 0
        }

        private fun cupView() = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = null
        }

        fun open() {
            val content = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
                background = MasteryLeagueDialogs.panelBackground(context)
                isClickable = true
                setOnClickListener { if (!finished) finishNow() }
            }
            val header = FrameLayout(context)
            header.addView(glow, FrameLayout.LayoutParams(dp(124), dp(124), Gravity.CENTER))
            header.addView(oldCup, FrameLayout.LayoutParams(dp(96), dp(96), Gravity.CENTER))
            header.addView(newCup, FrameLayout.LayoutParams(dp(96), dp(96), Gravity.CENTER))
            content.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(124)))
            content.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            content.addView(subtitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            })
            content.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = dp(10)
            })
            content.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply {
                topMargin = dp(12)
            })
            DepthButtons.style(button, ContextCompat.getColor(context, R.color.lesson_center_blue), 14f)
            button.setOnClickListener { dialog.dismiss() }
            // Sıralamaya dokunmak da sona atlatır (ScrollView dokunuşu kendisi tüketiyor).
            scroll.setOnTouchListener { _, e ->
                if (!finished && e.action == MotionEvent.ACTION_DOWN) finishNow()
                false
            }
            val root = FrameLayout(context)
            root.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            root.addView(confetti, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

            // Başlangıç hâli.
            oldCup.setImageResource(MasteryLeagueDialogs.badgeRes(climb.tier))
            newCup.setImageResource(MasteryLeagueDialogs.badgeRes(climb.promotedTo ?: climb.tier))
            title.text = appString(MasteryLeagueDialogs.nameRes(climb.tier))
            subtitle.text = if (climb.hasClimb) appString(R.string.ui_lig_siralama_yukseldi) else ""
            when {
                climb.hasClimb -> fill(climb.before, climb.tier, Board.BEFORE)
                climb.promotedTo == null && climb.newTable != null -> fill(climb.newTable, climb.tier, Board.NEW)
            }

            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.setContentView(root)
            dialog.setCanceledOnTouchOutside(false)
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            dialog.setOnDismissListener {
                stopAll()
                if (current === this) current = null
                then()
            }
            dialog.show()
            val metrics = context.resources.displayMetrics
            dialog.window?.setLayout(
                minOf((metrics.widthPixels * 0.92f).toInt(), dp(460)),
                (metrics.heightPixels * 0.86f).toInt(),
            )
            scroll.post { centerOnUser() }

            if (animationsOff(context)) {
                finishNow()
                return
            }
            var t = INTRO_MS
            if (climb.hasClimb) {
                later(t) { animateClimb() }
                t += CLIMB_MS
            }
            if (climb.celebrates) {
                t += PAUSE_MS
                later(t) { animatePromotion() }
                t += PROMO_MS + HOLD_MS
                if (climb.promotedTo != null && climb.newTable != null) {
                    later(t) { animateNewTable() }
                    t += TABLE_MS
                }
            }
            later(t) { finishNow() }
        }

        private fun later(delayMs: Long, block: () -> Unit) {
            handler.postDelayed({ if (!finished) block() }, delayMs)
        }

        private fun track(animator: Animator): Animator = animator.also { animators += it }

        private fun stopAll() {
            handler.removeCallbacksAndMessages(null)
            animators.forEach { it.cancel() }
            animators.clear()
            listOf(oldCup, newCup, glow, title, boardView).forEach { it.animate().cancel() }
        }

        /** Satırları yerleştirir: her satır kendi sırasının yuvasında (translationY). */
        private fun fill(list: List<LeagueRow>, tier: LeagueTier, state: Board) {
            boardView.removeAllViews()
            rows.clear()
            val binder = MasteryLeagueDialogs.RowBinder(context, tier, list)
            for (row in list) {
                val item = binder.inflate(boardView, row)
                item.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight)
                item.translationY = ((row.rank - 1) * slot).toFloat()
                if (row.isUser) item.translationZ = dp(6).toFloat()
                boardView.addView(item)
                rows[key(row)] = item
            }
            boardView.minimumHeight = list.size * slot
            boardView.layoutParams = boardView.layoutParams.apply { height = list.size * slot }
            board = state
        }

        private fun key(row: LeagueRow) = row.bot?.id ?: -1

        private fun userY(): Int = rows[-1]?.translationY?.toInt() ?: 0

        private fun centerOnUser() {
            scroll.scrollTo(0, (userY() - scroll.height / 2 + rowHeight / 2).coerceAtLeast(0))
        }

        private fun setRowTexts(view: View, row: LeagueRow) {
            view.findViewById<TextView>(R.id.leagueRowRank).text = MasteryLeagueDialogs.rankText(row.rank)
            view.findViewById<TextView>(R.id.leagueRowCups).text = row.cups.toString()
        }

        /** 1. adım: satırlar eski yuvadan yenisine; kullanıcı geçtiklerinin üstünden, sayarak. */
        private fun animateClimb() {
            val from = climb.before.associate { key(it) to (it.rank - 1) * slot }
            val to = climb.after.associate { key(it) to (it.rank - 1) * slot }
            val user = rows[-1] ?: return
            val rankView = user.findViewById<TextView>(R.id.leagueRowRank)
            val cupsView = user.findViewById<TextView>(R.id.leagueRowCups)
            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = CLIMB_MS
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { a ->
                    val f = a.animatedValue as Float
                    for ((k, v) in rows) {
                        val y0 = from[k] ?: continue
                        val y1 = to[k] ?: continue
                        v.translationY = y0 + (y1 - y0) * f
                    }
                    val lift = 1f + 0.06f * sin(PI * f).toFloat()
                    user.scaleX = lift
                    user.scaleY = lift
                    rankView.text = MasteryLeagueDialogs.rankText(
                        (climb.fromRank + (climb.toRank - climb.fromRank) * f).roundToInt(),
                    )
                    cupsView.text = (climb.fromPoints + (climb.toPoints - climb.fromPoints) * f).roundToInt().toString()
                    centerOnUser()
                }
            }
            animator.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (finished) return
                    user.scaleX = 1f
                    user.scaleY = 1f
                    for (row in climb.after) rows[key(row)]?.let { setRowTexts(it, row) }
                    board = Board.AFTER
                }
            })
            track(animator).start()
        }

        private fun promotionText(): String = if (climb.promotedTo != null) {
            appString(R.string.ui_lig_yukseldin_x, appString(MasteryLeagueDialogs.nameRes(climb.promotedTo)))
        } else {
            appString(R.string.ui_lig_elmas_lider)
        }

        private fun promotionSubtitle(): String = appString(
            if (climb.promotedTo != null) R.string.ui_lig_herkesi_gectin else R.string.ui_lig_kural_zirve,
        )

        /** 2. adım: eski kupa küçülüp söner, yenisi büyüyüp parlar; konfeti ve "… yükseldin!". */
        private fun animatePromotion() {
            val shrinkOld = AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(oldCup, View.ALPHA, 1f, 0f),
                    ObjectAnimator.ofFloat(oldCup, View.SCALE_X, 1f, 0.4f),
                    ObjectAnimator.ofFloat(oldCup, View.SCALE_Y, 1f, 0.4f),
                )
                duration = 300
            }
            val growNew = AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(newCup, View.ALPHA, 0f, 1f),
                    ObjectAnimator.ofFloat(newCup, View.SCALE_X, 0.3f, 1f),
                    ObjectAnimator.ofFloat(newCup, View.SCALE_Y, 0.3f, 1f),
                )
                duration = 500
                startDelay = 200
                interpolator = OvershootInterpolator(2.4f)
            }
            val shine = AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(glow, View.ALPHA, 0f, 1f, 0.55f),
                    ObjectAnimator.ofFloat(glow, View.SCALE_X, 0.5f, 1.3f, 1.15f),
                    ObjectAnimator.ofFloat(glow, View.SCALE_Y, 0.5f, 1.3f, 1.15f),
                )
                duration = 600
                startDelay = 200
            }
            track(AnimatorSet().apply { playTogether(shrinkOld, growNew, shine) }).start()
            handler.postDelayed({
                if (finished) return@postDelayed
                title.text = promotionText()
                subtitle.text = promotionSubtitle()
                title.scaleX = 0.7f
                title.scaleY = 0.7f
                title.animate().scaleX(1f).scaleY(1f).setDuration(350).setInterpolator(OvershootInterpolator(2f)).start()
                runCatching {
                    confetti.setAnimation("confetti_anim.json")
                    confetti.visibility = View.VISIBLE
                    confetti.playAnimation()
                }
            }, 200)
        }

        /** 3. adım: yeni ligin tablosu, kullanıcı yerinde. */
        private fun animateNewTable() {
            val table = climb.newTable ?: return
            val to = climb.promotedTo ?: return
            boardView.animate().alpha(0f).setDuration(150).withEndAction {
                if (finished) return@withEndAction
                fill(table, to, Board.NEW)
                scroll.post { centerOnUser() }
                boardView.animate().alpha(1f).setDuration(250).start()
            }.start()
        }

        /** Son hâl (akış bitti, dokunuldu ya da animasyonlar kapalı): hareketsiz. */
        fun finishNow() {
            if (finished) return
            finished = true
            stopAll()
            if (climb.celebrates) {
                oldCup.alpha = 0f
                newCup.alpha = 1f
                newCup.scaleX = 1f
                newCup.scaleY = 1f
                glow.alpha = 0.55f
                glow.scaleX = 1.15f
                glow.scaleY = 1.15f
                title.text = promotionText()
                title.scaleX = 1f
                title.scaleY = 1f
                subtitle.text = promotionSubtitle()
            }
            boardView.alpha = 1f
            val table = climb.newTable
            val to = climb.promotedTo
            when {
                to != null && table != null -> if (board != Board.NEW) fill(table, to, Board.NEW)
                climb.hasClimb -> if (board != Board.AFTER) fill(climb.after, climb.tier, Board.AFTER)
            }
            rows[-1]?.let { it.scaleX = 1f; it.scaleY = 1f }
            scroll.post { centerOnUser() }
            button.alpha = 1f
            button.isEnabled = true
        }
    }
}
