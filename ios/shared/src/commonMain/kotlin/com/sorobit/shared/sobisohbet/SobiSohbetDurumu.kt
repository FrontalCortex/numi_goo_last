package com.sorobit.shared.sobisohbet

// Sobi sekmesi sohbetinin istemci durumu: açık sohbet, satırlar, gönderiliyor bayrağı, akarak yazma ve
// oylar. Kaynak: app/src/main/java/com/example/app/SobiChatFragment.kt (State, Item, render, send,
// addSobi, startTyping/stopTyping/typingTick, newChat, openSession, confirmDelete) ve
// SobiMessageViews.kt (canRate, rate, askComment, askReport). Görünümü platform çizer; bu sınıf ağ
// çağrısı yapmaz, yalnızca sonucunu uygular.

/** Sohbetteki bir satır: mesaj ve Sobi'nin o cevapla sohbete koyduğu düğmeler (Android Item + Message). */
class SobiSohbetOgesi(
    val fromChild: Boolean,
    val text: String,
    /** Sunucudaki sohbet kaydında sırası (yalnızca Sobi'nin sunucu cevabında); oy buna bağlı. */
    val serverIndex: Int?,
    val buttons: List<SobiSohbetEylemi>,
) {
    /** 1 beğendi, -1 beğenmedi, 0 oy yok. */
    var rating: Int = 0
    var reported: Boolean = false
    /** Oyla birlikte yorum gönderildi ("Teşekkürler!"). */
    var commented: Boolean = false
}

class SobiSohbetDurumu {
    /** Açık sohbetin sunucu kimliği; yeni sohbette null (ilk cevapla gelir). */
    var sessionId: String? = null
        private set
    private val list = ArrayList<SobiSohbetOgesi>()
    val items: List<SobiSohbetOgesi> get() = list.toList()
    val count: Int get() = list.size

    /** Sunucu cevabı bekleniyor ("Sobi düşünüyor…"). */
    var sending: Boolean = false
        private set

    /** Akarak yazılan satırın sırası; yazılmıyorsa -1. */
    var typingIndex: Int = -1
        private set
    var typedChars: Int = 0
        private set

    val isTyping: Boolean get() = typingIndex >= 0

    /** Boş sohbet: selam veren Sobi ve başlangıç balonları. */
    val isEmpty: Boolean get() = list.isEmpty() && !sending

    fun item(index: Int): SobiSohbetOgesi? = list.getOrNull(index)

    /** Satırın ekranda görünen metni: yazılırken gelen kısmı. */
    fun visibleText(index: Int): String {
        val m = list.getOrNull(index) ?: return ""
        return if (index == typingIndex) m.text.take(typedChars) else m.text
    }

    /** Oy satırı ve düğmeler yazı bitince (yazılırken gösterilmez). */
    fun showsExtras(index: Int): Boolean = index != typingIndex

    /**
     * Çocuğun mesajı gönderilmeye başlar (Android send). Boş metin, süren gönderim ya da oturumsuz
     * kullanıcıda false; o zaman sunucu çağrılmaz. Çağıran gönderimden ÖNCEKİ [sessionId]'yi saklar
     * ve sonucu [applyReply] / [applyFailure]'a onunla verir.
     */
    fun startSend(text: String, loggedIn: Boolean): Boolean {
        val t = text.trim()
        if (t.isEmpty() || sending || !loggedIn) return false
        stopTyping()
        sending = true
        list += SobiSohbetOgesi(true, t, null, emptyList())
        return true
    }

    /**
     * Sunucu cevabı. Bu arada başka bir sohbete geçildiyse ([forSession] artık açık sohbet değil) cevap
     * düşmez ve false döner. [turnLimitText]: sobi_turn_limit metni.
     */
    fun applyReply(forSession: String?, reply: SobiSohbetYaniti, turnLimitText: String): Boolean {
        sending = false
        if (sessionId != forSession) return false
        sessionId = reply.sessionId
        val shown = if (reply.turnLimitReached) turnLimitText else reply.text?.takeIf { it.isNotBlank() }
        val index = if (reply.turnLimitReached) null else reply.messageIndex
        val buttons = SobiSohbetKurallari.buttonsOf(reply.actions)
        if (shown != null) addSobi(shown, index, buttons, true)
        return true
    }

    /** Gönderim başarısız: [text] Sobi'nin balonu olarak eklenir (akarak yazılmaz). */
    fun applyFailure(forSession: String?, text: String): Boolean {
        sending = false
        if (sessionId != forSession) return false
        addSobi(text, null, emptyList(), false)
        return true
    }

    /** Sobi'nin mesajı (Android addSobi). [animate]: akarak yazılır. */
    fun addSobi(text: String, serverIndex: Int?, buttons: List<SobiSohbetEylemi>, animate: Boolean) {
        list += SobiSohbetOgesi(false, text, serverIndex, buttons)
        if (animate) startTyping(list.size - 1)
    }

    private fun startTyping(index: Int) {
        typingIndex = index
        typedChars = 0
        tick()
    }

    /** Akarak yazmanın bir adımı; yazı sürüyorsa true (bir sonraki adım [SobiSohbetKurallari.TYPING_TICK_MS] sonra). */
    fun tick(): Boolean {
        val m = list.getOrNull(typingIndex) ?: run { stopTyping(); return false }
        val len = m.text.length
        typedChars = SobiSohbetKurallari.nextTypedChars(len, typedChars)
        if (typedChars >= len) {
            typingIndex = -1
            return false
        }
        return true
    }

    /** Yazı yarıda kalırsa (yeni mesaj, sohbet değişti, ekran kapandı) mesaj bütün görünür. */
    fun stopTyping() {
        typingIndex = -1
        typedChars = 0
    }

    /** Yeni sohbet (Android newChat): gönderim sürüyorsa false ve hiçbir şey değişmez (yazı yine durur). */
    fun newChat(): Boolean {
        stopTyping()
        if (sending) return false
        sessionId = null
        list.clear()
        return true
    }

    /** Listeden sohbet açılabilir mi: gönderim sürmüyor ve zaten açık değil. */
    fun canOpenSession(id: String): Boolean = !sending && id != sessionId

    /** Yüklenen sohbet (Android openSession → loadSession sonucu). */
    fun loadSession(id: String, records: List<SobiSohbetKaydi>) {
        stopTyping()
        sessionId = id
        list.clear()
        for (r in records) {
            val item = SobiSohbetOgesi(
                r.fromChild, r.text, if (r.fromChild) null else r.index,
                SobiSohbetKurallari.buttonsOf(r.buttons),
            )
            item.rating = r.rating
            item.reported = r.reported
            list += item
        }
    }

    /** Sohbet silindi: açık olan ve gönderim sürmüyorsa ekran boşalır (true). */
    fun sessionDeleted(id: String): Boolean {
        if (sessionId != id || sending) return false
        stopTyping()
        sessionId = null
        list.clear()
        return true
    }

    /** Oy verilebilir mi (Android canRate; Sobi sekmesinde yerel mesaj yok). */
    fun canRate(index: Int): Boolean {
        val m = list.getOrNull(index) ?: return false
        return !m.fromChild && m.serverIndex != null && sessionId != null
    }

    /** Aynı düğmeye yeniden dokunmak oyu geri alır. Gönderilecek yeni oy; oy verilemiyorsa null. */
    fun rate(index: Int, value: Int): Int? {
        if (!canRate(index)) return null
        val m = list[index]
        m.rating = if (m.rating == value) 0 else value
        return m.rating
    }

    /** Yorum gönderilebilir mi: oy verilmiş ve yorum boş değil (Android askComment). */
    fun canComment(index: Int, comment: String): Boolean {
        val m = list.getOrNull(index) ?: return false
        return comment.trim().isNotEmpty() && m.rating != 0 && !m.commented
    }

    fun markCommented(index: Int) {
        list.getOrNull(index)?.commented = true
    }

    /** Bildirildi; çağıran ardından sobi_report_done balonunu [addSobi] ile ekler. */
    fun markReported(index: Int) {
        list.getOrNull(index)?.reported = true
    }
}
