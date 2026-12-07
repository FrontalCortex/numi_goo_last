package com.example.app

import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout

/**
 * Sobi'nin kendiliğinden açılan konuşma balonu: bir düğmenin solunda, kuyruğu düğmeye bakıyor,
 * birkaç saniye sonra kendiliğinden kapanıyor. Dokununca [show]'a verilen iş yapılıyor (Sobi açılır).
 *
 * Neden: sağ üstteki küçük Sobi kafasını bir çocuk görmeyebilir; takılan çocuğa yardımı biz
 * götürüyoruz (kullanıcı kararı 28.10.2026). Ne zaman açılacağına kullanan ekran karar veriyor
 * (TutorialFragment, AbacusFragment, BlindingLessonFragment, MapSobiTestButton).
 *
 * Balon kökün (ConstraintLayout ya da FrameLayout) en üstüne ekleniyor ve konumu dokunma anındaki
 * çapa görünümün ekrandaki yerinden hesaplanıyor; çapa başka bir panelin içinde olabilir (yanlış
 * cevap paneli). Panelin kayma animasyonu bitmeden çağrılmamalı.
 */
class SobiNudge(private val root: ViewGroup) {

    private val handler = Handler(Looper.getMainLooper())
    private var bubble: View? = null

    val isShowing: Boolean get() = bubble != null

    /**
     * Balonu [anchor]'ın yanında açar. Çapa görünmüyorsa açmaz; dönüş değeri balonun gerçekten
     * eklenip eklenmediği (gösterim olayı yalnızca o zaman atılsın diye).
     */
    fun show(anchor: View, text: String, onTap: () -> Unit): Boolean {
        hide()
        if (!anchor.isShown || anchor.width == 0) return false
        val view = LayoutInflater.from(root.context).inflate(R.layout.view_sobi_nudge, root, false) as TextView
        view.text = text
        view.alpha = 0f
        view.setOnClickListener {
            hide()
            onTap()
        }
        val params = when (root) {
            is ConstraintLayout -> ConstraintLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID
            }
            else -> FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        root.addView(view, params)
        view.bringToFront()
        bubble = view
        view.post {
            if (bubble !== view) return@post
            val a = IntArray(2).also { anchor.getLocationInWindow(it) }
            val r = IntArray(2).also { root.getLocationInWindow(it) }
            val gap = 4 * root.resources.displayMetrics.density
            // Sağdan sola dilde (Arapça) düğmeler ekranın solunda: balon çapanın sağına açılır; kuyruk
            // (bg_sobi_nudge_bubble, start/end) ve kuyruk tarafındaki iç boşluk (paddingEnd) kendiliğinden aynalanıyor.
            val rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val x = if (rtl) (a[0] - r[0]) + anchor.width + gap else (a[0] - r[0]) - view.width - gap
            val y = (a[1] - r[1]) + (anchor.height - view.height) / 2f
            // Öteleme, balonun yerleştiği yere göre: kök iç boşluklu (körleme dersi kökü 10dp) ya da RTL'de
            // "start" sağ kenar olunca balonun sol üstü kökün 0,0'ı değil.
            view.translationX = x - view.left
            view.translationY = y - view.top
            view.scaleX = 0.85f
            view.scaleY = 0.85f
            view.pivotX = if (rtl) 0f else view.width.toFloat()
            view.pivotY = view.height / 2f
            view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start()
        }
        handler.postDelayed({ hide() }, VISIBLE_MS)
        return true
    }

    fun hide() {
        handler.removeCallbacksAndMessages(null)
        val view = bubble ?: return
        bubble = null
        view.animate().cancel()
        view.animate().alpha(0f).setDuration(180).withEndAction { root.removeView(view) }.start()
    }

    private companion object {
        const val VISIBLE_MS = 5000L
    }
}
