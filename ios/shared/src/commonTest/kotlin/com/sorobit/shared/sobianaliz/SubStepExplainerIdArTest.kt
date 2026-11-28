// SubStepExplainer'ın Endonezce ve Arapça dalları (SubStepExplainerId/Ar; Android app/.../abacus/ kopyaları).
// Beklenen cümleler Android kodundan elle türetildi; Android'de bu dalların testi yok.
package com.sorobit.shared.sobianaliz

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SubStepExplainerIdArTest {

    private fun move(base: Long, op: HomeworkOp, n: Long) = StepExplainer.explain(base, op, n)!!.moves.single()

    /** [SobiAnalizDili.language] nesne düzeyinde; her test sonunda Türkçe'ye geri alınır. */
    private fun <T> dilde(dil: String, blok: () -> T): T {
        SobiAnalizDili.language = dil
        try {
            return blok()
        } finally {
            SobiAnalizDili.language = "tr"
        }
    }

    @Test
    fun id_ten_chain_1953_plus_70() = dilde("id") {
        val m = move(1953, HomeworkOp.ADD, 70)
        val ten = m.steps.first { it.role == StepExplainer.Role.TEN }
        assertEquals("Apa arti “tambah 10”?", SubStepExplainer.question(ten, m))
        assertEquals(
            "“tambah 10”: Menambah 10 ke kolom puluhan berarti menambah 1 manik ke kolom ratusan di sebelah kirinya " +
                "(1 manik di kolom kiri bernilai 10 di kolom ini). Tetapi kolom ratusan berisi 9, sudah penuh. " +
                "Menambah 1 di sana juga memakai rumus teman besar: 1 manik masuk ke kolom ribuan, 9 keluar dari kolom ratusan.",
            SubStepExplainer.explain(ten, m),
        )
    }

    @Test
    fun id_why_rule_sub_2003_minus_7() = dilde("id") {
        val t = SubStepExplainer.whyRule(move(2003, HomeworkOp.SUB, 7))
        assertTrue(t.startsWith("Kolom satuan berisi 3; 7 tidak bisa diambil dari 3."), t)
        assertTrue(t.endsWith("Jadi: kurangi 10, tambah 5, kurangi temannya 2."), t)
    }

    @Test
    fun ar_ten_chain_1953_plus_70() = dilde("ar") {
        val m = move(1953, HomeworkOp.ADD, 70)
        val ten = m.steps.first { it.role == StepExplainer.Role.TEN }
        assertEquals("ماذا تعني «أضِف 10»؟", SubStepExplainer.question(ten, m))
        assertEquals(
            "«أضِف 10»: إضافة 10 إلى عمود العشرات تعني إضافة خرزة واحدة إلى عمود المئات الذي على يساره " +
                "(خرزة واحدة في العمود الأيسر تساوي 10 في هذا العمود). لكن في عمود المئات الرقم 9، والعمود ممتلئ. " +
                "وإضافة 1 هناك تكون أيضًا بقاعدة الأصدقاء الكبار: تُضاف خرزة واحدة إلى عمود الآلاف، يُطرح 9 من عمود المئات.",
            SubStepExplainer.explain(ten, m),
        )
    }

    @Test
    fun ar_why_rule() = dilde("ar") {
        val sub = SubStepExplainer.whyRule(move(2003, HomeworkOp.SUB, 7))
        assertTrue(sub.startsWith("في عمود الآحاد الرقم 3؛ لا يمكن طرح 7 من 3."), sub)
        assertTrue(sub.endsWith("لذلك: اطرح 10 ثم أضِف 5 ثم اطرح صديقه 2."), sub)
        // 8 + 6: karma kural, boncuk sayısı sayıya uyumlu ("خرزة واحدة").
        val add = SubStepExplainer.whyRule(move(8, HomeworkOp.ADD, 6))
        assertTrue(add.endsWith("لذلك: أضِف خرزة واحدة ثم اطرح 5 ثم أضِف 10."), add)
    }

    @Test
    fun taninmayan_dil_turkce_kalir() {
        val m = move(1953, HomeworkOp.ADD, 70)
        val ten = m.steps.first { it.role == StepExplainer.Role.TEN }
        dilde("de") { assertEquals("“10 gelir” ne demek?", SubStepExplainer.question(ten, m)) }
        assertEquals("“10 gelir” ne demek?", SubStepExplainer.question(ten, m))
    }
}
