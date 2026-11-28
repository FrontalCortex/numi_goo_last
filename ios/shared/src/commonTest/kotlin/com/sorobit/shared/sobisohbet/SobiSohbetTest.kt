// Sobi sekmesi sohbeti: sunucu yanıtı çözümü, ekran kuralları, istemci durumu ve sahte servisin
// kullandığı sunucu kuralları. Beklenen değerler Android SobiChatFragment / ServerSobi / SobiBalanceBar
// ve functions/sobi kodu okunarak türetildi.
package com.sorobit.shared.sobisohbet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SobiSohbetTest {

    private fun eylem(kind: String, base: Int = 0, op: String = "", number: Int = 0, result: Int = 0, part: Int? = null) =
        SobiSohbetEylemi(kind, base, op, number, result, null, part)

    private fun yanit(
        id: String = "oturum123",
        text: String? = "Merhaba",
        actions: List<SobiSohbetEylemi> = emptyList(),
        turnLimit: Boolean = false,
        index: Int? = 1,
    ) = SobiSohbetYaniti(id, text, actions, emptyList(), turnLimit, false, 2, 5, index)

    // ── Çözüm ──────────────────────────────────────────────────────────────

    @Test
    fun eylem_cozumu() {
        val k = SobiSohbetCozucu
        assertEquals(eylem("test"), k.action(mapOf("tur" to "test")))
        assertEquals(eylem("ders", part = 3), k.action(mapOf("tur" to "ders", "bolum" to 3)))
        assertNull(k.action(mapOf("tur" to "ders", "bolum" to 7)))
        assertEquals(SobiSohbetEylemi("isaret", 0, "", 0, 0, 2, null), k.action(mapOf("tur" to "isaret", "sutun" to 2)))
        assertNull(k.action(mapOf("tur" to "isaret", "sutun" to 5)))
        assertEquals(
            eylem("goster", 8, "add", 6, 14),
            k.action(mapOf("tur" to "goster", "baslangic" to 8, "islem" to "add", "sayi" to 6.0, "sonuc" to 14L)),
        )
        assertNull(k.action(mapOf("tur" to "goster", "baslangic" to 8)))
        assertNull(k.action("goster"))
        assertNull(k.action(mapOf("baslangic" to 1)))
    }

    @Test
    fun yanit_cozumu() {
        val r = SobiSohbetCozucu.reply(
            mapOf(
                "sessionId" to "abcdefgh", "reply" to "Selam", "actions" to listOf(mapOf("tur" to "kredi"), "x"),
                "suggestions" to listOf("anladim", 3), "remainingToday" to 1, "credits" to 4, "messageIndex" to 3,
                "turnLimitReached" to false,
            ),
        )
        assertNotNull(r)
        assertEquals("abcdefgh", r.sessionId)
        assertEquals("Selam", r.text)
        assertEquals(listOf(eylem("kredi")), r.actions)
        assertEquals(listOf("anladim"), r.suggestions)
        assertEquals(1, r.remainingToday)
        assertEquals(4, r.credits)
        assertEquals(3, r.messageIndex)
        assertFalse(r.turnLimitReached)
        assertNull(SobiSohbetCozucu.reply(mapOf("reply" to "x")))
        assertNull(SobiSohbetCozucu.reply(mapOf("sessionId" to "")))
        assertNull(SobiSohbetCozucu.reply(null))
    }

    @Test
    fun liste_kayit_bakiye_cozumu() {
        val list = SobiSohbetCozucu.sessions(
            mapOf("sessions" to listOf(mapOf("id" to "a", "title" to "Bir", "updatedAt" to 5), mapOf("title" to "kimliksiz"))),
        )
        assertEquals(listOf(SobiSohbetOturumu("a", "Bir", 5L)), list)
        val msgs = SobiSohbetCozucu.messages(
            mapOf(
                "messages" to listOf(
                    mapOf("from" to "cocuk", "text" to "soru", "index" to 0),
                    mapOf("from" to "sobi", "text" to "cevap", "index" to 1, "rating" to 1, "reported" to true,
                        "buttons" to listOf(mapOf("tur" to "test"))),
                    mapOf("from" to "sobi", "text" to "sirasiz"),
                ),
            ),
        )
        assertEquals(2, msgs.size)
        assertTrue(msgs[0].fromChild)
        assertFalse(msgs[1].fromChild)
        assertEquals(1, msgs[1].rating)
        assertTrue(msgs[1].reported)
        assertEquals(listOf(eylem("test")), msgs[1].buttons)
        val b = SobiSohbetCozucu.balance(mapOf("plan" to "Pro", "freeLimit" to 20, "freeLeft" to 7, "credits" to 3))
        assertEquals(SobiSohbetBakiyesi("Pro", 20, 7, 3, 0, 0, 0), b)
        assertEquals("Free", SobiSohbetCozucu.balance(null).plan)
    }

    @Test
    fun genel_istek() {
        assertEquals(
            mapOf("message" to "selam", "mode" to "genel", "lang" to "tr"),
            SobiSohbetCozucu.generalPayload(null, "selam", null, "tr"),
        )
        assertEquals(
            mapOf("message" to "m", "mode" to "genel", "sessionId" to "s1234567", "suggestion" to "krediler", "lang" to "en"),
            SobiSohbetCozucu.generalPayload("s1234567", "m", "krediler", "en"),
        )
        assertFalse(SobiSohbetCozucu.generalPayload("", "m", null, "tr").containsKey("sessionId"))
    }

    // ── Kurallar ───────────────────────────────────────────────────────────

    @Test
    fun bakiye_satiri() {
        val k = SobiSohbetKurallari
        assertEquals(SobiBakiyeSatiri("sobi_balance_empty", emptyList(), true), k.balanceLine(0, 0))
        assertEquals(SobiBakiyeSatiri("sobi_balance_free_credits", listOf(2, 15), false), k.balanceLine(2, 15))
        assertEquals(SobiBakiyeSatiri("sobi_balance_free", listOf(1), false), k.balanceLine(1, 0))
        assertEquals(SobiBakiyeSatiri("sobi_balance_credits", listOf(4), false), k.balanceLine(0, 4))
        // İade sonrası eksi kredi: boş sayılır.
        assertTrue(k.balanceLine(0, -2).empty)
        assertTrue(k.showsTrialLink(0, 0, true))
        assertFalse(k.showsTrialLink(0, 0, false))
        assertFalse(k.showsTrialLink(1, 0, true))
    }

    @Test
    fun deneme_basligi_ve_hata_metni() {
        val k = SobiSohbetKurallari
        assertEquals(SobiMetinIstegi("sobi_trial_title_no_trial", emptyList()), k.trialTitle(null))
        assertEquals(SobiMetinIstegi("sobi_trial_title_weeks", listOf(1)), k.trialTitle(7))
        assertEquals(SobiMetinIstegi("sobi_trial_title_days", listOf(3)), k.trialTitle(3))
        assertEquals("sobi_error_daily_limit_trial", k.errorKey(SobiSohbetHatasi.DAILY_LIMIT, true))
        assertEquals("sobi_error_daily_limit", k.errorKey(SobiSohbetHatasi.DAILY_LIMIT, false))
        assertEquals("sobi_error_restricted", k.errorKey(SobiSohbetHatasi.RESTRICTED, true))
        assertEquals("sobi_error_network", k.errorKey(SobiSohbetHatasi.NETWORK, false))
    }

    @Test
    fun baslangic_balonlari() {
        val s = SobiSohbetKurallari.starters
        assertEquals(
            listOf("sobi_tab_starter_today", "sobi_tab_starter_ten", "sobi_tab_starter_test", "sobi_tab_starter_credits"),
            s.map { it.labelKey },
        )
        assertEquals(listOf(null, null, null, "krediler"), s.map { it.suggestion })
    }

    @Test
    fun dugme_etiketleri() {
        val k = SobiSohbetKurallari
        assertEquals(SobiDugmeEtiketi("sobi_tab_button_test", null, null), k.buttonLabel(eylem("test")))
        assertEquals(SobiDugmeEtiketi("sobi_tab_button_credits", null, null), k.buttonLabel(eylem("kredi")))
        assertEquals(SobiDugmeEtiketi("sobi_tab_button_pro", null, null), k.buttonLabel(eylem("pro")))
        assertEquals(
            SobiDugmeEtiketi("sobi_tab_button_lesson", "ui_korleme_cikarma", null),
            k.buttonLabel(eylem("ders", part = 5)),
        )
        assertNull(k.buttonLabel(eylem("ders", part = null)))
        assertEquals(
            SobiDugmeEtiketi("sobi_tab_button_show", null, "8 + 6"),
            k.buttonLabel(eylem("goster", 8, "add", 6, 14)),
        )
        assertEquals(
            SobiDugmeEtiketi("sobi_tab_button_practice", null, "23 - 9"),
            k.buttonLabel(eylem("alistirma", 23, "sub", 9, 14)),
        )
        assertNull(k.buttonLabel(eylem("isaret")))
        assertNull(k.buttonLabel(eylem("bilinmeyen")))
    }

    @Test
    fun islem_sayilari() {
        val k = SobiSohbetKurallari
        assertEquals(listOf(8, 6), k.operationNumbers(eylem("goster", 8, "add", 6, 14)))
        assertEquals(listOf(23, -9), k.operationNumbers(eylem("goster", 23, "sub", 9, 14)))
        // Başlangıç 0: abaküs boş başlıyor, yalnızca eklenen sayı; tek sayı analize uygun değil.
        assertNull(k.operationNumbers(eylem("goster", 0, "add", 7, 7)))
    }

    @Test
    fun dugme_turleri() {
        val k = SobiSohbetKurallari
        val hepsi = listOf("test", "kredi", "pro", "goster", "alistirma", "ders", "isaret", "x").map { eylem(it) }
        assertEquals(listOf("test", "kredi", "pro", "goster", "alistirma", "ders"), k.buttonsOf(hepsi).map { it.kind })
    }

    @Test
    fun akarak_yazma_adimi() {
        val k = SobiSohbetKurallari
        // Kısa metin: her adımda en az 2 harf.
        assertEquals(2, k.nextTypedChars(10, 0))
        assertEquals(10, k.nextTypedChars(10, 9))
        // Uzun metin: ~40 adımda biter.
        assertEquals(10, k.nextTypedChars(400, 0))
        var n = 0
        var adim = 0
        while (n < 400) { n = k.nextTypedChars(400, n); adim++ }
        assertEquals(40, adim)
    }

    @Test
    fun arama_turkce_buyuk_kucuk_harf() {
        val k = SobiSohbetKurallari
        val list = listOf(SobiSohbetOturumu("1", "IŞIK nedir", 1), SobiSohbetOturumu("2", "İlk ders", 2), SobiSohbetOturumu("3", "Kredi", 3))
        assertEquals(listOf("1"), k.filterSessions(list, "ışık", true).map { it.id })
        assertEquals(listOf("2"), k.filterSessions(list, "ilk", true).map { it.id })
        assertEquals(list, k.filterSessions(list, "  ", true))
        assertEquals(listOf("3"), k.filterSessions(list, "KRE", false).map { it.id })
        assertEquals("ilk", k.fold("İLK".replace('L', 'l').replace('K', 'k'), true))
    }

    // ── Durum ──────────────────────────────────────────────────────────────

    @Test
    fun gonderim_ve_cevap() {
        val d = SobiSohbetDurumu()
        assertTrue(d.isEmpty)
        assertFalse(d.startSend("   ", true))
        assertFalse(d.startSend("selam", false))
        assertTrue(d.startSend("  selam  ", true))
        assertEquals("selam", d.items[0].text)
        assertTrue(d.sending)
        assertFalse(d.isEmpty)
        // Gönderim sürerken ikinci mesaj gitmez.
        assertFalse(d.startSend("bir daha", true))
        val buttons = listOf(eylem("test"), eylem("isaret"))
        assertTrue(d.applyReply(null, yanit(text = "Merhaba dostum", actions = buttons), "LIMIT"))
        assertFalse(d.sending)
        assertEquals("oturum123", d.sessionId)
        assertEquals(2, d.count)
        val sobi = d.items[1]
        assertFalse(sobi.fromChild)
        assertEquals(1, sobi.serverIndex)
        assertEquals(listOf(eylem("test")), sobi.buttons)
        // Akarak yazılıyor: ilk adımda 2 harf, oy satırı ve düğmeler gizli.
        assertTrue(d.isTyping)
        assertEquals("Me", d.visibleText(1))
        assertFalse(d.showsExtras(1))
        while (d.tick()) { }
        assertFalse(d.isTyping)
        assertEquals("Merhaba dostum", d.visibleText(1))
        assertTrue(d.showsExtras(1))
    }

    @Test
    fun mesaj_siniri_ve_bos_cevap() {
        val d = SobiSohbetDurumu()
        d.startSend("a", true)
        d.applyReply(null, yanit(text = "yok sayılır", turnLimit = true, index = 4), "LIMIT")
        assertEquals("LIMIT", d.items[1].text)
        assertNull(d.items[1].serverIndex)
        d.stopTyping()
        d.startSend("b", true)
        d.applyReply("oturum123", yanit(text = "  "), "LIMIT")
        // Boş cevap gösterilmez.
        assertEquals(3, d.count)
    }

    @Test
    fun baska_sohbete_gecilince_cevap_dusmez() {
        val d = SobiSohbetDurumu()
        d.loadSession("eski1234", listOf(SobiSohbetKaydi(true, "soru", 0, 0, false, emptyList())))
        d.startSend("yeni", true)
        val forSession = d.sessionId
        // Gönderim sürerken başka sohbet açılamaz, yeni sohbet de başlamaz.
        assertFalse(d.canOpenSession("baska123"))
        assertFalse(d.newChat())
        assertTrue(d.applyReply(forSession, yanit(id = "eski1234"), "L"))
        // Sonraki gönderim sürerken sohbet değişti (ör. silindi ve yenisi açıldı): cevap düşmez.
        d.stopTyping()
        d.startSend("x", true)
        val onceki = d.sessionId
        d.applyFailure("baska123", "hata")
        assertFalse(d.sending)
        assertEquals(onceki, d.sessionId)
        assertEquals(4, d.count)
        assertFalse(d.applyReply("baska123", yanit(), "L"))
    }

    @Test
    fun hata_balonu_akarak_yazilmaz() {
        val d = SobiSohbetDurumu()
        d.startSend("a", true)
        assertTrue(d.applyFailure(null, "Şu an ulaşamıyorum"))
        assertFalse(d.isTyping)
        assertEquals("Şu an ulaşamıyorum", d.items[1].text)
        assertFalse(d.canRate(1))
        assertNull(d.sessionId)
    }

    @Test
    fun yeni_sohbet_ve_silme() {
        val d = SobiSohbetDurumu()
        d.startSend("a", true)
        d.applyReply(null, yanit(), "L")
        assertTrue(d.isTyping)
        assertTrue(d.newChat())
        assertFalse(d.isTyping)
        assertTrue(d.isEmpty)
        assertNull(d.sessionId)
        d.loadSession("s1234567", listOf(SobiSohbetKaydi(false, "c", 1, -1, true, listOf(eylem("pro"), eylem("isaret")))))
        assertEquals(-1, d.items[0].rating)
        assertTrue(d.items[0].reported)
        assertEquals(1, d.items[0].serverIndex)
        assertEquals(listOf(eylem("pro")), d.items[0].buttons)
        assertFalse(d.sessionDeleted("baska123"))
        assertTrue(d.sessionDeleted("s1234567"))
        assertTrue(d.isEmpty)
    }

    @Test
    fun oy_yorum_bildirim() {
        val d = SobiSohbetDurumu()
        d.startSend("a", true)
        d.applyReply(null, yanit(index = 1), "L")
        assertFalse(d.canRate(0))
        assertTrue(d.canRate(1))
        assertFalse(d.canComment(1, "güzel"))
        assertEquals(1, d.rate(1, 1))
        assertEquals(-1, d.rate(1, -1))
        // Aynı oya yeniden dokunmak geri alır.
        assertEquals(0, d.rate(1, -1))
        assertNull(d.rate(0, 1))
        d.rate(1, 1)
        assertFalse(d.canComment(1, "   "))
        assertTrue(d.canComment(1, "güzel"))
        d.markCommented(1)
        assertFalse(d.canComment(1, "güzel"))
        d.markReported(1)
        assertTrue(d.items[1].reported)
    }

    // ── Sunucu kuralları (sahte servis) ────────────────────────────────────

    @Test
    fun cuzdan_kurallari() {
        val k = SobiCuzdanKurallari
        assertEquals(2, k.freeLimitOf("Free"))
        assertEquals(5, k.freeLimitOf("Lite"))
        assertEquals(20, k.freeLimitOf("Pro"))
        assertEquals(20, k.freeLimitOf("Premium"))
        assertEquals(2, k.freeLimitOf("?"))
        assertEquals(0, k.freeLeft("Free", 3))
        assertEquals(4, k.freeLeft("Lite", 1))
        assertEquals(SobiOdeme.FREE, k.charge(1, 0))
        assertEquals(SobiOdeme.CREDIT, k.charge(0, 3))
        assertEquals(SobiOdeme.UNPAID, k.charge(0, 0))
        assertTrue(k.canSend(0, 1))
        assertFalse(k.canSend(0, 0))
    }

    @Test
    fun baslik_ve_kredi_metni() {
        val k = SobiCuzdanKurallari
        assertEquals("Kısa soru", k.titleOf("  Kısa soru ", "tr"))
        assertEquals("Sohbet", k.titleOf("", "tr"))
        assertEquals("Chat", k.titleOf(" ", "en"))
        val uzun = "Onluk toplamada boncukları nasıl hareket ettirmem gerekiyor acaba"
        assertEquals("Onluk toplamada boncukları nasıl…", k.titleOf(uzun, "tr"))
        assertEquals("a".repeat(40) + "…", k.titleOf("a".repeat(50), "tr"))
        assertTrue(k.creditsText("tr").startsWith("Her gün ücretsiz mesaj hakkın var: Free planda 2, Lite'ta 5, Pro'da 20."))
        assertTrue(k.creditsText("en").startsWith("You get free messages every day: 2 on the Free plan, 5 on Lite and 20 on Pro."))
    }
}
