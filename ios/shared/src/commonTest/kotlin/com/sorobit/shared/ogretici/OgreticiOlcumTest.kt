// Öğretici ölçümü ve anket kuralları: beklenenler Android TutorialSurveyPolicyTest.kt,
// TutorialStepAnalytics.kt ve AnalyticsLogger.kt (öğretici olayları) okunarak türetildi.
package com.sorobit.shared.ogretici

import com.sorobit.shared.ders.LessonItem
import com.sorobit.shared.oyun.InMemoryKeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OgreticiOlcumTest {

    private fun oge(tur: Int, kimlik: String): LessonItem =
        LessonItem(stableId = kimlik, type = tur, title = kimlik, offset = 0, isCompleted = false, stepCount = 1)

    // Android TutorialSurveyPolicyTest.part1 ile aynı sıra.
    private val part1 = listOf(
        oge(LessonItem.TYPE_HEADER, "p1_i00_sayilari_abakuste_tanima"),
        oge(LessonItem.TYPE_LESSON, "p1_i01_sayilari_abakuste_tanima"),
        oge(LessonItem.TYPE_LESSON, "p1_i02_2_basamakli_sayilar"),
        oge(LessonItem.TYPE_LESSON, "p1_i03_3_4_5_basamakli_sayilar"),
        oge(LessonItem.TYPE_CHEST, "p1_i04_unite_maratonu"),
        oge(LessonItem.TYPE_HEADER, "p1_i05_kuralsiz_toplama"),
        oge(LessonItem.TYPE_LESSON, "p1_i06_kuralsiz_toplama_1_basamakli"),
        oge(LessonItem.TYPE_LESSON, "p1_i07_kuralsiz_toplama_2_basamakli"),
    )

    @Test
    fun uniteBasiKurali() {
        assertTrue(OgreticiOlcumKurallari.uniteBasiMi(part1, "p1_i01_sayilari_abakuste_tanima"))
        assertTrue(OgreticiOlcumKurallari.uniteBasiMi(part1, "p1_i06_kuralsiz_toplama_1_basamakli"))
        assertFalse(OgreticiOlcumKurallari.uniteBasiMi(part1, "p1_i02_2_basamakli_sayilar"))
        assertFalse(OgreticiOlcumKurallari.uniteBasiMi(part1, "p1_i04_unite_maratonu"))
        assertFalse(OgreticiOlcumKurallari.uniteBasiMi(part1, "yok"))
        val basliksiz = listOf(oge(LessonItem.TYPE_LESSON, "a"), oge(LessonItem.TYPE_LESSON, "b"))
        assertTrue(OgreticiOlcumKurallari.uniteBasiMi(basliksiz, "a"))
        assertFalse(OgreticiOlcumKurallari.uniteBasiMi(basliksiz, "b"))
    }

    @Test
    fun anketOgreticiBasinaBirKez() {
        val defter = OgreticiAnketDefteri(InMemoryKeyValueStore())
        assertTrue(defter.yerAl(part1, "p1_i01_sayilari_abakuste_tanima"))
        assertFalse(defter.yerAl(part1, "p1_i01_sayilari_abakuste_tanima"))
        assertFalse(defter.yerAl(part1, "p1_i02_2_basamakli_sayilar"))
        assertFalse(defter.yerAl(part1, ""))
    }

    @Test
    fun anketGercekListedeIlkDersteCikar() {
        // Uygulamanın ilk öğreticisi (kısım 1'in ilk dersi) ünite başıdır.
        val ogeler = com.sorobit.shared.ders.GlobalLessonData.createLessonItems(1)
        val ilk = ogeler.first { it.type == LessonItem.TYPE_LESSON }
        val defter = OgreticiAnketDefteri(InMemoryKeyValueStore())
        assertTrue(defter.sonAnketYeriAl(1, ilk.stableId))
        assertFalse(defter.sonAnketYeriAl(1, ilk.stableId))
    }

    @Test
    fun zorladiUcuncuDenemedenItibaren() {
        assertFalse(OgreticiOlcumKurallari.zorladiSorulsunMu(OgreticiOlcumSabit.OLCULMEZ))
        assertFalse(OgreticiOlcumKurallari.zorladiSorulsunMu(1))
        assertFalse(OgreticiOlcumKurallari.zorladiSorulsunMu(2))
        assertTrue(OgreticiOlcumKurallari.zorladiSorulsunMu(3))
        assertTrue(OgreticiOlcumKurallari.zorladiSorulsunMu(7))
    }

    @Test
    fun denemeDefteriIlkGecisiSayar() {
        val defter = OgreticiAdimDefteri(InMemoryKeyValueStore())
        assertEquals(1, defter.denemeYaz("t1_a", false))
        assertEquals(2, defter.denemeYaz("t1_a", false))
        assertEquals(3, defter.denemeYaz("t1_a", true))
        // Doğru geçildikten sonra (geri dönüp yeniden cevaplama) ölçülmez.
        assertEquals(OgreticiOlcumSabit.OLCULMEZ, defter.denemeYaz("t1_a", false))
        assertTrue(defter.ilkKezUlasildi("t1_a"))
        assertFalse(defter.ilkKezUlasildi("t1_a"))
        assertTrue(defter.ilkKezBasladi(3))
        assertFalse(defter.ilkKezBasladi(3))
        assertTrue(defter.ilkKezBasladi(4))
    }

    @Test
    fun kovaVeTemizleme() {
        assertEquals("1", OgreticiOlcumKurallari.kova(1))
        assertEquals("4", OgreticiOlcumKurallari.kova(4))
        assertEquals("5+", OgreticiOlcumKurallari.kova(9))
        assertEquals("a b", OgreticiOlcumKurallari.temizle("  a \n  b "))
        assertEquals(100, OgreticiOlcumKurallari.temizle("x".repeat(150)).length)
        assertEquals("t3_2_cocuk_saydi", OgreticiOlcumKurallari.eskiAdimAnahtari(3, 2, "Çocuk saydı!"))
        assertEquals("t3_1_adim", OgreticiOlcumKurallari.eskiAdimAnahtari(3, 1, "?!"))
        assertEquals("0,2 · A + C", OgreticiOlcumKurallari.secimMetni(listOf(2, 0), listOf("A", "B", "C")))
    }

    @Test
    fun adimBilgileriButunOgreticilerdeKimliklidir() {
        for (no in OgreticiKatalogu.numaralar) {
            val icerik = OgreticiKatalogu.icerik(no) ?: continue
            val bilgiler = OgreticiOlcumKurallari.adimBilgileri(icerik) { it }
            for (b in bilgiler) {
                assertNull(b.kimlikSorunu, "öğretici $no adım ${b.sira}: ${b.kimlikSorunu}")
                val adim = icerik.adim(b.sira)!!
                assertEquals(adim.kimlik, b.anahtar)
                assertTrue(adim.abakusTiklanabilir || adim.gecerliSecenekVar())
            }
        }
    }

    @Test
    fun cevapOlayiAndroidParametreleri() {
        val bilgi = OgreticiAdimOlcumBilgisi(3, "t1_soru", "Başlık", OgreticiOlcumSabit.STEP_KIND_ABACUS, "1", null)
        val yanlis = OgreticiOlcumOlaylari.cevapVerildi(1, bilgi, "p1_i01", 2, false, "40")
        assertEquals("tutorial_step_answer", yanlis.ad)
        assertEquals("40", yanlis.metinler["wrong_answer"])
        assertEquals("false", yanlis.metinler["is_correct"])
        assertEquals("2", yanlis.metinler["attempt_bucket"])
        assertEquals(2L, yanlis.sayilar["attempt_no"])
        val dogru = OgreticiOlcumOlaylari.cevapVerildi(1, bilgi, null, 1, true, "1")
        assertNull(dogru.metinler["wrong_answer"])
        assertNull(dogru.metinler["lesson_id"])
        val basladi = OgreticiOlcumOlaylari.ogreticiBasladi(1, "p1_i01", true)
        assertEquals("tutorial_started", basladi.ad)
        assertEquals("true", basladi.metinler["first_time"])
    }
}
