package com.example.app.mastery

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.app.BlindingLessonFragment
import com.example.app.DepthButtons
import com.example.app.MainActivity
import com.example.app.R
import com.example.app.appString
import com.google.android.material.button.MaterialButton

/** Ustalık döngüsünün giriş paneli ve tur başlatma. Tur sonu: [MasteryResultPanel]. */
object MasteryDialogs {

    /** Art arda iki dokunuş iki tur açmasın. */
    private const val START_GAP_MS = 800L
    private var lastStartMs = 0L

    private var entryDialog: Dialog? = null

    /** Haritadaki madalyona dokununca: ustalık kupası ve "Oyna". Dışarı dokunma / geri tuşu kapatır. */
    fun showEntry(activity: MainActivity, unit: MasteryUnit) {
        if (entryDialog?.isShowing == true) return
        MasteryProgressRepository.syncOnce(activity, unit)
        MasteryProgressRepository.syncOnce(activity, MasteryUnit.ADDITION_DIRECT)
        val state = MasteryProgressRepository.local(activity, unit)
        // Madalyonun parıltısı ilk açılıştan sonra duruyor.
        if (!state.opened) MasteryProgressRepository.save(activity, unit, state.copy(opened = true))
        MasteryLeagueRepository.syncOnce(activity, unit)
        // Bu ünitenin gösterilmemiş terfisi (ya da Elmas liderliği) varsa önce o, sonra panel.
        MasteryLeagueDialogs.showPendingResult(activity, unit) {
            if (activity.isFinishing || activity.isDestroyed || entryDialog?.isShowing == true) return@showPendingResult
            entryDialog = build(activity, MasteryProgressRepository.totalCups(activity)) { startRound(activity, unit) }.also { dialog ->
                dialog.window?.decorView?.let { panel ->
                    MasteryLeagueDialogs.bindEntryPanel(panel, unit) { source -> MasteryLeagueDialogs.showLeague(activity, unit, source) }
                }
            }
        }
    }

    /** Yeni tur: gizli seviyeden 5 dizi üretip ders ekranını ustalık modunda açar. */
    /** @param source Ölçüm: "panel" (madalyon panelindeki Oyna) ya da "continue" (tur sonundaki Devam). */
    fun startRound(activity: MainActivity, unit: MasteryUnit, source: String = "panel") {
        val now = SystemClock.elapsedRealtime()
        if (now - lastStartMs < START_GAP_MS) return
        lastStartMs = now
        val level = unit.level(MasteryProgressRepository.local(activity, unit).playLevel)
        val operations: List<Any> = unit.round(level, MasteryRules.ROUND_QUESTIONS)
        val fragment = BlindingLessonFragment.newMasteryInstance(operations, unit.id, level.number, source)
        activity.dismissMapLessonOverlayChrome()
        activity.runAbacusOverlayTransaction("mastery.start") {
            if (!activity.isFinishing && !activity.isDestroyed) activity.showAbacusOverlayFragment(fragment)
        }
    }

    private fun build(context: Context, cups: Int, onPlay: () -> Unit): Dialog {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_mastery, null)
        val density = context.resources.displayMetrics.density
        view.background = GradientDrawable().apply {
            cornerRadius = 20f * density
            setColor(ContextCompat.getColor(context, R.color.background_color))
            setStroke((2f * density).toInt(), ContextCompat.getColor(context, R.color.lesson_center_blue))
        }
        view.findViewById<TextView>(R.id.masteryCups).text = appString(R.string.ui_ustalik_kupasi_x, cups)
        val play = view.findViewById<MaterialButton>(R.id.masteryPrimary)
        play.text = appString(R.string.ui_ustalik_oyna)
        DepthButtons.style(play, ContextCompat.getColor(context, R.color.lesson_center_blue), 14f)
        play.setOnClickListener {
            if (!dialog.isShowing) return@setOnClickListener
            dialog.dismiss()
            onPlay()
        }
        dialog.setCanceledOnTouchOutside(true)
        dialog.setContentView(view)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        dialog.window?.setLayout(
            minOf((context.resources.displayMetrics.widthPixels * 0.86f).toInt(), (420 * density).toInt()),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        return dialog
    }
}
