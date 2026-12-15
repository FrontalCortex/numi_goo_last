package com.example.app.mastery

/**
 * Tur sonundaki sıralama ilerleme ekranının modeli ([MasteryLeagueClimbScreen]). Saf mantık; birim
 * testi MasteryLeagueTest. Tasarım: docs/UNITE_SONU_DONGUSU_TASARIM.md 20.
 *
 * @param tier        Tırmanışın olduğu lig (terfide eski lig).
 * @param before      Tur başındaki sıralama; boşsa tırmanış adımı yok (yalnız terfi gösterilir).
 * @param after       Tur sonundaki sıralama aynı ligde (terfide kullanıcı 1.).
 * @param passedBotIds Kullanıcının bu turda geçtiği botlar (önceden üstteydi, şimdi altta).
 * @param promotedTo  Terfi olduysa yeni lig; yoksa null.
 * @param top         Elmas'ta ilk liderlik (kutlama aynı adımda, kupa değişmeden).
 * @param newTable    Terfide yeni ligin sıralaması (kullanıcı yerinde); yoksa null.
 */
data class LeagueClimb(
    val tier: LeagueTier,
    val before: List<LeagueRow>,
    val after: List<LeagueRow>,
    val passedBotIds: Set<Int>,
    val promotedTo: LeagueTier?,
    val top: Boolean,
    val newTable: List<LeagueRow>?,
) {
    val hasClimb: Boolean get() = before.isNotEmpty() && after.isNotEmpty()
    val fromRank: Int get() = before.firstOrNull { it.isUser }?.rank ?: 0
    val toRank: Int get() = after.firstOrNull { it.isUser }?.rank ?: 0
    val fromPoints: Int get() = before.firstOrNull { it.isUser }?.cups ?: 0
    val toPoints: Int get() = after.firstOrNull { it.isUser }?.cups ?: 0
    val celebrates: Boolean get() = promotedTo != null || top

    companion object {
        /**
         * Tur başı ([start], [startMs]) ve sonu ([end], [endMs]) kayıtlarından tırmanış. Sıra
         * yükselmediyse, terfi ve ilk Elmas liderliği de yoksa null (ekran açılmaz).
         *
         * Terfide eski ligin son tablosu, kullanıcının tam lider olduğu puanla kuruluyor (terfi anı
         * kayıtta yok; puan sıfırlanıyor): tur başı puanı + o an lidere kalan kupa.
         */
        fun of(start: LeagueState, startMs: Long, end: LeagueState, endMs: Long, userKey: String): LeagueClimb? {
            val before = MasteryLeague.standings(start, userKey, startMs)
            if (end.tier.ordinal > start.tier.ordinal) {
                val toLead = MasteryLeague.cupsToLead(start, userKey, endMs)
                val finalPoints = maxOf(start.points + toLead, start.points + 1)
                val after = MasteryLeague.standings(start.copy(points = finalPoints), userKey, endMs)
                return LeagueClimb(
                    tier = start.tier,
                    before = before,
                    after = after,
                    passedBotIds = passed(before, after),
                    promotedTo = end.tier,
                    top = false,
                    newTable = MasteryLeague.standings(end, userKey, endMs),
                )
            }
            if (end.tier != start.tier) return null
            val after = MasteryLeague.standings(end, userKey, endMs)
            val top = end.topReached && !start.topReached
            val climb = LeagueClimb(start.tier, before, after, passed(before, after), null, top, null)
            return if (climb.toRank < climb.fromRank || top) climb else null
        }

        /**
         * Yalnız terfi / zirve adımı (madalyon açılırken gösterilmemiş terfi): tırmanış yok, yeni
         * ligin tablosu [state]'ten.
         */
        fun promotionOnly(from: LeagueTier, to: LeagueTier, top: Boolean, state: LeagueState, nowMs: Long, userKey: String) =
            LeagueClimb(
                tier = from,
                before = emptyList(),
                after = emptyList(),
                passedBotIds = emptySet(),
                promotedTo = if (top) null else to,
                top = top,
                newTable = MasteryLeague.standings(state, userKey, nowMs),
            )

        /** Önce kullanıcının üstünde olup sonra altında kalan botlar. */
        fun passed(before: List<LeagueRow>, after: List<LeagueRow>): Set<Int> {
            val userBefore = before.first { it.isUser }.rank
            val userAfter = after.first { it.isUser }.rank
            val wasAbove = before.filter { !it.isUser && it.rank < userBefore }.mapNotNull { it.bot?.id }.toSet()
            return after.filter { !it.isUser && it.rank > userAfter && it.bot?.id in wasAbove }.mapNotNull { it.bot?.id }.toSet()
        }
    }
}
