package com.example.app

import com.example.app.abacus.StepExplainer
import com.example.app.homework.AbacusRule
import com.example.app.homework.HomeworkOp
import com.example.app.mastery.MasteryLadder
import com.example.app.mastery.MasteryUnit
import com.example.app.mastery.RuleSequenceGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Kurallı ve çıkarma ünitelerinin ustalık dizileri: her ünite × kendi merdiveninin her seviyesi,
 * binlerce örnek. Her sayı o anki toplamın üstüne (çıkarmada toplamdan) [StepExplainer] ile yeniden
 * sınıflandırılıyor (elde / ödünç zinciri dahil).
 */
class RuleSequenceGeneratorTest {

    private val units = MasteryUnit.all.filter { it.rule != null }
    /**
     * Seviye başına dizi. Bölüm 1 binle ölçülüyor (~160 sn); sonraki bölümlerin üniteleri süre
     * yüzünden 200 ile (pay ölçümünün hatası yine ~±0,02). Ayar yapılırken geçici olarak 1000'e çıkarın.
     */
    private fun perLevel(unit: MasteryUnit) = if (unit.partId == 1) 1000 else 200

    private class Stats(
        var moves: Int = 0,
        var targets: Int = 0,
        val answers: HashMap<Int, Int> = HashMap(),
        var n: Int = 0,
        var digits: Int = 0,
        var zeroDigits: Int = 0,
    )

    private fun measure(unit: MasteryUnit, level: MasteryLadder.Level, random: Random): Stats {
        val spec = unit.rule!!
        val sub = spec.op == HomeworkOp.SUB
        val stats = Stats()
        repeat(perLevel(unit) / 5) {
            for (seq in unit.sequences(level, 5, random)) {
                assertEquals(unit.countFor(level), seq.size)
                var total = 0L
                seq.forEachIndexed { i, signed ->
                    val op = if (i > 0 && sub) HomeworkOp.SUB else HomeworkOp.ADD
                    // Çıkarma ünitesinde ilk sayı artı, sonrakilerin hepsi eksi; toplamada hepsi artı.
                    if (i > 0 && sub) assertTrue("${unit.id} $seq", signed < 0) else assertTrue("${unit.id} $seq", signed > 0)
                    val number = kotlin.math.abs(signed)
                    val digits = if (i == 0) spec.firstDigits(level.digits) else level.digits
                    assertEquals("${unit.id} $seq basamak", digits, number.toString().length)
                    if (i > 0) {
                        stats.digits += digits
                        stats.zeroDigits += number.toString().count { it == '0' }
                    }
                    val e = StepExplainer.explain(total, op, number.toLong())
                    assertTrue("${unit.id} $seq: $total $op $number abaküse sığmıyor", e != null)
                    for (move in e!!.moves) {
                        val rules = StepExplainer.rulesUsed(move)
                        assertTrue("${unit.id} $seq: $total $op $number → $rules", spec.allowed.containsAll(rules))
                        if (move.rule == AbacusRule.TEN && spec.tenRange != null) {
                            assertTrue("${unit.id} $seq: 10'luk rakam ${move.x}", move.x in spec.tenRange!!)
                        }
                        if (i > 0 && spec.sharesMove(move.col, level.digits)) {
                            stats.moves++
                            if (move.rule == spec.target) stats.targets++
                        }
                    }
                    total = e.result
                    assertTrue("${unit.id} $seq: toplam $total", total > 0)
                }
                assertEquals(seq.sum().toLong(), total)
                stats.answers.merge(total.toInt(), 1, Int::plus)
                stats.n++
            }
        }
        return stats
    }

    @Test
    fun yalnizIzinliKurallarHedefOranVeYiginYok() {
        val random = Random(7)
        val failures = ArrayList<String>()
        for (unit in units) for (level in unit.ladder) {
            val s = measure(unit, level, random)
            val share = s.targets.toDouble() / s.moves
            val expected = RuleSequenceGenerator.targetShare(level.number)
            val topAnswer = s.answers.values.max().toDouble() / s.n
            println(
                "ORAN ${unit.id} s${level.number} d${level.digits} n${unit.countFor(level)}: " +
                    "hedef %.2f ölçülen %.2f, en sık cevap %.2f (%s), sıfır rakam %.2f".format(
                        expected, share, topAnswer, s.answers.maxByOrNull { it.value }?.key,
                        s.zeroDigits.toDouble() / s.digits,
                    ),
            )
            if (unit.rule!!.scored && abs(share - expected) > 0.12) failures += "${unit.id} s${level.number} oran $share / $expected"
            // Tek basamakta olası cevap az (5'likte 3 sayıyla yalnız 5–9, en sık ~%32); boncuk kuralı
            // birlikleri 4 ya da 9'da bırakıyor (2 basamakta 149 ~%14).
            val limit = when (level.digits) { 1 -> 0.38; 2 -> 0.18; else -> 0.08 }
            if (topAnswer > limit) failures += "${unit.id} s${level.number} yığılma $topAnswer"
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    @Test
    fun hedefOranSeviyeyleArtar() {
        assertEquals(0.4, RuleSequenceGenerator.targetShare(1), 1e-9)
        assertEquals(0.6, RuleSequenceGenerator.targetShare(MasteryLadder.TOP), 1e-9)
    }

    private fun abs(v: Double) = kotlin.math.abs(v)
}
