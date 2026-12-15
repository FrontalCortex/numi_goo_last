package com.example.app

import com.example.app.SobiRuleStats.Entry
import com.example.app.abacus.StepExplainer
import com.example.app.homework.HomeworkOp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [SobiRuleTip]: öneri yalnızca belirgin zayıflıkta; örnek o kuralı kullanan, abaküste çözülebilen işlem. */
class SobiRuleTipTest {

    /** Bütün abaküslü kuralların dersi görülmüş. */
    private val ALL = setOf("add_direct", "add_five", "add_ten", "add_bead", "sub_direct", "sub_five", "sub_ten", "sub_bead")

    @Test
    fun veri_yoksa_ya_da_azsa_oneri_yok() {
        assertNull(SobiRuleTip.pick(emptyList(), ALL))
        // 9 işlem: eşiğin altında, oran ne kadar kötü olursa olsun.
        assertNull(SobiRuleTip.pick(listOf(Entry("add_ten", 0, 9)), ALL))
    }

    @Test
    fun basari_yuksekse_oneri_yok() {
        assertNull(SobiRuleTip.pick(listOf(Entry("add_ten", 40, 10)), ALL)) // %80
        assertNull(SobiRuleTip.pick(listOf(Entry("add_five", 3, 1), Entry("sub_ten", 15, 5)), ALL)) // az veri; %75 sınırda
    }

    @Test
    fun en_dusuk_oranli_kural_secilir() {
        val pick = SobiRuleTip.pick(
            listOf(
                Entry("add_ten", 14, 6), // %70
                Entry("sub_five", 5, 5), // %50
                Entry("add_direct", 50, 1),
            ),
            ALL,
        )
        assertEquals("sub_five", pick?.key)
    }

    @Test
    fun gorulmemis_kural_onerilmez() {
        // Yalnızca kuralsız toplama dersi oynanmış; istatistikte (Sobi örneği, eski hatalı test) boncuk
        // kuralı çok kötü görünse de öneri çıkmaz (07.12.2026).
        val entries = listOf(Entry("add_bead", 0, 20), Entry("add_ten", 2, 15), Entry("add_direct", 30, 2))
        assertNull(SobiRuleTip.pick(entries, setOf("add_direct")))
        assertEquals("add_ten", SobiRuleTip.pick(entries, setOf("add_direct", "add_ten"))?.key)
    }

    @Test
    fun esit_oranda_cok_islemli_kural() {
        val pick = SobiRuleTip.pick(listOf(Entry("add_five", 5, 5), Entry("sub_ten", 10, 10)), ALL)
        assertEquals("sub_ten", pick?.key)
    }

    @Test
    fun zihinden_ve_carpma_anahtarlari_sayilmaz() {
        assertNull(SobiRuleTip.pick(listOf(Entry("m_add_ten", 0, 20), Entry("mulA_2x1", 0, 20)), ALL))
    }

    @Test
    fun her_kuralin_ornegi_o_kurali_kullanan_tek_hamle() {
        for (key in listOf("add_direct", "add_five", "add_ten", "add_bead", "sub_direct", "sub_five", "sub_ten", "sub_bead")) {
            for (seed in 0..20) {
                val nums = SobiRuleTip.example(key, seed)
                assertNotNull("$key örneği yok", nums)
                assertEquals(2, nums!!.size)
                val sub = key.startsWith("sub_")
                if (sub) assertTrue(nums[1] < 0) else assertTrue(nums[1] > 0)
                // Abaküs ekranı (MistakeReviewDialog.canReview) bu işlemi StepExplainer ile adımlara bölüyor.
                val plan = StepExplainer.explain(nums[0].toLong(), if (sub) HomeworkOp.SUB else HomeworkOp.ADD, Math.abs(nums[1]).toLong())
                assertNotNull("$key örneği çözülemiyor: $nums", plan)
                assertTrue(nums[0] in 0..99999 && nums.sum() >= 0)
                val rules = plan!!.moves.flatMap { StepExplainer.rulesUsed(it) }.map { (if (sub) "sub_" else "add_") + it.key }
                assertTrue("$key örneği o kuralı kullanmıyor: $nums", key in rules)
            }
        }
    }
}
