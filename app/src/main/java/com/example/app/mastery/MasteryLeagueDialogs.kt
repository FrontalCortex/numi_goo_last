package com.example.app.mastery

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import com.example.app.AnalyticsLogger
import com.example.app.AvatarArt
import com.example.app.AvatarConfig
import com.example.app.AvatarStore
import com.example.app.AvatarStyle
import com.example.app.AvatarView
import com.example.app.BuildConfig
import com.example.app.DepthButtons
import com.example.app.GlobalLessonData
import com.example.app.R
import com.example.app.appString
import com.google.android.material.button.MaterialButton

/**
 * Ustalık liginin ekranları: madalyon panelinin lig kısmı, lig ekranı (tam sıralama) ve terfi /
 * Elmas liderliği kutlaması. Mantık [MasteryLeague]'de, kayıt [MasteryLeagueRepository]'de.
 *
 * Lig görselleri `res/drawable-nodpi/league_{bronze,silver,gold,sapphire,ruby,diamond}.png`;
 * kilitli (henüz ulaşılmamış) ligler kodda gri tonlanıyor, ayrı görsel gerekmiyor.
 */
object MasteryLeagueDialogs {

    /** Panelde kullanıcının çevresinden gösterilen satır sayısı. */
    private const val MINI_ROWS = 5
    private val MEDALS = listOf("🥇", "🥈", "🥉")

    private var leagueDialog: Dialog? = null

    /** Sıra etiketi: ilk üçte madalya, sonra sayı. */
    internal fun rankText(rank: Int): String = if (rank in 1..MEDALS.size) MEDALS[rank - 1] else rank.toString()

    @DrawableRes
    fun badgeRes(tier: LeagueTier): Int = when (tier) {
        LeagueTier.BRONZE -> R.drawable.league_bronze
        LeagueTier.SILVER -> R.drawable.league_silver
        LeagueTier.GOLD -> R.drawable.league_gold
        LeagueTier.SAPPHIRE -> R.drawable.league_sapphire
        LeagueTier.RUBY -> R.drawable.league_ruby
        LeagueTier.DIAMOND -> R.drawable.league_diamond
    }

    @StringRes
    fun nameRes(tier: LeagueTier): Int = when (tier) {
        LeagueTier.BRONZE -> R.string.ui_lig_bronz
        LeagueTier.SILVER -> R.string.ui_lig_gumus
        LeagueTier.GOLD -> R.string.ui_lig_altin
        LeagueTier.SAPPHIRE -> R.string.ui_lig_safir
        LeagueTier.RUBY -> R.string.ui_lig_yakut
        LeagueTier.DIAMOND -> R.string.ui_lig_elmas
    }

    /** Kilitli lig: gri ve soluk. */
    fun setLocked(view: ImageView, locked: Boolean) {
        if (locked) {
            view.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
            view.imageAlpha = 110
        } else {
            view.clearColorFilter()
            view.imageAlpha = 255
        }
    }

    // ── Madalyon paneli ─────────────────────────────────────────────────────

    /**
     * Madalyon panelinin lig kısmı: mevcut ligin kupası ve adı, lidere kalan kupa ve kullanıcının
     * çevresinden [MINI_ROWS] satır. Satırlara ya da "Tüm sıralama"ya dokununca lig ekranı.
     */
    fun bindEntryPanel(panel: View, unit: MasteryUnit, onOpen: (source: String) -> Unit) {
        val context = panel.context
        val state = MasteryLeagueRepository.current(context, unit)
        val key = MasteryLeagueRepository.seedKey(unit)
        val now = MasteryLeagueRepository.now()
        panel.findViewById<ImageView>(R.id.masteryLeagueBadge).setImageResource(badgeRes(state.tier))
        panel.findViewById<TextView>(R.id.masteryLeagueName).text = appString(nameRes(state.tier))
        panel.findViewById<TextView>(R.id.masteryLeagueTime).text = goalText(state, key, now)
        val rows = MasteryLeague.standings(state, key, now)
        val userIndex = rows.indexOfFirst { it.isUser }
        val from = (userIndex - MINI_ROWS / 2).coerceIn(0, rows.size - MINI_ROWS)
        val mini = panel.findViewById<LinearLayout>(R.id.masteryLeagueMini)
        mini.removeAllViews()
        val binder = RowBinder(context, state.tier, rows)
        for (row in rows.subList(from, from + MINI_ROWS)) {
            mini.addView(binder.inflate(mini, row).apply { setOnClickListener { onOpen("panel_row") } })
        }
        panel.findViewById<TextView>(R.id.masteryLeagueAll).apply {
            text = appString(R.string.ui_lig_tum_siralama) + "  ›"
            setOnClickListener { onOpen("panel_all") }
        }
    }

    /** "Lidere 45 kupa" ya da Elmas lideriyse "Zirvedesin!". */
    private fun goalText(state: LeagueState, key: String, now: Long): String {
        val gap = MasteryLeague.cupsToLead(state, key, now)
        return if (gap <= 0) appString(R.string.ui_lig_zirvedesin) else appString(R.string.ui_lig_lidere_x, gap)
    }

    // ── Lig ekranı ──────────────────────────────────────────────────────────

    /** @param source Ölçüm: panel_row / panel_all / debug. */
    fun showLeague(context: Context, unit: MasteryUnit, source: String) {
        if (leagueDialog?.isShowing == true) return
        MasteryLeagueRepository.syncOnce(context, unit)
        val state = MasteryLeagueRepository.current(context, unit)
        val key = MasteryLeagueRepository.seedKey(unit)
        val now = MasteryLeagueRepository.now()
        val rows = MasteryLeague.standings(state, key, now)
        AnalyticsLogger.logMasteryLeagueView(unit.analyticsId, state.tier.key, rows.first { it.isUser }.rank, source)

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_mastery_league, null)
        view.background = panelBackground(context)

        bindTiers(view.findViewById(R.id.leagueTiers), state.tier)
        val title = view.findViewById<TextView>(R.id.leagueTitle)
        title.text = appString(nameRes(state.tier))
        view.findViewById<TextView>(R.id.leagueRule).text = appString(
            if (state.tier.isTop) R.string.ui_lig_kural_zirve else R.string.ui_lig_kural_lider,
        ) + "\n" + appString(R.string.ui_lig_bilgi)
        view.findViewById<TextView>(R.id.leagueTimeLeft).text = goalText(state, key, now)

        val list = view.findViewById<LinearLayout>(R.id.leagueRows)
        val binder = RowBinder(context, state.tier, rows)
        var userRow: View? = null
        for (row in rows) {
            val item = binder.inflate(list, row)
            list.addView(item)
            if (row.isUser) userRow = item
        }

        val close = view.findViewById<MaterialButton>(R.id.leagueClose)
        close.text = appString(R.string.ui_lig_tamam)
        DepthButtons.style(close, ContextCompat.getColor(context, R.color.lesson_center_blue), 14f)
        close.setOnClickListener { dialog.dismiss() }

        // Yalnız debug derlemesinde: lig adına uzun basınca lidere yetecek kupa eklenir (anında terfi);
        // kurala uzun basınca bir turluk kupa (terfisiz tırmanış). İkisi de tur sonu ilerleme ekranını açar.
        if (BuildConfig.DEBUG) {
            fun debugClimb(cups: Int?) {
                dialog.dismiss()
                val key = MasteryLeagueRepository.seedKey(unit)
                val startMs = MasteryLeagueRepository.now()
                val start = MasteryLeagueRepository.current(context, unit)
                MasteryLeagueRepository.debugLead(context, unit, cups)
                val end = MasteryLeagueRepository.current(context, unit)
                val climb = LeagueClimb.of(start, startMs, end, MasteryLeagueRepository.now(), key)
                MasteryLeagueClimbScreen.showClimb(context, unit, climb) { showLeague(context, unit, "debug") }
            }
            title.setOnLongClickListener { debugClimb(null); true }
            view.findViewById<TextView>(R.id.leagueRule).setOnLongClickListener {
                debugClimb(MasteryLeague.CUPS_PER_ROUND)
                true
            }
        }

        dialog.setCanceledOnTouchOutside(true)
        dialog.setContentView(view)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setOnDismissListener { if (leagueDialog === dialog) leagueDialog = null }
        dialog.show()
        val metrics = context.resources.displayMetrics
        val density = metrics.density
        dialog.window?.setLayout(
            minOf((metrics.widthPixels * 0.92f).toInt(), (460 * density).toInt()),
            (metrics.heightPixels * 0.86f).toInt(),
        )
        leagueDialog = dialog

        // Kullanıcının satırı ortada görünsün.
        val scroll = view.findViewById<ScrollView>(R.id.leagueScroll)
        userRow?.let { target ->
            scroll.post { scroll.scrollTo(0, (target.top - scroll.height / 2 + target.height / 2).coerceAtLeast(0)) }
        }
    }

    private fun bindTiers(container: LinearLayout, current: LeagueTier) {
        val density = container.resources.displayMetrics.density
        container.removeAllViews()
        for (tier in LeagueTier.entries) {
            val size = ((if (tier == current) 60 else 42) * density).toInt()
            container.addView(ImageView(container.context).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    marginStart = (3 * density).toInt()
                    marginEnd = (3 * density).toInt()
                }
                setImageResource(badgeRes(tier))
                scaleType = ImageView.ScaleType.FIT_CENTER
                setLocked(this, tier.ordinal > current.ordinal)
            })
        }
    }

    /** Sıralama satırları; bot adları kimliğe göre sabit (sıra değişse de ad değişmez). */
    internal class RowBinder(private val context: Context, private val tier: LeagueTier, rows: List<LeagueRow>) {
        private val density = context.resources.displayMetrics.density
        private val avatarPx = (38 * density).toInt()
        private val userAvatar: Bitmap = AvatarView.toBitmap(context, AvatarStore.loadActive(context), avatarPx)
        private val names: Map<Int, String> = rows.mapNotNull { it.bot }.sortedBy { it.id }.let { bots ->
            bots.zip(LeagueNames.namesFor(bots, language(context))).associate { it.first.id to it.second }
        }

        fun inflate(parent: ViewGroup, row: LeagueRow): View {
            val item = LayoutInflater.from(context).inflate(R.layout.item_mastery_league_row, parent, false)
            val textColor = if (row.isUser) Color.BLACK else Color.WHITE
            item.background = GradientDrawable().apply {
                cornerRadius = 12f * density
                setColor(if (row.isUser) Color.WHITE else ContextCompat.getColor(context, R.color.panel_background))
                if (row.isUser) setStroke((2 * density).toInt(), ContextCompat.getColor(context, R.color.lesson_center_gold))
            }
            item.findViewById<TextView>(R.id.leagueRowRank).apply {
                text = rankText(row.rank)
                setTextColor(textColor)
            }
            val bot = row.bot
            item.findViewById<TextView>(R.id.leagueRowName).apply {
                text = if (bot == null) appString(R.string.ui_lig_sen) else names[bot.id].orEmpty()
                setTextColor(textColor)
            }
            item.findViewById<TextView>(R.id.leagueRowCups).apply {
                text = row.cups.toString()
                setTextColor(textColor)
            }
            item.findViewById<ImageView>(R.id.leagueRowCupIcon).setImageResource(badgeRes(tier))
            item.findViewById<ImageView>(R.id.leagueRowAvatar).setImageBitmap(
                if (bot == null) userAvatar else AvatarView.toBitmap(context, botAvatar(context, bot), avatarPx),
            )
            return item
        }
    }

    // ── Profil: ünite → lig listesi ─────────────────────────────────────────

    /**
     * Ünitenin adı: "Bölüm 1 - Kuralsız Toplama". Maraton kartının ünite adı (`titleUnit`); körleme
     * maratonlarında yok, o zaman maratondan önceki dersin adı ("… - 2 Saniye Arayla" eki atılarak).
     */
    fun unitLabel(unit: MasteryUnit): String {
        val items = GlobalLessonData.createLessonItems(unit.partId)
        val index = items.indexOfFirst { it.stableId == unit.anchorId }
        val name = items.getOrNull(index)?.titleUnit?.takeIf { it.isNotBlank() }
            ?: items.getOrNull(index - 1)?.title?.substringBefore(" - ")?.takeIf { it.isNotBlank() }
        return if (name == null) appString(R.string.ui_bolum_x, unit.partId) else appString(R.string.ui_bolum_x_x, unit.partId, name)
    }

    /**
     * Profildeki lig göstergesine dokununca: oynanmış her ünite ve ligi (kupa + lig adı), en yüksek
     * lig üstte. Yalnız cihaz kaydından okur.
     */
    fun showUnitLeagues(context: Context) {
        val played = MasteryLeagueRepository.allLocal(context)
            .filterValues { !MasteryLeague.isUntouched(it) }
            .entries.sortedByDescending { it.value.tier }
        if (played.isEmpty()) return
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(16))
            background = panelBackground(context)
        }
        content.addView(TextView(context).apply {
            text = appString(R.string.ui_ustalik)
            setTextColor(Color.WHITE)
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        })
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        for ((unit, state) in played) {
            list.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
                addView(ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                    setImageResource(badgeRes(state.tier))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                })
                addView(TextView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { marginStart = dp(12) }
                    text = unitLabel(unit) + "\n" + appString(nameRes(state.tier))
                    setTextColor(Color.WHITE)
                    textSize = 15f
                })
            })
        }
        content.addView(ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = false
            addView(list)
        })
        val close = MaterialButton(context).apply {
            text = appString(R.string.ui_lig_tamam)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(12) }
            setOnClickListener { dialog.dismiss() }
        }
        DepthButtons.style(close, ContextCompat.getColor(context, R.color.lesson_center_blue), 14f)
        content.addView(close)
        dialog.setCanceledOnTouchOutside(true)
        dialog.setContentView(content)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        val metrics = context.resources.displayMetrics
        // Kısa listede pencere içeriğe göre, uzun listede ekranın en çok %70'i (liste kayar).
        val rowPx = dp(52)
        val wanted = dp(150) + rowPx * played.size
        dialog.window?.setLayout(
            minOf((metrics.widthPixels * 0.86f).toInt(), dp(420)),
            minOf(wanted, (metrics.heightPixels * 0.7f).toInt()),
        )
    }

    // ── Bot avatarı ─────────────────────────────────────────────────────────

    private val HAIR_GIRL = listOf("long", "bobCut", "curly", "pigtails", "curlyBun", "bobBangs", "straightBun", "extraLong", "bunUndercut", "beanie")
    private val HAIR_BOY = listOf("sideShave", "shortCombover", "curlyHighTop", "curly", "buzzcut", "cap", "fade", "beanie", "shortComboverChops", "mohawk")

    /** Tohumdaki seçim sıralarından PERSONAS avatarı; çocuk oyuncu: sakal ve emzik yok. */
    private fun botAvatar(context: Context, bot: LeagueBot): AvatarConfig {
        val style = AvatarStyle.PERSONAS
        fun options(key: String) = AvatarArt.options(context, style, style.tabs.first { it.key == key })
        fun pick(options: List<String>, slot: Int) =
            options.filter { it.isNotEmpty() && it != "pacifier" }.let { it[bot.avatarPicks[slot] % it.size] }
        val values = mapOf(
            "hair" to pick(if (bot.girl) HAIR_GIRL else HAIR_BOY, 0),
            "hairColor" to pick(options("hairColor"), 1),
            "skinColor" to pick(options("skinColor"), 2),
            "eyes" to pick(options("eyes"), 3),
            "nose" to pick(options("nose"), 4),
            "mouth" to pick(options("mouth"), 5),
            "facialHair" to "",
            "body" to pick(options("body"), 6),
            "clothingColor" to pick(options("clothingColor"), 7),
            "backgroundColor" to pick(options("backgroundColor"), 8),
        )
        return AvatarConfig(style, style.defaults + values)
    }

    internal fun language(context: Context): String {
        val locales = context.resources.configuration.locales
        return if (locales.isEmpty) "en" else locales[0].language
    }

    // ── Terfi / zirve kutlaması ─────────────────────────────────────────────

    /**
     * Gösterilmemiş terfi ya da Elmas liderliği varsa bir kez gösterir (ilerleme ekranı, doğrudan
     * terfi adımından: [MasteryLeagueClimbScreen]); kapanınca [then]. Yoksa hemen [then].
     * Madalyon paneli açılırken çağrılıyor; tur sonunda tırmanışla birlikte [MasteryLeagueClimbScreen.showAfterRound].
     */
    fun showPendingResult(context: Context, unit: MasteryUnit, then: () -> Unit) {
        if (MasteryLeagueClimbScreen.isShowing) return
        val pending = MasteryLeagueRepository.takePending(context, unit)
        if (pending == null) {
            then()
            return
        }
        val climb = LeagueClimb.promotionOnly(
            pending.from, pending.to, pending.top,
            MasteryLeagueRepository.current(context, unit), MasteryLeagueRepository.now(),
            MasteryLeagueRepository.seedKey(unit),
        )
        MasteryLeagueClimbScreen.show(context, climb, then)
    }

    internal fun panelBackground(context: Context) = GradientDrawable().apply {
        val density = context.resources.displayMetrics.density
        cornerRadius = 20f * density
        setColor(ContextCompat.getColor(context, R.color.background_color))
        setStroke((2f * density).toInt(), ContextCompat.getColor(context, R.color.lesson_center_blue))
    }
}
