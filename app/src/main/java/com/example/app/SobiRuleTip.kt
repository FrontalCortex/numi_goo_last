package com.example.app

import com.example.app.abacus.ExamplePicker

/**
 * Sobi sekmesinin boş sohbetindeki "zorlandığın kural" önerisi (07.12.2026): hangi kural ve hangi
 * örnek. Saf hesap (Android'e dokunmuyor) ki birim testle denetlensin; ekranı SobiChatFragment kuruyor.
 *
 * Veri [SobiRuleStats.snapshot]: bu cihazdaki abaküslü kuralların (add_/sub_ direct/five/ten/bead)
 * birikmiş doğru/yanlış işlem sayısı. Zihinden ("m_") ve çarpma yok: örnek abaküs ekranında
 * ([MistakeReviewDialog]) gösteriliyor ve [ExamplePicker] yalnızca bu kuralları tanıyor.
 *
 * Neden eşikler: az veriyle (birkaç işlem) "zorlandın" demek hem yanlış hem incitici olabilir;
 * öneri yalnızca belirgin bir zayıflık varken çıkıyor, yoksa ekranda hiçbir şey yok.
 *  - en az [MIN_OPS] işlem (Sobi testinin eşiğiyle aynı, SobiTestPlanner.MIN_OPS),
 *  - en az [MIN_WRONG] yanlış (tek tük hata "zorlanma" değil),
 *  - başarı %[MAX_PERCENT]'in altında.
 * Birden çok kural uyarsa oranı en düşük olan, eşitse daha çok işlemi olan.
 */
object SobiRuleTip {

    const val MIN_OPS = 10
    const val MIN_WRONG = 3
    const val MAX_PERCENT = 75

    private val RULE_KEY = Regex("""^(add|sub)_(direct|five|ten|bead)$""")

    /**
     * Belirgin zayıf kural; yoksa null (öneri gösterilmez). [seen]: haritada dersi oynanmış abaküslü kurallar
     * ([com.example.app.abacus.SobiTestPlanner.abacusSeen]). Görülmemiş kural önerilmez (07.12.2026): kural
     * istatistiğine Sobi örnekleri ve eski hatalı Sobi testleri görülmemiş kural da yazmış olabiliyor; çocuğa
     * hiç öğrenmediği bir kuralda "zorlanıyorsun" demek hem yanlış hem incitici.
     */
    fun pick(entries: List<SobiRuleStats.Entry>, seen: Set<String>): SobiRuleStats.Entry? =
        entries
            .filter { RULE_KEY.matches(it.key) && it.key in seen }
            .filter { it.correct + it.wrong >= MIN_OPS && it.wrong >= MIN_WRONG && percent(it) < MAX_PERCENT }
            .sortedWith(compareBy<SobiRuleStats.Entry>({ percent(it) }, { -(it.correct + it.wrong) }))
            .firstOrNull()

    /**
     * Kuralın tek hamlelik örneği (8 + 7 gibi; [ExamplePicker] 1. düzey): [ilk sayı, ±ikinci].
     * Bulunamazsa null; o zaman öneri de gösterilmez. [seed] her dokunuşta değişsin ki aynı örnek gelmesin.
     */
    fun example(ruleKey: String, seed: Int): List<Int>? {
        val (first, second) = ExamplePicker.pick(ruleKey, seed, level = 1) ?: return null
        return listOf(first, second)
    }

    private fun percent(e: SobiRuleStats.Entry): Int {
        val total = e.correct + e.wrong
        return if (total == 0) 0 else e.correct * 100 / total
    }
}
