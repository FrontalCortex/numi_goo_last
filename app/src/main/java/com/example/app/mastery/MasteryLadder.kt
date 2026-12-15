package com.example.app.mastery

import kotlin.random.Random

/**
 * Ustalık döngüsünün gizli zorluk merdiveni (çocuk seviye görmez). Zorluk basamak ve hızdan geliyor;
 * sayı adedi ünite başına tavanlı ([MasteryUnit.maxCount]). Basamak artınca aralık bilerek gevşiyor,
 * sonra yeniden sıkışıyor. En üst seviyeden sonrası yok: alıştırma o seviyeyi tekrar ederek sürer.
 *
 * Başlangıç merdiveni 1–[BASE_TOP] (14; değişmedi). Uzman tavanı 15–[TOP] (30): abaküslü toplama /
 * çıkarmada 4 → 5 basamak ve 10'luk ünitelerinde 5 sayı, aralık ~1000 ms'ye; körlemede 3 basamak,
 * aralık 1200 ms'ye; çarpmada biçim bantları 14'te bitiyor, sonrası soru başına hedef süreyle
 * ([Level.answerTargetMs]). Abaküste 5 çubuk var (en çok 99.999): elde / ödünç taşan ünitelerde
 * (10'luk, boncuk) en çok 4 basamak ([levelsFourDigits]). Tablo: docs/UNITE_SONU_DONGUSU_TASARIM.md 23.
 *
 * Merdivenler: abaküs açıkken [levels] / [levelsFourDigits] (Bölüm 1 ve 2) ve körleme [blindLevels]
 * (Bölüm 4 / 5). Hepsi [TOP] basamaklı; gizli seviye kaydı ([MasteryRules]) merdivenden bağımsız. Bir
 * ünitenin seviyesi [MasteryUnit.level] ile alınır.
 *
 * Değerler başlangıç değeri; `lesson_answer` verisiyle ayarlanacak.
 */
object MasteryLadder {

    /**
     * @param count      Dizideki sayı adedi (ünite tavanıyla kırpılır, [MasteryUnit.countFor]).
     * @param digits     Sayıların basamağı (çıkarmada çıkarılanların; ilk sayı [RuleSpec.firstDigits]).
     * @param intervalMs Sayılar arası süre.
     * @param answerTargetMs Çarpmada soru başına hedef süre (0: yok). Yavaş cevap kaybettirmez; yalnız
     *                   seviye artışını (14'ün üstünde) ve hızlı tırmanışı etkiler ([MasteryRules]).
     */
    data class Level(val number: Int, val count: Int, val digits: Int, val intervalMs: Long, val answerTargetMs: Long = 0L)

    /** Başlangıç merdiveninin sonu: 1–14 ve kuralları değişmedi. */
    const val BASE_TOP = 14

    private val BASE: List<Level> = listOf(
        Level(1, 3, 1, 3000L),
        Level(2, 3, 1, 2500L),
        Level(3, 3, 1, 2000L),
        Level(4, 4, 1, 1700L),
        Level(5, 3, 2, 4000L),
        Level(6, 3, 2, 3200L),
        Level(7, 3, 2, 2500L),
        Level(8, 4, 2, 2100L),
        Level(9, 3, 3, 4500L),
        Level(10, 3, 3, 3500L),
        Level(11, 3, 3, 3000L),
        Level(12, 4, 3, 2600L),
        Level(13, 4, 3, 2200L),
        Level(14, 4, 3, 1900L),
    )

    private fun tail(rows: List<Triple<Int, Int, Long>>): List<Level> =
        rows.mapIndexed { i, (digits, count, ms) -> Level(BASE_TOP + 1 + i, count, digits, ms) }

    /** Uzman, taşmayan üniteler (kuralsız, 5'lik): 4 basamak sonra 5 basamak; (basamak, adet, ms). */
    private val EXPERT_FIVE_DIGITS = tail(
        listOf(
            Triple(4, 3, 2400L), Triple(4, 3, 2100L), Triple(4, 4, 1900L), Triple(4, 4, 1700L),
            Triple(4, 5, 1600L), Triple(4, 5, 1400L), Triple(4, 5, 1250L), Triple(4, 5, 1100L),
            Triple(5, 3, 2200L), Triple(5, 4, 1900L), Triple(5, 4, 1700L), Triple(5, 5, 1600L),
            Triple(5, 5, 1400L), Triple(5, 5, 1250L), Triple(5, 5, 1100L), Triple(5, 5, 1000L),
        ),
    )

    /** Uzman, elde / ödünç taşan üniteler (10'luk, boncuk): 4 basamakta kalır, adet ve hız artar. */
    private val EXPERT_FOUR_DIGITS = tail(
        listOf(
            Triple(4, 3, 2400L), Triple(4, 3, 2200L), Triple(4, 3, 2000L), Triple(4, 4, 1900L),
            Triple(4, 4, 1750L), Triple(4, 4, 1600L), Triple(4, 4, 1500L), Triple(4, 5, 1450L),
            Triple(4, 5, 1400L), Triple(4, 5, 1300L), Triple(4, 5, 1250L), Triple(4, 5, 1200L),
            Triple(4, 5, 1150L), Triple(4, 5, 1100L), Triple(4, 5, 1050L), Triple(4, 5, 1000L),
        ),
    )

    /** Abaküs açıkken (Bölüm 1 toplama, Bölüm 2 çıkarma), taşmayan üniteler. */
    val levels: List<Level> = BASE + EXPERT_FIVE_DIGITS

    /** Abaküs açıkken elde / ödünç taşan üniteler (5 çubuğa sığsın: en çok 4 basamak). */
    val levelsFourDigits: List<Level> = BASE + EXPERT_FOUR_DIGITS

    val TOP: Int = levels.size

    /**
     * Sayı tanıma (Bölüm 1 Ünite 1, maraton p1_i04): tek sayı abaküse kurulur, ders maratonundaki gibi
     * 1–5 basamak (abaküste 5 çubuk). Bantlar: 1–3 tek basamak, 4–7 iki, 8–12 üç, 13–18 dört, 19–30 beş
     * basamak. Bant içinde zorluk sıfırlı basamaklardan (405, 30 070: [NumberRecognitionGenerator]) ve
     * hız sınırından ([MasteryRules.fastLimitMs]). [Level.intervalMs] yalnız Kontrol düğmesinin açılma
     * gecikmesi (sayı ekranda kalıyor).
     */
    val recognitionLevels: List<Level> = (1..TOP).map { n ->
        val digits = when {
            n <= 3 -> 1
            n <= 7 -> 2
            n <= 12 -> 3
            n <= 18 -> 4
            else -> 5
        }
        Level(n, 1, digits, 600L)
    }

    /** Abaküs açık merdivenin seviyesi (Bölüm 1 / 2). Bir ünite için [MasteryUnit.level]. */
    fun level(number: Int): Level = at(levels, number)

    fun at(ladder: List<Level>, number: Int): Level = ladder[number.coerceIn(1, ladder.size) - 1]

    /**
     * Körleme merdiveni (Bölüm 4 toplama, Bölüm 5 çıkarma: abaküs gizli, cevap klavyeden). Zihinden
     * işlem çok daha zor: 1–14 en çok 2 basamak (dersler de 2 basamak) ve aralık derslerdeki gibi
     * 3000 → 2000 ms (dersler 3000 / 2500 / 2000, maraton 2000).
     * - 1–4: tek basamak, 3 sayı, 3000 / 2600 / 2300 / 2000;
     * - adet tavanı 4 ([countCap] ≥ 4): 5–9 iki basamak 3 sayı 3000 → 2000, 10–14 iki basamak 4 sayı
     *   3000 → 2000;
     * - adet tavanı 3: 4 sayı olamıyor; 5–14 iki basamak 3 sayı tek bant, on adımda 3000 → 2000.
     *   Bantlar ayrı kalsaydı seviye 10 seviye 5'in aynısı olurdu (merdiven gerilerdi). Üst seviyelerde
     *   hedef kural payı da artıyor ([RuleSequenceGenerator.targetShare]).
     * - Uzman 15–30: 3 basamak, 2400 → 1200 ms (tavan 4: 15–22 üç sayı, 23–30 dört sayı).
     */
    fun blindLevels(countCap: Int): List<Level> = if (countCap >= 4) BLIND_FOUR else BLIND_THREE

    private fun blind(twoDigit: List<Pair<Int, Long>>, expert: List<Pair<Int, Long>>): List<Level> {
        val out = ArrayList<Level>(TOP)
        listOf(3000L, 2600L, 2300L, 2000L).forEach { out += Level(out.size + 1, 3, 1, it) }
        twoDigit.forEach { (count, ms) -> out += Level(out.size + 1, count, 2, ms) }
        check(out.size == BASE_TOP) { "Körleme merdiveni ${out.size} basamak" }
        expert.forEach { (count, ms) -> out += Level(out.size + 1, count, 3, ms) }
        check(out.size == TOP) { "Körleme uzman merdiveni ${out.size} basamak" }
        return out
    }

    private val BAND = listOf(3000L, 2700L, 2400L, 2200L, 2000L)
    private val BLIND_EXPERT_BAND = listOf(2400L, 2200L, 2000L, 1850L, 1700L, 1550L, 1400L, 1300L)
    private val BLIND_FOUR = blind(
        BAND.map { 3 to it } + BAND.map { 4 to it },
        BLIND_EXPERT_BAND.map { 3 to it } + listOf(2200L, 2000L, 1850L, 1700L, 1550L, 1400L, 1300L, 1200L).map { 4 to it },
    )
    private val BLIND_THREE = blind(
        listOf(3000L, 2850L, 2700L, 2600L, 2500L, 2400L, 2300L, 2200L, 2100L, 2000L).map { 3 to it },
        listOf(2400L, 2300L, 2200L, 2100L, 2000L, 1900L, 1800L, 1700L, 1600L, 1550L, 1500L, 1450L, 1400L, 1330L, 1260L, 1200L)
            .map { 3 to it },
    )
}

/**
 * Bir ünitenin ustalık döngüsü. Bölüm 1: kuralsız, 5'lik, 10'luk 1–5, 10'luk 6–9, boncuk toplama
 * (abaküs açık). Bölüm 2: kuralsız, 5'lik, 10'luk, boncuk çıkarma (abaküs açık). Bölüm 4: Bölüm 1'in
 * beş ünitesi körleme (abaküs gizli, klavye). Bölüm 5: Bölüm 2'nin dört ünitesi körleme.
 * Bölüm 3 / 6: çarpma (abaküslü / körleme).
 * Gizli seviye, seri ve lig ünite başına ayrı belgede ([MasteryLeagueRepository]);
 * toplam ustalık kupası bütün ünitelerde tek ([MasteryProgressRepository.totalCups]).
 *
 * @param id          İlerleme belgesinin kimliği (`users/{uid}/masteryProgress/{id}`).
 * @param partId      Haritadaki bölüm.
 * @param anchorId    Madalyonun yanında durduğu ünite maratonunun stableId'si.
 * @param analyticsId GA4 `lesson_id`.
 * @param code        GA4 `cup_question` içindeki ünite kodu.
 * @param maxCount    Dizideki sayı adedi tavanı. Kuralsız toplamada 3: sütun toplamı 9'u geçemediği
 *                    için 4 sayıda cevap hep 9 / 99 / 999'a yığılıyor; 5'likte de elde yok, yine 3. Eldeli
 *                    10'luk ünitelerinde 4; boncukta 3 (cevap dağılımı RuleSequenceGeneratorTest'te).
 *                    Çıkarma ünitelerinin tavanı da aynı testten (docs/UNITE_SONU_DONGUSU_TASARIM.md 16).
 * @param rule        Kurallı (ya da çıkarma) ünitenin soru kuralı; null: kuralsız toplama ([MasterySequenceGenerator]).
 * @param blind       Körleme: abaküs gizli, cevap klavyeden; [MasteryLadder.blindLevels] merdiveni.
 * @param multiplication Çarpma ünitesi (Bölüm 3 / 6): sorular dizi değil tek [com.example.app.MathOperation];
 *                    merdiven [MultiplicationMasteryGenerator.ladder]; [rule] yok, [maxCount] 1 (tur başına tek soru).
 */
data class MasteryUnit(
    val id: String,
    val partId: Int,
    val anchorId: String,
    val analyticsId: String,
    val code: String,
    val maxCount: Int,
    val rule: RuleSpec? = null,
    val blind: Boolean = false,
    val multiplication: MulSpec? = null,
    /** Sayı tanıma (Bölüm 1 Ünite 1): tek sayı abaküse; [MasteryLadder.recognitionLevels], [NumberRecognitionGenerator]. */
    val recognition: Boolean = false,
) {
    /** Bu ünitenin merdiveni; hepsi [MasteryLadder.TOP] basamak. */
    val ladder: List<MasteryLadder.Level> by lazy {
        when {
            multiplication != null -> MultiplicationMasteryGenerator.ladder(multiplication)
            recognition -> MasteryLadder.recognitionLevels
            blind -> MasteryLadder.blindLevels(maxCount)
            // Elde / ödünç taşan kurallar (10'luk, boncuk): abaküsün 5 çubuğuna sığsın, en çok 4 basamak.
            rule?.spills == true -> MasteryLadder.levelsFourDigits
            else -> MasteryLadder.levels
        }
    }

    /** Bu ünitenin [number]. gizli seviyesi. */
    fun level(number: Int): MasteryLadder.Level = MasteryLadder.at(ladder, number)

    fun countFor(level: MasteryLadder.Level): Int = minOf(level.count, maxCount)

    /**
     * Bu ünitenin [level] seviyesinde [questions] soruluk tur: dizi ünitelerinde `List<Int>` diziler,
     * çarpmada [com.example.app.MathOperation]. Ders ekranı ikisini de tanıyor.
     */
    fun round(level: MasteryLadder.Level, questions: Int, random: Random = Random.Default): List<Any> =
        when (val mul = multiplication) {
            null -> sequences(level, questions, random)
            else -> MultiplicationMasteryGenerator.round(mul, level.number, questions, random)
        }

    /** Dizi ünitesinin turu (toplama / çıkarma). */
    fun sequences(level: MasteryLadder.Level, questions: Int, random: Random = Random.Default): List<List<Int>> {
        check(multiplication == null) { "$id çarpma ünitesi" }
        return when (val spec = rule) {
            null -> if (recognition) {
                NumberRecognitionGenerator.round(questions, level.digits, level.number, random)
            } else {
                MasterySequenceGenerator.round(questions, countFor(level), level.digits, random)
            }
            else -> RuleSequenceGenerator.round(spec, questions, countFor(level), level.digits, level.number, random)
        }
    }

    companion object {
        /**
         * Bölüm 1 Ünite 1 (sayıları abaküste tanıma; maraton p1_i04): sayıyı abaküse kur. Kod `u0`:
         * u1–u5 kayıtlarda duruyor, yeniden numaralanmadı.
         */
        val NUMBER_RECOGNITION = MasteryUnit(
            id = "p1_number_recognition",
            partId = 1,
            anchorId = "p1_i04_unite_maratonu",
            analyticsId = "p1_i04_ustalik",
            code = "u0",
            maxCount = 1,
            recognition = true,
        )

        val ADDITION_DIRECT = MasteryUnit(
            id = "p1_addition_direct",
            partId = 1,
            anchorId = "p1_i10_unite_maratonu",
            analyticsId = "p1_i10_ustalik",
            code = "u1",
            maxCount = 3,
        )

        val ADDITION_FIVE = MasteryUnit(
            id = "p1_addition_five",
            partId = 1,
            anchorId = "p1_i15_unite_maratonu",
            analyticsId = "p1_i15_ustalik",
            code = "u2",
            maxCount = 3,
            rule = RuleSpec.FIVE,
        )

        val ADDITION_TEN_SMALL = MasteryUnit(
            id = "p1_addition_ten_small",
            partId = 1,
            anchorId = "p1_i21_unite_maratonu",
            analyticsId = "p1_i21_ustalik",
            code = "u3",
            maxCount = 5, // 1–14 en çok 4 sayı; uzman (15+) 5 sayı
            rule = RuleSpec.TEN_SMALL,
        )

        val ADDITION_TEN_BIG = MasteryUnit(
            id = "p1_addition_ten_big",
            partId = 1,
            anchorId = "p1_i27_unite_maratonu",
            analyticsId = "p1_i27_ustalik",
            code = "u4",
            maxCount = 5, // 1–14 en çok 4 sayı; uzman (15+) 5 sayı
            rule = RuleSpec.TEN_BIG,
        )

        val ADDITION_BEAD = MasteryUnit(
            id = "p1_addition_bead",
            partId = 1,
            anchorId = "p1_i32_unite_maratonu",
            analyticsId = "p1_i32_ustalik",
            code = "u5",
            // 4 sayıda cevaplar 19 / 249 / 2499'a yığılıyor (boncuk kuralı birlikleri 4 ya da 9'da bırakıyor).
            maxCount = 3,
            rule = RuleSpec.BEAD,
        )

        // ── Bölüm 2: çıkarma, abaküs açık ──────────────────────────────────
        // Adet tavanı RuleSequenceGeneratorTest'ten: 4 sayıda kuralsız ve boncuk 3 basamakta kurulamıyor
        // (kuralsızda 1 basamakta cevap %67 "1"), 5'likte 1 basamakta cevap %44 "1" ve pay 0,33; yalnız
        // 10'luk 4 sayıyı kaldırıyor (bölüm 16).

        val SUBTRACTION_DIRECT = MasteryUnit(
            id = "p2_subtraction_direct",
            partId = 2,
            anchorId = "p2_i03_unite_maratonu",
            analyticsId = "p2_i03_ustalik",
            code = "p2u1",
            maxCount = 3,
            rule = RuleSpec.SUB_DIRECT,
        )

        val SUBTRACTION_FIVE = MasteryUnit(
            id = "p2_subtraction_five",
            partId = 2,
            anchorId = "p2_i08_unite_maratonu",
            analyticsId = "p2_i08_ustalik",
            code = "p2u2",
            maxCount = 3,
            rule = RuleSpec.SUB_FIVE,
        )

        val SUBTRACTION_TEN = MasteryUnit(
            id = "p2_subtraction_ten",
            partId = 2,
            anchorId = "p2_i14_unite_maratonu",
            analyticsId = "p2_i14_ustalik",
            code = "p2u3",
            maxCount = 5, // 1–14 en çok 4 sayı; uzman (15+) 5 sayı
            rule = RuleSpec.SUB_TEN,
        )

        val SUBTRACTION_BEAD = MasteryUnit(
            id = "p2_subtraction_bead",
            partId = 2,
            anchorId = "p2_i19_unite_maratonu",
            analyticsId = "p2_i19_ustalik",
            code = "p2u4",
            maxCount = 3,
            rule = RuleSpec.SUB_BEAD,
        )

        // ── Bölüm 4: körleme toplama (abaküs gizli, klavye) ────────────────

        val BLIND_ADDITION_DIRECT = MasteryUnit(
            id = "p4_blind_addition_direct",
            partId = 4,
            anchorId = "p4_i04_unite_maratonu",
            analyticsId = "p4_i04_ustalik",
            code = "p4u1",
            maxCount = 3,
            blind = true,
        )

        val BLIND_ADDITION_FIVE = MasteryUnit(
            id = "p4_blind_addition_five",
            partId = 4,
            anchorId = "p4_i09_unite_maratonu",
            analyticsId = "p4_i09_ustalik",
            code = "p4u2",
            maxCount = 3,
            rule = RuleSpec.FIVE,
            blind = true,
        )

        val BLIND_ADDITION_TEN_SMALL = MasteryUnit(
            id = "p4_blind_addition_ten_small",
            partId = 4,
            anchorId = "p4_i14_unite_maratonu",
            analyticsId = "p4_i14_ustalik",
            code = "p4u3",
            maxCount = 4,
            rule = RuleSpec.TEN_SMALL,
            blind = true,
        )

        val BLIND_ADDITION_TEN_BIG = MasteryUnit(
            id = "p4_blind_addition_ten_big",
            partId = 4,
            anchorId = "p4_i19_unite_maratonu",
            analyticsId = "p4_i19_ustalik",
            code = "p4u4",
            maxCount = 4,
            rule = RuleSpec.TEN_BIG,
            blind = true,
        )

        val BLIND_ADDITION_BEAD = MasteryUnit(
            id = "p4_blind_addition_bead",
            partId = 4,
            anchorId = "p4_i24_unite_maratonu",
            analyticsId = "p4_i24_ustalik",
            code = "p4u5",
            maxCount = 3,
            rule = RuleSpec.BEAD,
            blind = true,
        )

        // ── Bölüm 5: körleme çıkarma (abaküs gizli, klavye) ────────────────
        // İlk sayı en çok 2 basamak (RuleSpec.BLIND_SUB_*; dersler 80–99 eksi 2 basamaklılar). Adet hepsinde
        // 3 (dersler de 3): 10'lukta 4 sayı test sınırlarından geçiyor ama ilk sayı ≤99 olunca cevapların
        // %13–15'i "1" ve pay 0,48–0,53'e düşüyor (docs/UNITE_SONU_DONGUSU_TASARIM.md 17).

        val BLIND_SUBTRACTION_DIRECT = MasteryUnit(
            id = "p5_blind_subtraction_direct",
            partId = 5,
            anchorId = "p5_i04_unite_maratonu",
            analyticsId = "p5_i04_ustalik",
            code = "p5u1",
            maxCount = 3,
            rule = RuleSpec.BLIND_SUB_DIRECT,
            blind = true,
        )

        val BLIND_SUBTRACTION_FIVE = MasteryUnit(
            id = "p5_blind_subtraction_five",
            partId = 5,
            anchorId = "p5_i09_unite_maratonu",
            analyticsId = "p5_i09_ustalik",
            code = "p5u2",
            maxCount = 3,
            rule = RuleSpec.BLIND_SUB_FIVE,
            blind = true,
        )

        val BLIND_SUBTRACTION_TEN = MasteryUnit(
            id = "p5_blind_subtraction_ten",
            partId = 5,
            anchorId = "p5_i14_unite_maratonu",
            analyticsId = "p5_i14_ustalik",
            code = "p5u3",
            maxCount = 3,
            rule = RuleSpec.BLIND_SUB_TEN,
            blind = true,
        )

        val BLIND_SUBTRACTION_BEAD = MasteryUnit(
            id = "p5_blind_subtraction_bead",
            partId = 5,
            anchorId = "p5_i19_unite_maratonu",
            analyticsId = "p5_i19_ustalik",
            code = "p5u4",
            maxCount = 3,
            rule = RuleSpec.BLIND_SUB_BEAD,
            blind = true,
        )

        // ── Bölüm 3: çarpma, abaküs açık; Bölüm 6: çarpma, körleme (MultiplicationMasteryGenerator) ──

        val MULTIPLICATION_2X1 = MasteryUnit(
            id = "p3_multiplication_2x1",
            partId = 3,
            anchorId = "p3_i04_unite_maratonu",
            analyticsId = "p3_i04_ustalik",
            code = "p3u1",
            maxCount = 1,
            blind = false,
            multiplication = MulSpec.P3_2X1,
        )

        val MULTIPLICATION_2X2 = MasteryUnit(
            id = "p3_multiplication_2x2",
            partId = 3,
            anchorId = "p3_i09_unite_maratonu",
            analyticsId = "p3_i09_ustalik",
            code = "p3u2",
            maxCount = 1,
            blind = false,
            multiplication = MulSpec.P3_2X2,
        )

        val MULTIPLICATION_3X1 = MasteryUnit(
            id = "p3_multiplication_3x1",
            partId = 3,
            anchorId = "p3_i14_unite_maratonu",
            analyticsId = "p3_i14_ustalik",
            code = "p3u3",
            maxCount = 1,
            blind = false,
            multiplication = MulSpec.P3_3X1,
        )

        val MULTIPLICATION_3X2 = MasteryUnit(
            id = "p3_multiplication_3x2",
            partId = 3,
            anchorId = "p3_i19_unite_maratonu",
            analyticsId = "p3_i19_ustalik",
            code = "p3u4",
            maxCount = 1,
            blind = false,
            multiplication = MulSpec.P3_3X2,
        )

        val BLIND_MULTIPLICATION_2X1_EASY = MasteryUnit(
            id = "p6_blind_multiplication_2x1_easy",
            partId = 6,
            anchorId = "p6_i04_unite_maratonu",
            analyticsId = "p6_i04_ustalik",
            code = "p6u1",
            maxCount = 1,
            blind = true,
            multiplication = MulSpec.P6_2X1_EASY,
        )

        val BLIND_MULTIPLICATION_2X1_HARD = MasteryUnit(
            id = "p6_blind_multiplication_2x1_hard",
            partId = 6,
            anchorId = "p6_i09_unite_maratonu",
            analyticsId = "p6_i09_ustalik",
            code = "p6u2",
            maxCount = 1,
            blind = true,
            multiplication = MulSpec.P6_2X1_HARD,
        )

        val BLIND_MULTIPLICATION_2X2_EASY = MasteryUnit(
            id = "p6_blind_multiplication_2x2_easy",
            partId = 6,
            anchorId = "p6_i14_unite_maratonu",
            analyticsId = "p6_i14_ustalik",
            code = "p6u3",
            maxCount = 1,
            blind = true,
            multiplication = MulSpec.P6_2X2_EASY,
        )

        val BLIND_MULTIPLICATION_2X2_HARD = MasteryUnit(
            id = "p6_blind_multiplication_2x2_hard",
            partId = 6,
            anchorId = "p6_i19_unite_maratonu",
            analyticsId = "p6_i19_ustalik",
            code = "p6u4",
            maxCount = 1,
            blind = true,
            multiplication = MulSpec.P6_2X2_HARD,
        )

        val all = listOf(
            NUMBER_RECOGNITION,
            ADDITION_DIRECT, ADDITION_FIVE, ADDITION_TEN_SMALL, ADDITION_TEN_BIG, ADDITION_BEAD,
            SUBTRACTION_DIRECT, SUBTRACTION_FIVE, SUBTRACTION_TEN, SUBTRACTION_BEAD,
            BLIND_ADDITION_DIRECT, BLIND_ADDITION_FIVE, BLIND_ADDITION_TEN_SMALL, BLIND_ADDITION_TEN_BIG,
            BLIND_ADDITION_BEAD, BLIND_SUBTRACTION_DIRECT, BLIND_SUBTRACTION_FIVE, BLIND_SUBTRACTION_TEN,
            BLIND_SUBTRACTION_BEAD, MULTIPLICATION_2X1, MULTIPLICATION_2X2, MULTIPLICATION_3X1, MULTIPLICATION_3X2,
            BLIND_MULTIPLICATION_2X1_EASY, BLIND_MULTIPLICATION_2X1_HARD, BLIND_MULTIPLICATION_2X2_EASY,
            BLIND_MULTIPLICATION_2X2_HARD,
        )

        fun byId(id: String?): MasteryUnit? = all.firstOrNull { it.id == id }

        fun forAnchor(partId: Int, stableId: String): MasteryUnit? =
            all.firstOrNull { it.partId == partId && it.anchorId == stableId }
    }
}
