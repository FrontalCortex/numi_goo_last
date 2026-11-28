// SobiAnalizOturumu'nun öğretici kipi (MistakeReviewDialog.forTutorial → startTutorial) ve yapay zekâ
// sohbetinin kararları (sobiContext, suggestionChips, send → onResult, openAiExample). Metin çözücü
// "anahtar(a|b)" yazar. Beklenen değerler Android kodu okunarak türetildi.
package com.sorobit.shared.sobianaliz

import com.sorobit.shared.sobisohbet.SobiDersIciBaglami
import com.sorobit.shared.sobisohbet.SobiDersIciOneriler
import com.sorobit.shared.sobisohbet.SobiSohbetEylemi
import com.sorobit.shared.sobisohbet.SobiSohbetKurallari
import com.sorobit.shared.sobisohbet.SobiSohbetYaniti
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private object OgreticiAnahtarCozucu : SobiMetinCozucu {
    override fun metin(anahtar: String, argumanlar: List<Any>): String =
        if (argumanlar.isEmpty()) "$anahtar()" else "$anahtar(${argumanlar.joinToString("|")})"
}

class SobiAnalizOgreticiTest {

    private fun acilis(
        soru: String? = null, deger: Int = 0, baslangic: Int? = null, hedef: Int? = null, no: Int = 2,
    ) = SobiOgreticiAcilisi(
        adimMetni = "Adim", adimKimligi = "t2_s5", soru = soru, oncekiAdimlar = listOf("Once"),
        ogreticiNo = no, adimSirasi = 5, deger = deger, baslangic = baslangic, hedef = hedef,
    )

    private fun oturum(a: SobiOgreticiAcilisi) = SobiAnalizOturumu(a, OgreticiAnahtarCozucu)

    private fun yanit(text: String?, actions: List<SobiSohbetEylemi> = emptyList(), suggestions: List<String> = emptyList(), limit: Boolean = false) =
        SobiSohbetYaniti("oturum1", text, actions, suggestions, limit, false, 2, 5, 1)

    private fun eylem(kind: String, base: Int = 0, op: String = "add", number: Int = 0, column: Int? = null) =
        SobiSohbetEylemi(kind, base, op, number, base + number, column, null)

    @Test
    fun mufredat() {
        assertEquals(emptyList(), SobiCurriculum.taughtRules(1))
        assertEquals(listOf("add_direct"), SobiCurriculum.taughtRules(2))
        assertEquals("add_ten", SobiCurriculum.exampleRule(5))
        assertEquals("sub_ten", SobiCurriculum.exampleRule(999))
        assertNull(SobiCurriculum.exampleRule(1))
        assertNull(SobiCurriculum.exampleRule(20))
        assertEquals(8, SobiCurriculum.taughtRules(20).size)
    }

    @Test
    fun islem_cozumleme() {
        assertEquals(listOf(434, -86), SobiAnalizAdimlari.parseOperation("434 − 86"))
        assertEquals(listOf(23, 33, -12), SobiAnalizAdimlari.parseOperation("23 + 33 - 12"))
        assertNull(SobiAnalizAdimlari.parseOperation("3 x 4"))
        assertNull(SobiAnalizAdimlari.parseOperation("Abaküsü sıfırla"))
        assertNull(SobiAnalizAdimlari.parseOperation("12"))
        assertNull(SobiAnalizAdimlari.parseOperation(null))
    }

    @Test
    fun soru_adimi_adim_adim_cozdurulur() {
        val o = oturum(acilis(soru = "3 + 4", deger = 3, baslangic = 3, hedef = 7))
        assertTrue(o.ogreticiKipi)
        val ilk = o.baslat(0)!!
        assertEquals(2, o.sayfaSayisi) // birlerde +4 ve sonuç sayfası
        assertTrue(ilk.startsWith("sobi_screen_question_intro(Adim)\n\n"))
        assertEquals(3, o.sayfaDegeri())
        // Öğreticide adım sayfasında da örnek balonu; ilk örnek "Bir örnek ver", zorlaştırma yok.
        val balonlar = o.balonlar()
        assertEquals("sobi_suggest_show_abacus()", balonlar.first().etiket)
        val ornek = balonlar.last()
        assertEquals("sobi_suggest_example()", ornek.etiket)
        assertTrue(ornek.ucretli)
        assertTrue(balonlar.none { it.etiket == "sobi_screen_harder_example()" })
        // Sonuç sayfasında "Derse dön" yazısı ve metni.
        assertTrue(o.kontrolEt(7, listOf(3, 7)).dogru)
        o.ac(1)
        assertEquals("sobi_screen_question_done()", o.mesajlar().last().metin)
    }

    @Test
    fun anlatim_adimi_tek_bilgi_sayfasi() {
        val o = oturum(acilis(deger = 12))
        assertEquals("sobi_screen_lesson_intro(Adim)", o.baslat(0))
        assertEquals(1, o.sayfaSayisi)
        assertEquals("sobi_screen_lesson_step()", o.baslik())
        assertEquals(12, o.sayfaDegeri())
        assertFalse(o.adimSayfasi())
        assertEquals(listOf("sobi_suggest_example()"), o.balonlar().map { it.etiket })
        assertEquals(listOf(SobiDersIciOneriler.KEY_DIDNT_GET, SobiDersIciOneriler.KEY_WHY), o.sohbetOnerileri(true))
        assertEquals(emptyList(), o.sohbetOnerileri(false))
    }

    @Test
    fun sayi_yazma_derste_ornek_yok() {
        val o = oturum(acilis(deger = 0, no = 1))
        o.baslat(0)
        assertTrue(o.balonlar().isEmpty())
    }

    @Test
    fun derste_anlatilan_islem_abakusun_bulundugu_sayfada_acilir() {
        val o = oturum(acilis(soru = "434 - 86", deger = 434, no = 13))
        val ilk = o.baslat(0)!!
        // 0: dersteki adım, 1: 434'ü yaz, 2..: hamleler, son: sonuç.
        assertEquals(2, o.sayfa)
        assertEquals(2, o.enIleriSayfa)
        assertEquals(434, o.sayfaDegeri())
        assertTrue(ilk.startsWith("sobi_screen_lesson_op_intro(434 - 86|Adim)\n\n"))
        assertEquals(1, o.mesajlar().size)
        // ‹ ile dersteki adıma dönülebilir; ilk gelişte anlatım metni yazılır.
        assertEquals("sobi_screen_lesson_intro(Adim)", o.git(0))
        assertEquals("sobi_screen_lesson_step()", o.baslik())
    }

    @Test
    fun ogreticide_ornek_dersin_kuraliyla_acilir() {
        val o = oturum(acilis(deger = 0, no = 2))
        o.baslat(0)
        val hazirlik = o.balonaDokun(0).ornek
        assertNotNull(hazirlik)
        assertNotNull(o.ornegiAc(hazirlik))
        assertTrue(o.adimSayfasi())
        val etiketler = o.balonlar().map { it.etiket }
        assertTrue("sobi_screen_another_example()" in etiketler)
        assertTrue("sobi_screen_harder_example()" in etiketler)
    }

    @Test
    fun bilgi_sayfasinin_baglami_abakus_alanlari_bos() {
        val o = oturum(acilis(soru = null, deger = 12))
        o.baslat(0)
        val b = o.sohbetBaglami(12, listOf(12), "Ders", emptyList())
        assertEquals("t2_s5", b.stepId)
        assertEquals("Adim", b.stepText)
        assertNull(b.base)
        assertNull(b.target)
        assertNull(b.current)
        assertEquals(0, b.attempts)
        assertEquals(2, b.tutorialNumber)
        assertEquals(5, b.stepIndex)
        assertTrue(b.practice)
        assertEquals(listOf("add_direct"), b.taughtRules)
        val p = b.toPayload()
        assertFalse("base" in p)
        assertEquals(emptyList<Int>(), p["valueLog"])
        assertEquals("Ders", p["lessonTitle"])
    }

    @Test
    fun soru_sayfasinin_baglami() {
        val o = oturum(acilis(soru = "3 + 4", deger = 3, baslangic = 3, hedef = 7))
        o.baslat(0)
        o.kontrolEt(5, listOf(3, 4, 5))
        val b = o.sohbetBaglami(3, listOf(3, 4, 5, 3), null, listOf(SobiRuleStatEntry("add_direct", 4, 1)))
        assertNull(b.stepId)
        assertEquals("3 + 4", b.questionText)
        assertEquals(3, b.base)
        assertEquals(7, b.target)
        assertEquals(1, b.attempts)
        assertEquals("Dersteki adım: Adim", b.recentSteps[1])
        assertEquals(3, b.recentSteps.size)
        val p = b.toPayload()
        assertEquals(listOf(mapOf("key" to "add_direct", "correct" to 4, "wrong" to 1)), p["ruleStats"])
        val istek = SobiDersIciBaglami.payload(null, "Neden?", "neden_boyle", b, "tr")
        assertFalse("mode" in istek)
        assertFalse("sessionId" in istek)
        assertEquals("neden_boyle", istek["suggestion"])
        assertEquals(p, istek["context"])
    }

    @Test
    fun analiz_baglami() {
        val o = SobiAnalizOturumu(listOf(8, 6), 4, emptyList(), emptyList(), OgreticiAnahtarCozucu)
        o.baslat(0)
        val b = o.sohbetBaglami(0, listOf(0), "10'luk", emptyList())
        assertEquals("8 + 6", b.questionText)
        assertEquals("Çocuk soruyu yanlış cevapladı: 8 + 6 = 4 (doğrusu 14).", b.recentSteps.first())
        assertNull(b.tutorialNumber)
        assertTrue(b.practice)
    }

    @Test
    fun sobi_cevabi_ve_gosterim() {
        val o = oturum(acilis(soru = "3 + 4", deger = 3, baslangic = 3, hedef = 7))
        o.baslat(0)
        // 3 + 4 beşlik kuralı: parça balonları var, yalnızca "Bunu anlamadım".
        assertEquals(listOf(SobiDersIciOneriler.KEY_DIDNT_GET), o.sohbetOnerileri(true))
        o.gonderimBasladi(0, "Neden?")
        val k = SobiSohbetKurallari
        val c = o.cevapGeldi(
            0,
            yanit("Bak şöyle", listOf(eylem(k.ACTION_SHOW, 3, "add", 4), eylem(k.ACTION_POINT, column = 0)), listOf("anladim")),
            "sinir",
        )
        assertFalse(c.ornekAcildi)
        assertEquals(SobiGosterim(3, true, 4), c.gosterim)
        assertEquals(0, c.isaretSutunu)
        assertEquals("Bak şöyle", o.mesajlar().last().metin)
        assertTrue(o.mesajlar().any { it.cocuktan && it.metin == "Neden?" })
        assertEquals(listOf(SobiDersIciOneriler.KEY_WATCH, "anladim"), o.sohbetOnerileri(true))
        assertEquals(SobiGosterim(3, true, 4), o.sonGosterim())
        // Sohbet sınırı: sınır metni, öneri yok.
        o.gonderimBasladi(0, "Bir daha")
        assertNull(o.sonGosterim())
        val s = o.cevapGeldi(0, yanit(null, limit = true, suggestions = listOf("anladim")), "sinir")
        assertEquals("sinir", s.mesaj)
        assertEquals(emptyList(), o.sohbetOnerileri(true))
    }

    @Test
    fun sobinin_actigi_ornek() {
        val o = oturum(acilis(deger = 0, no = 5))
        o.baslat(0)
        val k = SobiSohbetKurallari
        val c = o.cevapGeldi(0, yanit("Haydi", listOf(eylem(k.ACTION_PRACTICE, 27, "add", 8))), "sinir")
        assertTrue(c.ornekAcildi)
        assertEquals(1, o.sayfa)
        assertEquals(27, o.sayfaDegeri())
        assertEquals("Haydi", o.mesajlar().first().metin)
        assertEquals(2, o.mesajlar().size)
        // Örneğin sonuç sayfasında "Sıradaki soru".
        o.ac(o.sayfaSayisi - 1)
        assertEquals("sobi_screen_example_done_ai(27 + 8|35)", o.mesajlar().last().metin)
        assertEquals(listOf(SobiDersIciOneriler.KEY_NEXT), o.sohbetOnerileri(true))
    }

    @Test
    fun oneri_etiketleri() {
        assertEquals("sobi_suggest_didnt_get", SobiDersIciOneriler.labelKey("bunu_anlamadim"))
        assertEquals("sobi_next_question", SobiDersIciOneriler.labelKey(SobiDersIciOneriler.KEY_NEXT))
        assertNull(SobiDersIciOneriler.labelKey("bilinmeyen"))
        assertTrue(SobiDersIciOneriler.isFree(SobiDersIciOneriler.KEY_WATCH))
        assertFalse(SobiDersIciOneriler.isFree(SobiDersIciOneriler.KEY_WHY))
    }
}
