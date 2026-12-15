package com.example.app

import kotlin.random.Random

/**
 * Günlük / haftalık görev seçiminin saf (Android'siz) kuralı; [MissionsProgressStore] çağırır.
 *
 * ## Neden ayrı ve saf
 * Eski seçim `Random("gün_nonce".hashCode())` idi: kullanıcıya ve ilerlemeye bakmıyordu, dünyada
 * aynı yerel güne denk gelen herkes aynı 3 görevi görüyordu ve ardışık günlerin tohumları birbirine
 * yakın olduğu için dağılım düzgün değildi (10 gün üst üste "2 yıldız kazan"). Üstelik maratona
 * hiç varmamış çocuğa yıldız/rekor görevi veriyordu (tamamlama %6). Kural JVM testinde
 * doğrulanabilsin diye Context/Firebase'e dokunmuyor.
 *
 * ## Günlük yapı: 1 KOLAY + 1 ORTA + 1 İLERLEME
 * - KOLAY: tam ders bitirme (2) veya 10 dakika çalışma — her çocuğun o gün yapabileceği iş.
 * - ORTA: 2 hatasız adım, 5 ders adımı veya 3 tam ders.
 * - İLERLEME: en az bir maraton geçmişse maraton görevi (2 yıldız / rekor); geçmemişse ulaşamayacağı
 *   bir görev yerine katalogdaki maratonsuz görevlerden o gün seçilmemiş biri.
 *
 * ## Sobi testi görevi (07.12.2026)
 * "Sobi testini bitir" (1 test) KOLAY havuzuna girer, ama yalnızca Sobi testi açılmış çocukta
 * ([sobiTestUnlocked]; haritadaki Sobi düğmesiyle aynı şart, SobiDailyTest.checkUnlocked). Kilitli çocuğa
 * hiçbir havuzdan (ilerleme ve tamamlama dahil) gelmez: yapamayacağı görev, maratonsuz çocuğa maraton
 * görevi vermekle aynı hata olurdu. Neden KOLAY: günün ilk testi ücretsiz ve 10 soru; "2 ders bitir" /
 * "10 dakika öğren" kadar iş. Kilitli çocukta havuzlar eskisiyle aynı liste: seçimleri değişmiyor.
 *
 * ## Haftalık
 * Maraton görevleri (5 yıldız, rekor kır) yalnız maraton geçmiş kullanıcıya; diğerleri maratonsuz
 * haftalıklardan 3 tane alır.
 */
object MissionSelector {

    /** KOLAY havuzu: her gün herkesin yapabileceği. */
    val DAILY_EASY_IDS = listOf("finish_step_2", "learn_for_10_minutes")

    /** ORTA havuzu. */
    val DAILY_MEDIUM_IDS = listOf("finish_lessons_perfect_2", "finish_lessons_5", "finish_step_3")

    /** "Sobi testini bitir": KOLAY havuzuna yalnızca Sobi testi açılmışsa eklenir. GA4'te "daily_finish_sobi_test_1". */
    const val SOBI_TEST_MISSION_ID = "finish_sobi_test_1"

    const val SELECTION_SIZE = 3

    /** Yıldız ve rekor sayaçları yalnız maraton (ünite sonu sandığı) oynanınca artar. */
    fun isMarathonMission(def: MissionQuestDefinition): Boolean =
        def.counterType == MissionCounterType.CHEST_STAR_GAIN ||
            def.counterType == MissionCounterType.CHEST_RECORD_BREAK

    /** Sobi testi sayacı yalnız Sobi testi açılmış çocukta artabilir. */
    fun isSobiTestMission(def: MissionQuestDefinition): Boolean =
        def.counterType == MissionCounterType.SOBI_TEST_FINISH

    /**
     * Kullanıcı + periyot + nonce'tan tohum. `String.hashCode` yerine FNV-1a 64 + splitmix64
     * sonlandırıcısı: ardışık günler ve benzer uid'ler birbirinden bağımsız tohum versin.
     * [userKey] yalnız cihazda tohum olarak kullanılır; hiçbir yere gönderilmez.
     */
    fun seed(userKey: String, periodId: String, nonce: Int, window: MissionWindow): Long {
        val input = "${window.name}|$userKey|$periodId|$nonce"
        var h = -0x340d631b7bdddcdbL // FNV-1a 64 başlangıç değeri (0xcbf29ce484222325)
        for (ch in input) {
            h = h xor ch.code.toLong()
            h *= 0x100000001b3L
        }
        // splitmix64 sonlandırıcısı: FNV'nin zayıf yüksek bitlerini karıştırır.
        var z = h + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    fun selectDaily(
        userKey: String,
        dayId: String,
        nonce: Int,
        hasMarathonPassed: Boolean,
        sobiTestUnlocked: Boolean = false,
        catalog: List<MissionQuestDefinition> = MissionQuestCatalog.all,
    ): List<String> {
        val random = Random(seed(userKey, dayId, nonce, MissionWindow.DAILY))
        // Kilitli çocukta Sobi görevi baştan katalog dışı: aşağıdaki hiçbir havuz (ilerleme, tamamlama) onu seçemez.
        val daily = catalog.filter { MissionWindow.DAILY in it.availableWindows && (sobiTestUnlocked || !isSobiTestMission(it)) }
        val dailyIds = daily.map { it.id }.toSet()
        val picked = mutableListOf<String>()

        val easyPool = if (sobiTestUnlocked) DAILY_EASY_IDS + SOBI_TEST_MISSION_ID else DAILY_EASY_IDS
        easyPool.filter { it in dailyIds }.randomOrNull(random)?.let { picked += it }
        DAILY_MEDIUM_IDS.filter { it in dailyIds && it !in picked }.randomOrNull(random)?.let { picked += it }

        val marathonIds = daily.filter { isMarathonMission(it) }.map { it.id }
        val progressPool = if (hasMarathonPassed && marathonIds.isNotEmpty()) {
            marathonIds
        } else {
            daily.filter { !isMarathonMission(it) && it.id !in picked }.map { it.id }
        }
        progressPool.filter { it !in picked }.randomOrNull(random)?.let { picked += it }

        // Katalog küçülürse bile 3'e tamamla (maraton görevi ancak maraton geçmişe gider).
        if (picked.size < SELECTION_SIZE) {
            daily
                .filter { it.id !in picked && (hasMarathonPassed || !isMarathonMission(it)) }
                .shuffled(random)
                .take(SELECTION_SIZE - picked.size)
                .forEach { picked += it.id }
        }
        return picked
    }

    fun selectWeekly(
        userKey: String,
        weekId: String,
        nonce: Int,
        hasMarathonPassed: Boolean,
        catalog: List<MissionQuestDefinition> = MissionQuestCatalog.all,
    ): List<String> {
        val random = Random(seed(userKey, weekId, nonce, MissionWindow.WEEKLY))
        val weekly = catalog.filter { MissionWindow.WEEKLY in it.availableWindows }
        val eligible = weekly.filter { hasMarathonPassed || !isMarathonMission(it) }
        val picked = eligible.shuffled(random).take(SELECTION_SIZE).map { it.id }.toMutableList()
        if (picked.size < SELECTION_SIZE) {
            // Maratonsuz haftalık 3'ten azsa boş kalmasın diye son çare.
            weekly.filter { it.id !in picked }.shuffled(random)
                .take(SELECTION_SIZE - picked.size).forEach { picked += it.id }
        }
        return picked
    }
}
