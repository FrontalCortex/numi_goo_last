package com.example.app.mastery

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.app.AnalyticsLogger
import com.example.app.R
import com.example.app.appString

/**
 * Ustalık tanıtım balonu (docs/UNITE_SONU_DONGUSU_TASARIM.md bölüm 25): maraton bittikten sonraki ilk
 * harita gösteriminde ya da sürecin ilk harita gösteriminde ([MasteryIntroRules]), kullanıcının konumuna
 * en yakın bitmiş madalyonun altında, oku madalyonu gösteren balon; madalyon birkaç saniye parlar.
 * Hesap başına en çok 3 gösterim (sayaç `introShows`, kuralsız toplamanın ustalık belgesinde
 * `users/{uid}/masteryProgress/p1_addition_direct`, birleştirmede büyük olan; girişsizde cihazda);
 * herhangi bir ünitede tur tamamlanınca (`roundCompleted`) hiç çıkmaz. Madalyon ekranda tam görününce
 * sayılır; ekran dışındaysa aynı gösterimde kaydırılıp görünene kadar bekler.
 *
 * Balon ve parıltı ekranın içerik katmanında (android.R.id.content) duruyor, satıra her çizimde
 * hizalanıyor (liste kaydırılınca satırla birlikte gider, satır görünmüyorsa gizlenir). Bağlamada
 * yalnız ucuz kontrol ([shouldShow]); kayıtlar [MasteryWork.prewarmMap] ile önden okunmuş.
 * Kapanır: balona dokununca, madalyona dokununca (ustalığa giriş) ya da liste ekrandan kalkınca.
 */
object MasteryIntroBubble {

    private const val GLOW_MS = 4000L
    private const val PREFS = "mastery_intro"

    private var rv: RecyclerView? = null
    private var anchorId: String? = null
    private var bubbleUnit: MasteryUnit? = null
    private var bubble: TextView? = null
    private var arrow: View? = null
    private var halo: View? = null
    private var glow: ValueAnimator? = null
    private var preDraw: ViewTreeObserver.OnPreDrawListener? = null
    private var detach: View.OnAttachStateChangeListener? = null

    /** Bu harita gösteriminde balon görüldü (gösterim başına en çok bir). Ders dönüşünde sıfırlanır. */
    private var displayShown = false
    /** Süreç başladığından beri ders dönüşü oldu mu: olmadıysa sürecin ilk harita gösterimindeyiz. */
    private var returnedThisProcess = false
    /** Bir ünitede tur tamamlandığı görüldü (bir kez görülünce tekrar taranmaz). */
    private var roundSeen = false

    /**
     * Balon az önce göründü ve madalyon parlıyor (ilk [GLOW_MS]). MainActivity hediye Pro uyarısı bu
     * kısa anı bekliyor; balon görünmeden bekliyorsa uyarı açılır, balon onun arkasında sayılmaz ([mapCovered]).
     */
    val isGlowing: Boolean get() = bubble != null && glow?.isRunning == true

    /** Bulut cevabı beklenen ünite: cevap gelince satırı yeniden çizilsin ([MasteryProgressRepository.onChecked]). */
    var waitingFor: MasteryUnit? = null
        private set

    /** Bu oturumda bitmiş maratonun fark edildiği an (ünite kimliği → ms). */
    private val noticedAt = HashMap<String, Long>()

    /** Ders dönüşünde madalyonları yeniden bağlatan dinleyici (harita listesi bağlıyken). */
    var onReturn: (() -> Unit)? = null

    /** Bu oturumda son ders bitişi → haritaya dönüş ([onLessonReturn]). */
    private var lastLessonReturnMs: Long? = null

    /**
     * Ders / sandık bitip haritaya dönülüyor (MainActivity.finalizeMapReturnAfterLessonClaim): yeni bir
     * harita gösterimi. Sürecin ilk gösterimi bitti; açık balon kapanır; maraton tetiği hazır olabilir.
     */
    fun onLessonReturn() {
        lastLessonReturnMs = android.os.SystemClock.elapsedRealtime()
        returnedThisProcess = true
        displayShown = false
        dismiss()
        if (noticedAt.isNotEmpty()) onReturn?.invoke()
    }

    private fun who(): Pair<String?, String> {
        val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
        return uid to (uid ?: "anon")
    }

    /** Şimdiye kadarki gösterim: girişliyse paylaşılan belgeden (eski `introShown` en az 1), değilse cihazdan. */
    private fun shows(context: Context): Int {
        val (uid, who) = who()
        val local = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("shows:$who", 0)
        if (uid == null) return local
        val shared = MasteryProgressRepository.local(context, MasteryUnit.ADDITION_DIRECT)
        return maxOf(local, MasteryIntroRules.effectiveShows(shared.introShows, shared.introShown))
    }

    /** Herhangi bir ünitede tur tamamlandı mı: paylaşılan bayrak ya da cihazdaki ünite kayıtları. */
    private fun roundCompleted(context: Context): Boolean {
        if (roundSeen) return true
        val seen = MasteryProgressRepository.local(context, MasteryUnit.ADDITION_DIRECT).roundCompleted ||
            MasteryUnit.all.any { MasteryProgressRepository.local(context, it).roundsPlayed > 0 }
        if (seen) roundSeen = true
        return seen
    }

    private fun marathonPending(prefs: android.content.SharedPreferences, who: String): Boolean {
        val noticed = prefs.getStringSet("noticed:$who", emptySet()).orEmpty()
        val consumed = prefs.getStringSet("consumed:$who", emptySet()).orEmpty()
        return noticed.any { MasteryIntroRules.marathonReady(true, it in consumed, noticedAt[it], lastLessonReturnMs) }
    }

    /**
     * Bağlamada kontrol ([MasteryIntroRules.decide]). [finished]: satırın maratonu bitmiş (ders ilerlemesi
     * yalnız okunuyor); [isTarget]: satır, kullanıcının konumuna en yakın bitmiş madalyon. Bitmemiş satırda
     * hiçbir şey okunmaz; kayıtlar önbellekte ([MasteryWork.prewarmMap]).
     */
    fun shouldShow(context: Context, unit: MasteryUnit, finished: Boolean, isTarget: Boolean): Boolean {
        if (!finished || displayShown || bubble != null) return false
        val shared = MasteryUnit.ADDITION_DIRECT
        val (uid, who) = who()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val noticedKey = "noticed:$who"
        val noticed = prefs.getStringSet(noticedKey, emptySet()).orEmpty()
        val covered = mapCovered(context)
        val result = MasteryIntroRules.decide(
            rowFinished = true,
            rowNoticed = unit.id in noticed,
            isTarget = isTarget,
            shows = shows(context),
            roundCompleted = roundCompleted(context),
            cloudChecked = uid == null ||
                (MasteryProgressRepository.cloudChecked(unit) && MasteryProgressRepository.cloudChecked(shared)),
            guidePending = com.example.app.MarathonGuideStore.isPending(context),
            mapCovered = covered,
            processDisplay = !returnedThisProcess,
            marathonPending = marathonPending(prefs, who),
        )
        // Harita kapalıyken ertelendi: yatışınca ([onMapSettled]) madalyonlar yeniden bağlanır.
        if (covered) blockedPending = true
        if (result.waitCloud) {
            waitingFor = unit
            val app = context.applicationContext
            MasteryWork.run { MasteryProgressRepository.syncOnce(app, shared) }
        } else if (waitingFor == unit) {
            waitingFor = null
        }
        if (result.note) {
            noticedAt[unit.id] = android.os.SystemClock.elapsedRealtime()
            prefs.edit().putStringSet(noticedKey, noticed + unit.id).apply()
        }
        return result.show
    }

    /** Gösterilecekken harita kapalıydı (ders sonu ekranları, rozet, ders paneli): harita yatışınca yeniden. */
    private var blockedPending = false

    /**
     * Harita üstü yatıştı (MainActivity.pumpPostLessonQueue: ders sonu kuyruğu her adımda dürtülüyor):
     * kapalı olduğu için ertelenen balon varsa madalyonlar yeniden bağlansın.
     */
    fun onMapSettled() {
        if (!blockedPending || displayShown) return
        blockedPending = false
        onReturn?.invoke()
    }

    /** Haritanın üstünde bir şey var mı (ders / sonuç ekranı, rozet, seri, ders paneli). */
    private fun mapCovered(context: Context): Boolean {
        var ctx: Context? = context
        while (ctx is android.content.ContextWrapper && ctx !is com.example.app.MainActivity) ctx = ctx.baseContext
        val main = ctx as? com.example.app.MainActivity ?: return false
        if (main.marathonGuideMapBlockReason() != null) return true
        // Hediye Pro bitiş uyarısı açıkken balon onun arkasında sayılmasın; kapanınca kuyruk dürtülüyor.
        if (main.isGiftProNoticeShowing()) return true
        val coordinator = main.findViewById<ViewGroup>(R.id.coordinator_layout) ?: return false
        return coordinator.findViewWithTag<View>(com.example.app.LessonPanel.TAG) != null
    }

    /**
     * Madalyon ilk kez ekranda göründü: gösterim sayılır (sayaç +1, buluta birleştirmeyle; girişsizde
     * cihazda), ölçüm atılır, hazır maraton tetikleri tüketilir. Satır önden bağlanıp (ekran dışı)
     * hiç görünmezse sayılmaz.
     */
    private fun countDisplay(context: Context) {
        val unit = bubbleUnit ?: return
        displayShown = true
        val (uid, who) = who()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val next = shows(context) + 1
        val noticed = prefs.getStringSet("noticed:$who", emptySet()).orEmpty()
        val consumed = prefs.getStringSet("consumed:$who", emptySet()).orEmpty()
        val ready = noticed.filter {
            MasteryIntroRules.marathonReady(true, it in consumed, noticedAt[it], lastLessonReturnMs)
        }
        prefs.edit().putInt("shows:$who", next).putStringSet("consumed:$who", consumed + ready).apply()
        if (uid != null) {
            val shared = MasteryUnit.ADDITION_DIRECT
            val state = MasteryProgressRepository.local(context, shared)
            MasteryProgressRepository.save(context, shared, state.copy(introShown = true, introShows = maxOf(state.introShows, next)))
        }
        AnalyticsLogger.logMasteryIntroBubbleShown(unit.analyticsId, next)
    }

    private var counted = false

    /** Balonu [unit]'in madalyonunun altında hazırlar; madalyon ekranda görününce sayılır. */
    fun show(recycler: RecyclerView, unit: MasteryUnit) {
        if (displayShown || bubble != null || !recycler.isAttachedToWindow) return
        if (mapCovered(recycler.context)) {
            blockedPending = true
            return
        }
        val content = recycler.rootView.findViewById<ViewGroup>(android.R.id.content) ?: return
        val context = recycler.context
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val fill = ContextCompat.getColor(context, R.color.lesson_center_blue)
        val gold = ContextCompat.getColor(context, R.color.lesson_center_gold)

        counted = false
        bubbleUnit = unit
        rv = recycler
        anchorId = unit.anchorId
        val newArrow = View(context).apply {
            background = GradientDrawable().apply {
                setColor(fill)
                setStroke(dp(2), gold)
            }
            rotation = 45f
            elevation = dp(8).toFloat()
            visibility = View.INVISIBLE
            setOnClickListener { dismiss() }
        }
        val newBubble = TextView(context).apply {
            text = appString(R.string.ui_ustalik_tanitim_balonu)
            setTextColor(android.graphics.Color.WHITE)
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            maxWidth = dp(240)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(2), gold)
            }
            elevation = dp(8).toFloat()
            visibility = View.INVISIBLE
            setOnClickListener { dismiss() }
        }
        val newHalo = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(4), gold)
            }
            alpha = 0f
            isClickable = false
            visibility = View.INVISIBLE
        }
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        content.addView(newHalo, FrameLayout.LayoutParams(dp(76), dp(76)))
        content.addView(newArrow, FrameLayout.LayoutParams(dp(14), dp(14)))
        content.addView(newBubble, FrameLayout.LayoutParams(wrap, wrap))
        arrow = newArrow
        bubble = newBubble
        halo = newHalo


        val listener = ViewTreeObserver.OnPreDrawListener {
            position(content)
            true
        }
        preDraw = listener
        recycler.viewTreeObserver.addOnPreDrawListener(listener)
        val onDetach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = dismiss()
        }
        detach = onDetach
        recycler.addOnAttachStateChangeListener(onDetach)
        recycler.invalidate()
    }

    /** Balonu ve parıltıyı kaldırır (dokunma, ustalığa giriş, liste ekrandan kalktı). */
    fun dismiss() {
        val recycler = rv
        preDraw?.let { recycler?.viewTreeObserver?.removeOnPreDrawListener(it) }
        detach?.let { recycler?.removeOnAttachStateChangeListener(it) }
        glow?.cancel()
        listOfNotNull(bubble, arrow, halo).forEach { (it.parent as? ViewGroup)?.removeView(it) }
        preDraw = null
        detach = null
        glow = null
        bubble = null
        arrow = null
        halo = null
        rv = null
        anchorId = null
        bubbleUnit = null
        counted = false
    }

    /** Madalyonun yerine hizalar; satır listede görünmüyorsa gizler. */
    private fun position(content: ViewGroup) {
        val recycler = rv ?: return
        val b = bubble ?: return
        val a = arrow ?: return
        val h = halo ?: return
        val medal = findMedal(recycler)
        // Üstte ders / sonuç ekranı ya da ders paneli varsa balon onların üstünde kalmasın: gizle.
        if (medal == null || !recycler.isShown || b.width == 0 || mapCovered(recycler.context)) {
            // Ölçülmemişken de INVISIBLE: ölçülür, sonraki karede yerleşir.
            listOf(b, a, h).forEach { it.visibility = View.INVISIBLE }
            return
        }
        val loc = IntArray(2)
        val origin = IntArray(2)
        val list = IntArray(2)
        content.getLocationInWindow(origin)
        recycler.getLocationInWindow(list)
        medal.getLocationInWindow(loc)
        val medalTop = loc[1] - origin[1]
        val medalBottom = medalTop + medal.height
        val listTop = list[1] - origin[1]
        val listBottom = listTop + recycler.height
        // Madalyon listenin görünen alanında tam değilse gizle (kaydırılınca görünür, o zaman sayılır).
        if (medalTop < listTop || medalBottom > listBottom) {
            listOf(b, a, h).forEach { it.visibility = View.INVISIBLE }
            return
        }
        val centerX = loc[0] - origin[0] + medal.width / 2f
        val centerY = medalTop + medal.height / 2f
        val gap = a.height / 2f
        val margin = 8 * content.resources.displayMetrics.density
        val right = (centerX + medal.width / 2f).coerceAtMost(content.width - margin)
        b.x = (right - b.width).coerceAtLeast(margin)
        b.y = medalBottom + gap
        a.x = centerX - a.width / 2f
        a.y = medalBottom + gap - a.height / 2f
        h.x = centerX - h.width / 2f
        h.y = centerY - h.height / 2f
        listOf(b, a, h).forEach { it.visibility = View.VISIBLE }
        if (!counted) {
            counted = true
            countDisplay(recycler.context)
            glow = ValueAnimator.ofFloat(0f, 0.9f, 0.3f, 0.9f, 0.3f, 0.9f, 0f).apply {
                duration = GLOW_MS
                addUpdateListener { h.alpha = it.animatedValue as Float }
                start()
            }
        }
    }

    private fun findMedal(recycler: RecyclerView): View? {
        val id = anchorId ?: return null
        for (i in 0 until recycler.childCount) {
            val medal = recycler.getChildAt(i).findViewById<View>(R.id.masteryMedal) ?: continue
            if (medal.getTag(R.id.masteryMedal) == id && medal.visibility == View.VISIBLE) return medal
        }
        return null
    }
}
