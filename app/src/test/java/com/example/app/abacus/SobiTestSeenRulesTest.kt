package com.example.app.abacus

import com.example.app.abacus.SobiTestPlanner.RuleScore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hata kaydı (07.12.2026): ilk dersleri bitmiş çocuğa Sobi testinin panelinde "kuralsız toplama" yazıyor,
 * sorularda boncuk kuralı dahil bütün toplama kuralları çıkıyordu. Sebep: test abaküslü kuralların
 * "görüldüğünü" kural istatistiğinden sayıyordu; istatistiğe derste görülmemiş kurallar da yazılabiliyor
 * (Sobi ekranındaki örnekler, öğretmen ödevi, aynı cihazdaki başka hesap, önceki hatalı testlerin kendisi).
 * Artık görülme haritadaki ders ilerlemesinden ([SobiTestPlanner.seenFromLessons]).
 */
class SobiTestSeenRulesTest {

    /** İstatistik "kirli": kuralsız toplama dışındaki kurallar derste hiç görülmemiş ama sayımı var. */
    private val dirty = listOf(
        RuleScore("add_direct", 30, 5),
        RuleScore("add_five", 4, 12),
        RuleScore("add_ten", 3, 14),
        RuleScore("add_bead", 1, 15),
        RuleScore("sub_ten", 2, 11),
        RuleScore("m_add_ten", 0, 12),
        RuleScore("mulA_2x1", 1, 12),
    )

    @Test
    fun yalniz_kuralsiz_toplama_gormus_cocuga_baska_kural_cikmaz() {
        val seen = setOf("add_direct")
        for (seed in 0 until 40) {
            for (offset in -1..1) {
                val plan = SobiTestPlanner.plan(dirty, emptyMap(), offset, seed, lessonSeen = seen)
                    ?: error("plan yok: seed $seed")
                assertEquals(listOf("add_direct"), plan.weak.map { it.key })
                assertTrue(plan.mentalWeak.isEmpty())
                for (q in plan.questions) {
                    val used = SobiTestPlanner.rulesOf(q.question)
                    assertTrue("seed $seed: ${q.question.op} ${q.question.numbers} → $used",
                        q.question.op == com.example.app.homework.HomeworkOp.ADD && !q.mental && used == setOf("add_direct"))
                }
            }
        }
    }

    @Test
    fun panelde_kuralsiz_yazip_soruda_boncuk_cikmaz() {
        // Kullanıcının gördüğü durum: öbür kuralların sayımı az (10 işlemin altı) olduğu için zayıf kural
        // "kuralsız toplama" seçiliyordu (panel bunu yazıyor), ama az sayımlı kurallar yine de hem izin
        // verilen hamlelere hem pekiştirme sorularına giriyordu: sorularda 5'lik, 10'luk, boncuk.
        val few = listOf(RuleScore("add_direct", 30, 5), RuleScore("add_five", 3, 1), RuleScore("add_ten", 2, 2), RuleScore("add_bead", 1, 3))
        for (seed in 0 until 40) {
            val choice = SobiTestPlanner.choose(few, emptyMap(), setOf("add_direct"))!!
            assertEquals(listOf("add_direct"), choice.weak.map { it.key })
            assertEquals(emptyList<String>(), choice.alsoRules)
            val plan = SobiTestPlanner.plan(few, emptyMap(), 0, seed, lessonSeen = setOf("add_direct"))!!
            for (q in plan.questions) {
                assertEquals("seed $seed: ${q.question.numbers}", setOf("add_direct"), SobiTestPlanner.rulesOf(q.question))
            }
        }
    }

    @Test
    fun ayrica_listesi_sorularla_tutarli() {
        // Kuralsız, 5'lik ve 10'luk toplama görülmüş; 10'luk zayıf. Panel "ayrıca" listesinde sorularda
        // çıkabilecek öbür kuralları yazıyor; hiçbir soru bu iki listenin dışına çıkmıyor.
        val scores = listOf(RuleScore("add_direct", 40, 2), RuleScore("add_five", 30, 3), RuleScore("add_ten", 12, 10),
            RuleScore("add_bead", 0, 20), RuleScore("sub_ten", 0, 20))
        val seen = setOf("add_direct", "add_five", "add_ten")
        val choice = SobiTestPlanner.choose(scores, emptyMap(), seen)!!
        assertEquals(listOf("add_ten"), choice.weak.map { it.key })
        assertEquals(listOf("add_direct", "add_five"), choice.alsoRules)
        val shown = choice.weak.map { it.key }.toSet() + choice.alsoRules
        for (seed in 0 until 30) {
            val plan = SobiTestPlanner.plan(scores, emptyMap(), 1, seed, lessonSeen = seen)!!
            for (q in plan.questions) assertTrue("${q.question.numbers}", SobiTestPlanner.rulesOf(q.question).all { it in shown })
        }
    }

    @Test
    fun abakussuz_ve_yedek_yol_da_gorulmeyen_kurala_dusmez() {
        // Yedek yol (tek basamaklı çıkarmada ExamplePicker): 10'luk çıkarma görülmüş, 5'lik çıkarma görülmemiş.
        val allowed = setOf("sub_direct", "sub_ten")
        val rnd = kotlin.random.Random(3)
        for (level in listOf(1, 2, 5, 10)) {
            for (withAbacus in listOf(true, false)) {
                repeat(20) {
                    val q = SobiTestPlanner.question("sub_ten", level, allowed, rnd, withAbacus) ?: return@repeat
                    val used = SobiTestPlanner.rulesOf(q.question)
                    assertTrue("$level ${q.question.numbers} $used", "sub_ten" in used && used.all { it in allowed })
                }
            }
        }
        // Körlemede görülmüş kural abaküslüde de görülmüş sayılır; "m_" olmayan körleme anahtarı değil.
        assertEquals(setOf("add_direct", "add_ten"), SobiTestPlanner.abacusSeen(setOf("add_direct", "m_add_ten", "mulA_2x1", "mulM_2x1")))
    }

    @Test
    fun ders_gorulmemisse_test_yok() {
        // İlk 3 ders ("sayıları abaküste tanıma") kural öğretmiyor: istatistik ne derse desin test kurulmaz,
        // panel "Biraz ders çöz…" der.
        assertNull(SobiTestPlanner.plan(dirty, emptyMap(), 0, 1, lessonSeen = emptySet()))
        fun h(id: String) = SobiTestPlanner.LessonMark(id, isHeader = true, finished = false)
        fun l(id: String, done: Boolean) = SobiTestPlanner.LessonMark(id, isHeader = false, finished = done)
        val part1 = listOf(
            h("p1_i00_sayilari_abakuste_tanima"), l("p1_i01", true), l("p1_i02", true), l("p1_i03", true), l("p1_i04", false),
            h("p1_i05_kuralsiz_toplama"), l("p1_i06", false),
        )
        assertEquals(emptySet<String>(), SobiTestPlanner.seenFromLessons(part1))
        // Kuralsız toplamanın bir adımı oynanınca yalnızca o kural.
        val next = part1.dropLast(1) + l("p1_i06", true) + h("p1_i11_5_lik_toplama") + l("p1_i12", false)
        assertEquals(setOf("add_direct"), SobiTestPlanner.seenFromLessons(next))
    }
}
