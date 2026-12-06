package com.example.app.mastery

import kotlin.math.abs

/**
 * Ustalık tanıtım balonunun ne zaman ve hangi madalyonda çıkacağı (saf mantık; test:
 * MasteryIntroRulesTest). Bölüm 25.
 *
 * İki tetik, toplam en çok [MAX_SHOWS] gösterim (hesap başına):
 * - **Maraton:** bir ünite maratonu bittikten sonraki ilk harita gösterimi (maratonun bittiği gösterimde
 *   rekor rehberi çıkıyor, orada değil). Bitmiş maraton harita görünürken ilk kez fark edilir; balon
 *   ancak ondan sonraki bir ders dönüşünde ([marathonReady]).
 * - **Uygulama açılışı:** sürecin ilk harita gösterimi (arka plandan dönüş değil, her harita ziyareti
 *   değil); ilk ders dönüşüne kadar sürer, madalyon görünür olana kadar bekler.
 *
 * Hiç çıkmaz: herhangi bir ünitede bir tur tamamlandıysa ya da gösterim sayısı [MAX_SHOWS]'a ulaştıysa.
 * Ustalığa girmek (turu bitirmeden) durdurmaz. Hangi madalyon: maratonu bitmiş madalyonlardan
 * kullanıcının haritadaki konumuna en yakını ([pickClosest]); liste kaydırılmaz.
 */
object MasteryIntroRules {

    /** Hesap başına en çok gösterim. */
    const val MAX_SHOWS = 3

    /**
     * Ders dönüşü ile fark etme arasında en az bu kadar fark: maratonun bittiği dönüşte liste,
     * dönüş işaretinden hemen önce ya da hemen sonra bağlanabiliyor; ikisi aynı gösterim sayılır.
     */
    const val SAME_RETURN_MS = 5_000L

    /** Bir madalyon satırı için karar. */
    data class Result(
        /** Bitmiş maratonu "fark edildi" diye kaydet (maraton tetiği). */
        val note: Boolean = false,
        /** Bulut cevabı bekleniyor (silip kurunca sayaç ve "tur tamamlandı" gelmeden çıkmasın). */
        val waitCloud: Boolean = false,
        /** Bu madalyonda göster. */
        val show: Boolean = false,
    )

    /** Eski kayıtta yalnız `introShown` = true varsa bir gösterim sayılır; birleştirmede büyük olan. */
    fun effectiveShows(introShows: Int, legacyIntroShown: Boolean): Int =
        maxOf(introShows, if (legacyIntroShown) 1 else 0)

    /**
     * Maraton tetiği hazır mı: maraton bu oturumda fark edildiyse ([noticedAtMs]) ancak ondan sonraki
     * bir ders dönüşünde; önceki oturumda fark edildiyse ([noticedAtMs] null) hazır.
     */
    fun marathonReady(noticed: Boolean, consumed: Boolean, noticedAtMs: Long?, lastLessonReturnMs: Long?): Boolean {
        if (!noticed || consumed) return false
        if (noticedAtMs == null) return true
        val back = lastLessonReturnMs ?: return false
        return back >= noticedAtMs + SAME_RETURN_MS
    }

    /**
     * Maratonu bitmiş madalyonlardan ([finishedIndexes], listedeki konum) kullanıcının konumuna
     * ([currentIndex]) en yakını; eşitlikte öndeki (önce bitmiş) ünite. Yoksa null.
     */
    fun pickClosest(finishedIndexes: List<Int>, currentIndex: Int): Int? =
        finishedIndexes.minWithOrNull(compareBy<Int>({ abs(it - currentIndex) }, { it }))

    /**
     * @param rowFinished     Bu satırın ünite maratonu bitmiş (`stepIsFinish`; yalnız okunuyor).
     * @param rowNoticed      Bu satırın bitmiş maratonu daha önce fark edilmiş.
     * @param isTarget        Bu satır, en yakın bitmiş madalyon ([pickClosest]).
     * @param shows           Şimdiye kadarki gösterim ([effectiveShows]).
     * @param roundCompleted  Herhangi bir ünitede ustalık turu tamamlanmış.
     * @param cloudChecked    Satırın ve paylaşılan belgenin bulut cevabı geldi (girişsizde hep true).
     * @param guidePending    Maraton / rekor rehberi bekliyor.
     * @param mapCovered      Haritanın üstünde ders / sonuç ekranı, rozet, seri ya da ders paneli var.
     * @param processDisplay  Sürecin ilk harita gösterimi (ilk ders dönüşüne kadar).
     * @param marathonPending Herhangi bir ünitenin maraton tetiği hazır ([marathonReady]).
     */
    fun decide(
        rowFinished: Boolean,
        rowNoticed: Boolean,
        isTarget: Boolean,
        shows: Int,
        roundCompleted: Boolean,
        cloudChecked: Boolean,
        guidePending: Boolean,
        mapCovered: Boolean,
        processDisplay: Boolean,
        marathonPending: Boolean,
    ): Result {
        if (!rowFinished || roundCompleted || shows >= MAX_SHOWS) return Result()
        if (!cloudChecked) return Result(waitCloud = true)
        if (mapCovered) return Result()
        val note = !rowNoticed
        // Az önce fark edilen maraton bu gösterimde tetik değil (rekor rehberi gösterimi).
        val trigger = processDisplay || marathonPending
        return Result(note = note, show = isTarget && !guidePending && trigger)
    }
}
