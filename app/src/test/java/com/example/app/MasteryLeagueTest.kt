package com.example.app

import com.example.app.mastery.LeagueBots
import com.example.app.mastery.LeagueClimb
import com.example.app.mastery.LeagueNames
import com.example.app.mastery.LeagueState
import com.example.app.mastery.LeagueTier
import com.example.app.mastery.MasteryLeague
import com.example.app.mastery.MasteryUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MasteryLeagueTest {

    private val user = "uid_test"
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_800_000_000_000L
    private val round = MasteryLeague.CUPS_PER_ROUND

    private fun joined(tier: LeagueTier = LeagueTier.BRONZE, points: Int = 0, at: Long = t0) =
        LeagueState(tier = tier, points = points, joinedAtMs = at, shownTier = tier, seenMs = at)

    // ── Tohum ve bot eğrileri ───────────────────────────────────────────────────

    @Test
    fun ayniTohumAyniBotlarVeSiralama() {
        val a = LeagueBots.generate(MasteryLeague.seedFor(user, LeagueTier.GOLD), LeagueTier.GOLD)
        val b = LeagueBots.generate(MasteryLeague.seedFor(user, LeagueTier.GOLD), LeagueTier.GOLD)
        assertEquals(a, b)
        assertEquals(LeagueBots.BOT_COUNT, a.size)
        val s = joined(LeagueTier.GOLD, points = 200)
        assertEquals(MasteryLeague.standings(s, user, t0 + 5 * hour), MasteryLeague.standings(s, user, t0 + 5 * hour))
        assertNotEquals(MasteryLeague.seedFor(user, LeagueTier.GOLD), MasteryLeague.seedFor(user, LeagueTier.RUBY))
        assertNotEquals(MasteryLeague.seedFor(user, LeagueTier.GOLD), MasteryLeague.seedFor("baska", LeagueTier.GOLD))
    }

    @Test
    fun botPuaniYavasArtarVeTavaniAsmaz() {
        for (tier in LeagueTier.entries) for (u in 1..20) {
            for (bot in LeagueBots.generate(MasteryLeague.seedFor("u$u", tier), tier)) {
                var last = -1
                for (h in 0..24 * 60 step 6) {
                    val s = bot.score(h * hour)
                    assertTrue(s >= last)
                    assertEquals(0, s % 5)
                    assertTrue(s <= bot.ceiling)
                    last = s
                }
                assertEquals(bot.ceiling, bot.score(3650 * day))
                // Bir oturum (20 dk) içinde neredeyse kıpırdamaz.
                assertTrue(bot.score(20 * 60_000L) - bot.score(0) <= 10)
            }
        }
    }

    // ── Tur tablosu (kalibrasyon) ───────────────────────────────────────────────

    /** Lige girer girmez oynayan çocuğun lider olması için gereken tur (ortalama). */
    private fun roundsToLead(tier: LeagueTier, after: Long = 0L): Double = (1..200).map { u ->
        val s = joined(tier)
        MasteryLeague.cupsToLead(s.copy(seenMs = t0 + after), "u$u", t0 + after).toDouble() / round
    }.average()

    @Test
    fun turTablosuBronzIkiUcTurSonrakilerUzar() {
        val table = LeagueTier.entries.associateWith { roundsToLead(it) }
        val later = LeagueTier.entries.associateWith { roundsToLead(it, 30 * day) }
        LeagueTier.entries.forEach { println("TUR ${it.key}: hemen ${"%.1f".format(table[it])}, 30 gün sonra ${"%.1f".format(later[it])}") }
        assertTrue("bronz ${table[LeagueTier.BRONZE]}", table[LeagueTier.BRONZE]!! in 2.0..3.0)
        for (i in 1 until LeagueTier.entries.size) {
            val ratio = table[LeagueTier.entries[i]]!! / table[LeagueTier.entries[i - 1]]!!
            assertTrue("oran $ratio", ratio in 1.5..2.0)
        }
    }

    @Test
    fun uzunAradanDonenUmutsuzKalmaz() {
        // Bir yıl sonra bile lidere uzaklık, ligin tavanını (başlangıç + büyüme turu) aşmaz.
        for (tier in LeagueTier.entries) for (u in 1..50) {
            val gap = MasteryLeague.cupsToLead(joined(tier), "u$u", t0 + 365 * day)
            val cap = (tier.leaderStartRounds + tier.growthRounds) * round * 1.1 + 5
            assertTrue("${tier.key} $gap", gap <= cap)
        }
    }

    @Test
    fun oynamayanGerideKalir() {
        val s = joined(LeagueTier.SILVER, points = 3 * round)
        val now = MasteryLeague.userRank(s, user, t0)
        val later = MasteryLeague.userRank(s.copy(seenMs = t0 + 5 * day), user, t0 + 5 * day)
        assertTrue("$now → $later", later > now)
    }

    @Test
    fun yeniLigdeAltanBaslarBirTurdaOrtaya() {
        for (tier in LeagueTier.entries) {
            assertEquals(20, MasteryLeague.userRank(joined(tier), user, t0))
        }
        val afterOne = (1..100).map { MasteryLeague.userRank(joined(LeagueTier.BRONZE, round), "u$it", t0) }.average()
        assertTrue("bir tur: $afterOne", afterOne in 6.0..16.0)
    }

    // ── Ünite başına lig ────────────────────────────────────────────────────────

    private val unitA = MasteryUnit.ADDITION_DIRECT.id
    private val unitB = MasteryUnit.ADDITION_FIVE.id
    private val keyA = MasteryLeague.leagueKey(user, unitA)
    private val keyB = MasteryLeague.leagueKey(user, unitB)

    @Test
    fun uniteBasinaBotlarFarkli() {
        assertNotEquals(keyA, keyB)
        for (tier in LeagueTier.entries) {
            assertNotEquals(MasteryLeague.seedFor(keyA, tier), MasteryLeague.seedFor(keyB, tier))
            val a = LeagueBots.generate(MasteryLeague.seedFor(keyA, tier), tier)
            val b = LeagueBots.generate(MasteryLeague.seedFor(keyB, tier), tier)
            assertNotEquals(a, b)
        }
        // Bütün ünitelerin anahtarları ayrı (tohum çakışması yok).
        val seeds = MasteryUnit.all.map { MasteryLeague.seedFor(MasteryLeague.leagueKey(user, it.id), LeagueTier.BRONZE) }
        assertEquals(MasteryUnit.all.size, seeds.toSet().size)
    }

    @Test
    fun birUnitedeTerfiDigeriniEtkilemez() {
        val states = mutableMapOf(unitA to joined(), unitB to joined())
        val need = MasteryLeague.cupsToLead(states.getValue(unitA), keyA, t0 + hour)
        states[unitA] = MasteryLeague.addCups(states.getValue(unitA), need, t0 + hour, keyA)
        assertEquals(LeagueTier.SILVER, states.getValue(unitA).tier)
        // B olduğu gibi: Bronz, puan 0, bekleyen terfi yok.
        assertEquals(joined(), states.getValue(unitB))
        assertFalse(states.getValue(unitB).hasPendingPromotion)
        assertEquals(LeagueTier.SILVER, MasteryLeague.highestTier(states.values))
        assertTrue(MasteryLeague.isUntouched(states.getValue(unitB)))
        assertFalse(MasteryLeague.isUntouched(states.getValue(unitA)))
    }

    @Test
    fun enYuksekLigVeOynanmamisLig() {
        assertEquals(LeagueTier.BRONZE, MasteryLeague.highestTier(emptyList()))
        assertEquals(
            LeagueTier.RUBY,
            MasteryLeague.highestTier(listOf(joined(LeagueTier.GOLD), joined(LeagueTier.RUBY), LeagueState())),
        )
        assertTrue(MasteryLeague.isUntouched(LeagueState()))
        // Başlamış ama oynanmamış lig (yalnız açıldı) de oynanmamış sayılır.
        assertTrue(MasteryLeague.isUntouched(MasteryLeague.start(LeagueState(), t0)))
        assertFalse(MasteryLeague.isUntouched(LeagueState(rounds = 1)))
        assertFalse(MasteryLeague.isUntouched(LeagueState(points = 10)))
    }

    // ── Tur sonu tırmanışı (LeagueClimb) ────────────────────────────────────────

    @Test
    fun siraYukselmediyseTirmanisYok() {
        val s = joined(LeagueTier.GOLD, points = 50)
        assertNull(LeagueClimb.of(s, t0 + hour, s, t0 + hour, keyA))
        // Kupa kazanıp yine aynı sırada kalınırsa da yok (0 kupa = aynı kayıt).
        assertNull(LeagueClimb.of(s, t0 + hour, MasteryLeague.addCups(s, 0, t0 + hour, keyA), t0 + hour, keyA))
    }

    @Test
    fun tirmanistaGecilenBotlarVeSatirlar() {
        val start = joined(LeagueTier.SILVER)
        val now = t0 + hour
        val end = MasteryLeague.addCups(start, 2 * round, now, keyA)
        assertEquals(LeagueTier.SILVER, end.tier)
        val climb = LeagueClimb.of(start, now, end, now, keyA)!!
        assertTrue(climb.hasClimb)
        assertTrue(climb.toRank < climb.fromRank)
        assertEquals(0, climb.fromPoints)
        assertEquals(2 * round, climb.toPoints)
        assertNull(climb.promotedTo)
        assertFalse(climb.celebrates)
        // Aynı anda botlar yerinde: geçilen bot sayısı = sıra farkı, hepsi önce üstte, sonra altta.
        assertEquals(climb.fromRank - climb.toRank, climb.passedBotIds.size)
        for (id in climb.passedBotIds) {
            assertTrue(climb.before.first { it.bot?.id == id }.rank < climb.fromRank)
            assertTrue(climb.after.first { it.bot?.id == id }.rank > climb.toRank)
        }
        // Her iki tabloda da 20 satır, sıralar 1..20.
        assertEquals((1..20).toList(), climb.before.map { it.rank })
        assertEquals((1..20).toList(), climb.after.map { it.rank })
    }

    @Test
    fun terfiAyniEkrandaEnUsteVeYeniLigTablosu() {
        val start = joined(LeagueTier.BRONZE, points = round)
        val now = t0 + 2 * hour
        val end = MasteryLeague.addCups(start, MasteryLeague.cupsToLead(start, keyA, now) + 20, now, keyA)
        assertEquals(LeagueTier.SILVER, end.tier)
        val climb = LeagueClimb.of(start, t0 + hour, end, now, keyA)!!
        assertEquals(LeagueTier.BRONZE, climb.tier)
        assertEquals(LeagueTier.SILVER, climb.promotedTo)
        assertTrue(climb.celebrates)
        assertEquals(1, climb.toRank)
        assertTrue(climb.toPoints > climb.after.filter { !it.isUser }.maxOf { it.cups })
        // Önce üstteki botların hepsi geçildi.
        assertEquals(climb.fromRank - 1, climb.passedBotIds.size)
        // Yeni ligde kullanıcı yerinde (kalan kupa yeni lige geçmediği için en altta).
        val table = climb.newTable!!
        assertEquals(20, table.size)
        assertEquals(MasteryLeague.userRank(end, keyA, now), table.first { it.isUser }.rank)
    }

    @Test
    fun elmasLiderligiKutlanir() {
        val start = joined(LeagueTier.DIAMOND)
        val end = MasteryLeague.addCups(start, MasteryLeague.cupsToLead(start, keyA, t0), t0, keyA)
        val climb = LeagueClimb.of(start, t0, end, t0, keyA)!!
        assertTrue(climb.top)
        assertNull(climb.promotedTo)
        assertEquals(1, climb.toRank)
        assertTrue(climb.celebrates)
    }

    @Test
    fun yalnizTerfiAdimi() {
        val s = joined(LeagueTier.GOLD)
        val climb = LeagueClimb.promotionOnly(LeagueTier.SILVER, LeagueTier.GOLD, top = false, state = s, nowMs = t0, userKey = keyA)
        assertFalse(climb.hasClimb)
        assertEquals(LeagueTier.GOLD, climb.promotedTo)
        assertEquals(20, climb.newTable!!.first { it.isUser }.rank)
    }

    // ── Terfi ───────────────────────────────────────────────────────────────────

    @Test
    fun hepsiniGecinceAnindaTerfi() {
        var s = joined()
        val need = MasteryLeague.cupsToLead(s, user, t0 + hour)
        // Lidere eşit olmak yetmez: geçmek gerekir.
        s = MasteryLeague.addCups(s, need - 1, t0 + hour, user)
        assertEquals(LeagueTier.BRONZE, s.tier)
        assertEquals(need - 1, s.points)
        s = MasteryLeague.addCups(s, 10, t0 + hour, user)
        assertEquals(LeagueTier.SILVER, s.tier)
        assertEquals(0, s.points)
        assertEquals(t0 + hour, s.joinedAtMs)
        assertTrue(s.hasPendingPromotion)
        // Yeni ligde yeni botlar, sondan başlar.
        assertEquals(20, MasteryLeague.userRank(s, user, t0 + hour))
    }

    @Test
    fun elmastaTerfiYokZirveBirKez() {
        var s = joined(LeagueTier.DIAMOND)
        val need = MasteryLeague.cupsToLead(s, user, t0)
        s = MasteryLeague.addCups(s, need, t0, user)
        assertEquals(LeagueTier.DIAMOND, s.tier)
        assertEquals(need, s.points)
        assertTrue(s.topReached)
        assertTrue(s.hasPendingTop)
        assertFalse(s.copy(topShown = true).hasPendingTop)
        assertEquals(1, MasteryLeague.userRank(s, user, t0))
        // Oynamaya devam: puan artmaya sürer.
        assertEquals(need + 50, MasteryLeague.addCups(s, 50, t0, user).points)
    }

    @Test
    fun ilkKupadaLigBaslar() {
        val s = MasteryLeague.addCups(LeagueState(), 30, t0, user)
        assertEquals(t0, s.joinedAtMs)
        assertEquals(30, s.points)
        assertEquals(t0, MasteryLeague.start(LeagueState(), t0).joinedAtMs)
        assertEquals(t0, MasteryLeague.start(s, t0 + day).joinedAtMs)
    }

    @Test
    fun saatGeriAlinincaBotlarGeriGitmez() {
        val s = MasteryLeague.start(joined(LeagueTier.GOLD), t0 + 3 * day)
        val ahead = MasteryLeague.standings(s, user, t0 + 3 * day)
        val back = MasteryLeague.standings(s, user, t0 + day)
        assertEquals(ahead, back)
    }

    // ── Birleştirme ─────────────────────────────────────────────────────────────

    @Test
    fun birlestirmeLigGeriGitmezPuanMax() {
        val phone = joined(LeagueTier.RUBY, points = 40, at = t0 + day)
        val tablet = joined(LeagueTier.GOLD, points = 900, at = t0)
        assertEquals(LeagueTier.RUBY, MasteryLeague.merge(phone, tablet).tier)
        assertEquals(40, MasteryLeague.merge(tablet, phone).points)

        val a = joined(LeagueTier.GOLD, points = 120, at = t0 + hour)
        val b = joined(LeagueTier.GOLD, points = 80, at = t0)
        val m1 = MasteryLeague.merge(a, b)
        val m2 = MasteryLeague.merge(b, a)
        assertEquals(120, m1.points)
        assertEquals(t0, m1.joinedAtMs)
        assertEquals(m1.copy(updatedAtMs = 0), m2.copy(updatedAtMs = 0))
        // Aynı tohum + aynı giriş = her cihazda aynı sıralama.
        assertEquals(MasteryLeague.standings(m1, user, t0 + day), MasteryLeague.standings(m2, user, t0 + day))
    }

    @Test
    fun birlestirmeGosterilenKutlamaTekrarlanmaz() {
        val shown = joined(LeagueTier.SILVER).copy(shownTier = LeagueTier.SILVER)
        val notShown = joined(LeagueTier.SILVER).copy(shownTier = LeagueTier.BRONZE)
        assertFalse(MasteryLeague.merge(shown, notShown).hasPendingPromotion)
        val fresh = LeagueState()
        val merged = MasteryLeague.merge(fresh, joined(LeagueTier.SAPPHIRE, 300))
        assertEquals(LeagueTier.SAPPHIRE, merged.tier)
        assertEquals(300, merged.points)
    }

    // ── "Seni geçti" ipucu ─────────────────────────────────────────────────────

    @Test
    fun gecisAniRakibinPuaniKullaniciyaYetistigiAndir() {
        val key = MasteryLeague.leagueKey(user, "u")
        // Bazı rakiplerin altında kalan, ama zamanla geçilebileceği bir puan: rakipler 7 günde yükselir.
        val state = joined(LeagueTier.GOLD, points = 300)
        val found = (0..400 step 20).mapNotNull { p ->
            MasteryLeague.nextOvertake(state.copy(points = p), key, t0, 7 * day)?.let { p to it }
        }
        assertTrue("bazı puanlarda geçiş olmalı", found.isNotEmpty())
        for ((p, o) in found) {
            val s = state.copy(points = p)
            val elapsedAt = o.atMs - s.joinedAtMs
            // Geçiş anında rakip puana ulaşmış, bir dakika önce ulaşmamış olmalı.
            assertTrue(o.rival.score(elapsedAt) >= p)
            assertTrue(o.rival.score(elapsedAt - 2 * 60_000L) < p)
            assertTrue(o.atMs > t0)
            // Sıra: kullanıcı geçildikten sonraki gerçek sıralama ile aynı.
            assertEquals(MasteryLeague.userRank(s, key, o.atMs), o.rankAfter)
        }
    }

    @Test
    fun baslamamisLigdeGecisYok() {
        assertNull(MasteryLeague.nextOvertake(LeagueState(), "k", t0, 7 * day))
    }

    // ── Adlar ───────────────────────────────────────────────────────────────────

    @Test
    fun adlarGruptaTekrarsizVeDortDilde() {
        for (lang in listOf("tr", "en", "in", "ar")) {
            for (u in 1..40) for (tier in LeagueTier.entries) {
                val names = LeagueNames.namesFor(LeagueBots.generate(MasteryLeague.seedFor("u$u", tier), tier), lang)
                assertEquals(LeagueBots.BOT_COUNT, names.size)
                assertEquals(names.size, names.toSet().size)
                assertTrue(names.all { it.isNotBlank() })
            }
        }
    }
}
