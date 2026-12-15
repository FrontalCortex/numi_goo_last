package com.example.app

import android.animation.ObjectAnimator
import android.content.Context
import android.util.Log
import android.widget.Toast
import android.content.res.ColorStateList
import android.os.Bundle
import androidx.fragment.app.Fragment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.app.GlobalLessonData.globalPartId
import com.example.app.GlobalValues.randomNumberChangeToString
import com.example.app.GlobalValues.randomUniqueNumberStrings
import com.example.app.MathOperationGenerator.generateRandomMathOperation1
import com.example.app.MathOperationGenerator.generateRelatedNumbers2
import com.example.app.databinding.FragmentMapBinding
import com.example.app.model.GuidePanelData
import com.example.app.model.LessonItem

class MapFragment : Fragment() {
    private var _binding: FragmentMapBinding? = null
    private val binding get() = _binding!!
    private lateinit var lessonsAdapter: LessonAdapter // Adapter'ı tanımla
    private var askQuestionBounceAnimators: List<ObjectAnimator>? = null
    /** Sobi'nin günlük testi düğmesi (bkz. [MapSobiTestButton]). */
    private var sobiTestButton: MapSobiTestButton? = null

    private val guidePanelBackCallback = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            // Panel açıkken veya beklenirken geri tuşunu yut, hiçbir şey yapma
        }
    }

    companion object {
        const val ARG_SHOW_GUIDE = "show_guide"

        /** Harita kapalıyken bekleyen ilerleme animasyonu için yoklama aralığı. */
        private const val LESSON_PROGRESS_RETRY_MS = 250L

        fun newInstance(showGuide: Boolean = false): MapFragment {
            val fragment = MapFragment()
            val args = Bundle().apply {
                putBoolean(ARG_SHOW_GUIDE, showGuide)
            }
            fragment.arguments = args
            return fragment
        }
        
        /**
         * Sütunların ne kadarında 5'lik kural gereksin ([MathOperationGenerator.generateFiveRuleMix]).
         * Karşılaştırma: i14'ün eski üreticisi sütun başına ~%60 üretiyordu (parametresi 0.8).
         * i14 pekiştirme dersiyle aynı yoğunlukta: ondan seyrek olmasın, zorluğu basamak sayısı artırsın.
         */
        private const val PRACTICE_RULE_RATE = 0.5
        private const val I14_RULE_RATE = 0.5

        /**
         * Sütunların ne kadarında 10'luk kural gereksin ([MathOperationGenerator.generateTenRuleMix]).
         * [TEN_PRACTICE_RATE]: "10'luk Toplama Pekiştirme". i19 eskiden her sütunda 10'luktu (%100);
         * artık [I19_FIRST_RATE] ile başlayıp [I19_SECOND_RATE] ve son adımda yine %100'e çıkıyor.
         */
        private const val TEN_PRACTICE_RATE = 0.5
        private const val I19_FIRST_RATE = 0.55
        private const val I19_SECOND_RATE = 0.75

        fun getLessonOperations(lessonId: Int): List<MathOperation> {
            return when (lessonId) {
                1 -> listOf(
                    MathOperation(null,"2", null),
                    MathOperation(null,"5", null),
                    MathOperation(null,"3", null),
                    MathOperation(null,"8", null),
                    MathOperation(null,"4", null),
                    MathOperation(null,"1", null),
                    MathOperation(null,"9", null),
                    MathOperation(null,"6", null),
                    MathOperation(null,"7", null),
                    MathOperation(null,"8", null)
                )
                2 -> randomUniqueNumberStrings(1, 7).map { n ->
                    MathOperation(null, n, null)
                }
                1000 -> randomUniqueNumberStrings(2, 7).map { n ->
                    MathOperation(null, n, null)
                }
                1003 -> listOf(
                    MathOperation(null,randomNumberChangeToString(3), null),
                    MathOperation(null,randomNumberChangeToString(4), null),
                    MathOperation(null,randomNumberChangeToString(5), null),
                    MathOperation(null,randomNumberChangeToString(4), null),
                    MathOperation(null,randomNumberChangeToString(3), null),
                    MathOperation(null,randomNumberChangeToString(4), null),
                    MathOperation(null,randomNumberChangeToString(5), null),
                    MathOperation(null,randomNumberChangeToString(4), null),
                )
                1005 -> listOf(
                    1 to 2,
                    2 to 2,
                    3 to 3,
                    4 to 2,
                    5 to 3,
                ).flatMap { (digitCount, count) ->
                    randomUniqueNumberStrings(digitCount, count).map { n ->
                        MathOperation(null, n, null)
                    }
                }
                4 -> listOf(MathOperation(4, "+", 5)) +
                        MathOperationGenerator.generateRelatedNumbersList(6, 1, 1)
                5 ->  MathOperationGenerator.generateRelatedNumbersList(8, 1, 1)
                1007 -> listOf(
                    MathOperationGenerator.generateRelatedNumbers(2, 2),
                    MathOperationGenerator.generateRelatedNumbers(2, 2),
                    MathOperationGenerator.generateRelatedNumbers(2, 2),
                    MathOperationGenerator.generateRelatedNumbers(2, 2),
                    MathOperationGenerator.generateRelatedNumbers(2, 2),
                    MathOperationGenerator.generateRelatedNumbers(2, 2),
                    MathOperationGenerator.generateRelatedNumbers(2, 2),
                    MathOperationGenerator.generateRelatedNumbers(2, 2),
                    MathOperationGenerator.generateRelatedNumbers(2, 2),

                )
                // i08: ilk 2 soru 3+2 basamakla ısınma, sonra 3+3. 8 soru: baraj (%75) 2 yanlışa izin versin.
                1010 -> MathOperationGenerator.generateRelatedNumbersList(2, 3, 2) +
                        MathOperationGenerator.generateRelatedNumbersList(6, 3, 3)

                // i09: eskiden iki adımda da 4+4 / 5+5 dönüşümlüydü (GA4: en güvenilir takılma). Artık uzunluk
                // kademeli: 1. adım 4+3 → 4+4, 2. adım 4+4 → 5+5.
                1013 -> MathOperationGenerator.generateRelatedNumbersList(4, 4, 3) +
                        MathOperationGenerator.generateRelatedNumbersList(4, 4, 4)
                1014 -> MathOperationGenerator.generateRelatedNumbersList(3, 4, 4) +
                        MathOperationGenerator.generateRelatedNumbersList(3, 5, 4) +
                        MathOperationGenerator.generateRelatedNumbersList(2, 5, 5)
                7 -> listOf(
                    MathOperationGenerator.generateRelatedNumbers0(1, 1),
                    MathOperationGenerator.generateRelatedNumbers0(1, 1),
                    MathOperationGenerator.generateRelatedNumbers(2, 2),
                    MathOperationGenerator.generateRelatedNumbers(2, 2),
                    MathOperationGenerator.generateRelatedNumbers(3, 3),
                    MathOperationGenerator.generateRelatedNumbers(3, 3),
                    MathOperationGenerator.generateRelatedNumbers(3, 3),
                    MathOperationGenerator.generateRelatedNumbers(4, 4),
                    MathOperationGenerator.generateRelatedNumbers(4, 4),
                    MathOperationGenerator.generateRelatedNumbers(4, 4),
                    MathOperationGenerator.generateRelatedNumbers(5, 5),
                    MathOperationGenerator.generateRelatedNumbers(5, 5),
                    MathOperationGenerator.generateRelatedNumbers(5, 5),
                    )
                8-> listOf(
                    MathOperation(3,"+", 4),
                    MathOperation(2,"+", 3),
                    MathOperation(4,"+", 1),
                    MathOperation(3,"+", 2),
                    MathOperation(1,"+", 4),
                    MathOperation(4,"+", 2),
                    MathOperation(2,"+", 3),
                    MathOperation(3,"+", 3))
                // i12 2. adım: tek basamak (kural zaten yeni) + 2+1 basamak. Eskiden doğrudan her sorusu
                // kurallı 2+2'ye çıkılıyordu: yeni kural, basamak ve yoğunluk aynı anda artıyordu.
                9 -> MathOperationGenerator.generateFiveRuleMix(
                    List(4) { 1 to 1 } + List(6) { 2 to 1 },
                    PRACTICE_RULE_RATE,
                )
                // i12 3. adım: 2+2.
                10 -> MathOperationGenerator.generateFiveRuleMix(List(10) { 2 to 2 }, PRACTICE_RULE_RATE)
                // i13: basamak adım adım 2 → 3, adım başı 8 soru (eskiden 3 × 10 soru, sütun başına ~%60 kural).
                12 -> MathOperationGenerator.generateFiveRuleMix(List(8) { 2 to 2 }, PRACTICE_RULE_RATE)
                13 -> MathOperationGenerator.generateFiveRuleMix(
                    listOf(2 to 2, 2 to 2, 3 to 2, 2 to 3, 3 to 2, 2 to 3, 3 to 3, 3 to 3),
                    PRACTICE_RULE_RATE,
                )
                14 -> MathOperationGenerator.generateFiveRuleMix(List(8) { 3 to 3 }, PRACTICE_RULE_RATE)
                // i14: kural yoğunluğu [I14_RULE_RATE]; 5+5 basamak yalnızca son adımda ve en fazla 2 tane.
                // Neden: GA4'te derse giren 13 kişiden 7'si bitirdi; 18 tanımsız olduğu için son adım 17'ye
                // düşüyor, 2. ve 3. adım aynı zorluktaydı.
                16 -> MathOperationGenerator.generateFiveRuleMix(List(7) { 4 to 4 }, I14_RULE_RATE)
                17 -> MathOperationGenerator.generateFiveRuleMix(
                    listOf(4 to 4, 5 to 4, 4 to 4, 4 to 5, 4 to 4, 5 to 4),
                    I14_RULE_RATE,
                )
                18 -> MathOperationGenerator.generateFiveRuleMix(
                    listOf(4 to 4, 4 to 5, 5 to 4, 5 to 5, 4 to 4, 5 to 5),
                    I14_RULE_RATE,
                )
                // "5'lik Toplama Pekiştirme" (i13 ile i14 arası), 1. adım: kardeş ezberi + "kural gerekiyor
                // mu?" kararı. İki grup ayrı üretiliyor ki tek basamaklılar önce gelsin ve ikisi de yarı yarıya olsun.
                1200 -> MathOperationGenerator.generateFiveRuleMix(List(4) { 1 to 1 }, PRACTICE_RULE_RATE) +
                        MathOperationGenerator.generateFiveRuleMix(List(4) { 2 to 2 }, PRACTICE_RULE_RATE)
                // 2. adım: i14'ün 4-5 basamağına köprü.
                1201 -> MathOperationGenerator.generateFiveRuleMix(List(4) { 3 to 3 }, PRACTICE_RULE_RATE) +
                        MathOperationGenerator.generateFiveRuleMix(
                            listOf(3 to 4, 4 to 3, 3 to 4, 4 to 3),
                            PRACTICE_RULE_RATE,
                        )
                19 -> listOf(
                    generateRandomMathOperation1(),
                    generateRandomMathOperation1(),
                    generateRelatedNumbers2(3, 3),
                    generateRelatedNumbers2(3, 3),
                    generateRelatedNumbers2(3, 3),
                    generateRelatedNumbers2(3, 3),
                    generateRelatedNumbers2(3, 4),
                    generateRelatedNumbers2(4, 3),
                    generateRelatedNumbers2(5, 5),
                    generateRelatedNumbers2(5, 4),
                    generateRelatedNumbers2(5, 5),
                )
                // i17 (10'luk ilk ders) 1. adım: yalnız tek basamaklı 10'luk sorular; iki basamaklılar 2. adımda.
                20 -> listOf(
                    MathOperation(7,"+", 3),
                    MathOperation(8,"+", 2),
                    MathOperation(9,"+", 2),
                    MathOperation(6,"+", 4),
                    MathOperation(7,"+", 5),
                    MathOperation(9,"+", 1),
                    MathOperation(8,"+", 3),
                    MathOperation(6,"+", 5),
                    MathOperation(9,"+", 4),
                    MathOperation(7,"+", 4))
                // i17 2. (ve aynı setle 3.) adım: iki basamaklı 10'luk sorular.
                21 -> MathOperationGenerator.generateMathOperationList(5) + listOf(
                    MathOperation(17,"+", 4),
                    MathOperation(19,"+", 1),
                    MathOperation(29,"+", 3),
                    MathOperation(80,"+", 50),
                )
                // i18 (elde mantığı): iki yeni durum ayrı ayrı. Onlar 4 → elde 5'lik kural ister,
                // onlar 9 → elde yeniden 10'luk ister (zincir). 3. adım karışık + 2 kolay soru.
                24 -> MathOperationGenerator.generateCarryList(4, 8)
                25 -> MathOperationGenerator.generateCarryList(9, 8)
                26 -> MathOperationGenerator.generateCarryMix()
                // "10'luk Toplama Pekiştirme" (i18 ile i19 arası): sütunların yarısı 10'luk, kalanı doğrudan
                // ya da 5'lik. 1. adım 2+2, 2. adım 3+3.
                1202 -> MathOperationGenerator.generateTenRuleMix(List(8) { 2 }, TEN_PRACTICE_RATE)
                1203 -> MathOperationGenerator.generateTenRuleMix(List(8) { 3 }, TEN_PRACTICE_RATE)
                // i19: 3+3. 1. adım sütunların ~%55'i, 2. adım ~%75'i 10'luk; 3. adım hepsi.
                28 -> MathOperationGenerator.generateTenRuleMix(List(8) { 3 }, I19_FIRST_RATE)
                29 -> MathOperationGenerator.generateTenRuleMix(List(8) { 3 }, I19_SECOND_RATE)
                30 -> List(8) { MathOperationGenerator.generateMathOperationWithDigits(3,3) }
                32 -> listOf(
                    MathOperationGenerator.generateMathOperationWithDigits(4,4),
                    MathOperationGenerator.generateMathOperationWithDigits(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits(3,3),
                    MathOperationGenerator.generateMathOperationWithDigits(4,4),
                    MathOperationGenerator.generateMathOperationWithDigits(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits(3,3),
                    MathOperationGenerator.generateMathOperationWithDigits(4,3),
                )
                36 -> listOf(
                    MathOperationGenerator.generateMathOperation(),
                    MathOperationGenerator.generateMathOperation(),
                    MathOperationGenerator.generateMathOperationWithDigits(2,2),
                    MathOperationGenerator.generateMathOperationWithDigits(2,2),
                    MathOperationGenerator.generateMathOperationWithDigits(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits(3,3),
                    MathOperationGenerator.generateMathOperationWithDigits(4,4),
                    MathOperationGenerator.generateMathOperationWithDigits(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits(4,4),
                    MathOperationGenerator.generateMathOperationWithDigits(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits(4,4)
                    )
                37 -> listOf(
                    MathOperation(4, "+", 6),
                    MathOperation(4, "+", 9),
                    MathOperation(17, "+", 8),
                    MathOperation(3, "+", 7),
                    MathOperation(3, "+", 8),
                    MathOperation(4, "+", 7),
                    MathOperation(4, "+", 6),
                    MathOperation(2, "+", 8),
                    MathOperation(8, "+", 9)
                )
                38 -> MathOperationGenerator.generateMathOperationList3(8)
                41 -> MathOperationGenerator.generateMathOperationList4(8)
                44 -> listOf(
                    MathOperationGenerator.generateMathOperationWithDigits2(3,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(3,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(3,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(3,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(3,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(3,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(3,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(3,3),
                )
                48 -> listOf(
                    MathOperationGenerator.generateMathOperationWithDigits2(4,4),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,4),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,4),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,4),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,4),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,3),
                )
                52 -> listOf(
                    MathOperationGenerator.generateMathOperation3(),
                    MathOperationGenerator.generateMathOperation3(),
                    MathOperationGenerator.generateMathOperationWithDigits2(2,2),
                    MathOperationGenerator.generateMathOperationWithDigits2(2,2),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,4),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,4),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,4),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,3),
                    MathOperationGenerator.generateMathOperationWithDigits2(4,4),
                    )
                53 -> listOf(
                    MathOperation(6,"+", 6),
                    MathOperation(7,"+", 7),
                    MathOperation(5,"+", 8),
                    MathOperation(5,"+", 9),
                    MathOperation(8,"+", 6),
                    MathOperation(6,"+", 7),
                    MathOperation(6,"+", 8),
                    MathOperation(5,"+", 9),
                    MathOperation(16,"+", 7),
                    MathOperation(28,"+", 6)
                )
                54 -> listOf(
                    MathOperation(5,"+", 9),
                    MathOperation(8,"+", 6),
                    MathOperation(5,"+", 6),
                    MathOperation(16,"+", 7),
                    MathOperation(16,"+", 18),
                    MathOperation(5,"+", 8),
                    MathOperation(50,"+", 90),
                    MathOperation(17,"+", 7),
                    MathOperation(5,"+", 8),
                    MathOperation(15,"+", 9)
                )
                55 -> listOf(
                    MathOperationGenerator.generateMathOperationBeadRule(),
                    MathOperationGenerator.generateMathOperationBeadRule(),
                    MathOperationGenerator.generateMathOperationBeadRule(),
                    MathOperationGenerator.generateMathOperationBeadRule(),
                    MathOperationGenerator.generateMathOperationBeadRule(),
                    MathOperationGenerator.generateMathOperationBeadRule(),
                    MathOperationGenerator.generateMathOperationBeadRule(),
                    MathOperationGenerator.generateMathOperationBeadRule(),
                )
                57 -> listOf(
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(2,2),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(2,2),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(2,2),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(2,2),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(2,2),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(2,2),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(2,2),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(2,2),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(2,2),
                )
                61 -> listOf(
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(3,3),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(4,4),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(3,3),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(4,4),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(3,3),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(4,4),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(3,3),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(4,4),
                )
                65 -> listOf(
                    MathOperationGenerator.generateMathOperationBeadRule(),
                    MathOperationGenerator.generateMathOperationBeadRule(),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(2,2),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(2,2),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(3,3),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(3,3),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(4,4),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(4,4),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(3,3),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(3,3),
                    MathOperationGenerator.generateMathOperationWithDigitsBeadRule(4,4),

                    )
                66 -> listOf(
                    MathOperationGenerator.irregularExtraction(2,2),
                    MathOperationGenerator.irregularExtraction(2,2),
                    MathOperationGenerator.irregularExtraction(2,2),
                    MathOperationGenerator.irregularExtraction(2,2),
                    MathOperationGenerator.irregularExtraction(2,2),
                    MathOperationGenerator.irregularExtraction(2,2),
                    MathOperationGenerator.irregularExtraction(2,2),
                    MathOperationGenerator.irregularExtraction(2,2)
                )
                70 -> listOf(
                    MathOperationGenerator.irregularExtraction(3,3),
                    MathOperationGenerator.irregularExtraction(4,4),
                    MathOperationGenerator.irregularExtraction(5,5),
                    MathOperationGenerator.irregularExtraction(4,4),
                    MathOperationGenerator.irregularExtraction(3,3),
                    MathOperationGenerator.irregularExtraction(4,4),
                    MathOperationGenerator.irregularExtraction(5,5),
                    MathOperationGenerator.irregularExtraction(4,4),
                    )
                74 -> listOf(
                    MathOperationGenerator.irregularExtraction(2,2),
                    MathOperationGenerator.irregularExtraction(2,2),
                    MathOperationGenerator.irregularExtraction(3,3),
                    MathOperationGenerator.irregularExtraction(3,3),
                    MathOperationGenerator.irregularExtraction(4,4),
                    MathOperationGenerator.irregularExtraction(4,4),
                    MathOperationGenerator.irregularExtraction(4,4),
                    MathOperationGenerator.irregularExtraction(4,4),
                    MathOperationGenerator.irregularExtraction(5,5),
                    MathOperationGenerator.irregularExtraction(5,5),
                    MathOperationGenerator.irregularExtraction(5,5),
                    MathOperationGenerator.irregularExtraction(5,5),

                )
                75 -> listOf(
                    MathOperation(5, "-", 2),
                    MathOperation(7, "-", 3),
                    MathOperation(8, "-", 4),
                    MathOperation(60, "-", 20),
                    MathOperation(5, "-", 1),
                    MathOperation(6, "-", 2),
                    MathOperation(5, "-", 3),
                    MathOperation(50, "-", 10),
                    MathOperation(6, "-", 4),
                    MathOperation(6, "-", 3),
                    MathOperation(5, "-", 2),
                    MathOperation(5, "-", 1),
                )
                76 -> listOf(
                    MathOperationGenerator.irregularExtractionFiveRules(2,2),
                    MathOperationGenerator.irregularExtractionFiveRules(2,2),
                    MathOperationGenerator.irregularExtractionFiveRules(2,2),
                    MathOperationGenerator.irregularExtractionFiveRules(2,2),
                    MathOperationGenerator.irregularExtractionFiveRules(2,2),
                    MathOperationGenerator.irregularExtractionFiveRules(2,2),
                    MathOperationGenerator.irregularExtractionFiveRules(2,2),
                    MathOperationGenerator.irregularExtractionFiveRules(2,2),

                    )
                79 -> listOf(
                    MathOperationGenerator.irregularExtractionFiveRules(3,3),
                    MathOperationGenerator.irregularExtractionFiveRules(3,3),
                    MathOperationGenerator.irregularExtractionFiveRules(3,3),
                    MathOperationGenerator.irregularExtractionFiveRules(3,3),
                    MathOperationGenerator.irregularExtractionFiveRules(3,3),
                    MathOperationGenerator.irregularExtractionFiveRules(3,3),
                    MathOperationGenerator.irregularExtractionFiveRules(3,3),
                    MathOperationGenerator.irregularExtractionFiveRules(3,3),
                    )
                83 -> listOf(
                    MathOperationGenerator.irregularExtractionFiveRulesMix(3,3),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(4,4),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(3,3),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(4,4),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(3,3),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(3,3),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(4,4),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(3,3),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(3,3),

                    )
                87 -> listOf(
                    MathOperationGenerator.irregularExtractionFiveRules(2,2),
                    MathOperationGenerator.irregularExtractionFiveRules(2,2),
                    MathOperationGenerator.irregularExtractionFiveRules(3,3),
                    MathOperationGenerator.irregularExtractionFiveRules(3,3),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(3,3),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(4,4),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(3,3),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(4,4),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(3,3),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(4,4),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(3,3),
                    MathOperationGenerator.irregularExtractionFiveRulesMix(4,4),


                    )
                88 -> listOf(
                    MathOperation(10, "-", 1),
                    MathOperation(11, "-", 2),
                    MathOperation(12, "-", 3),
                    MathOperation(13, "-", 4),
                    MathOperation(14, "-", 5),
                    MathOperation(15, "-", 6),
                    MathOperation(16, "-", 7),
                    MathOperation(17, "-", 8),
                    MathOperation(18, "-", 9)
                )
                89 -> listOf(
                    MathOperation(100, "-", 10),
                    MathOperation(10, "-", 2),
                    MathOperation(11, "-", 3),
                    MathOperation(12, "-", 4),
                    MathOperation(13, "-", 5),
                    MathOperation(10, "-", 6),
                    MathOperation(15, "-", 7),
                    MathOperation(17, "-", 8),
                    MathOperation(10, "-", 9)
                )
                90 -> MathOperationGenerator.extractionGenerateMathOperationList(9)
                91 -> MathOperationGenerator.extractionGenerateMathOperationList(12)
                92 -> listOf(
                    MathOperationGenerator.extractionGenerateMathOperationTen(),
                    MathOperationGenerator.extractionGenerateMathOperationTen(),
                    MathOperationGenerator.extractionGenerateMathOperationTen(),
                    MathOperationGenerator.extractionGenerateMathOperationTen(),
                    MathOperationGenerator.extractionGenerateMathOperationTen(),
                    MathOperationGenerator.extractionGenerateMathOperationTen(),
                    MathOperationGenerator.extractionGenerateMathOperationTen(),
                    MathOperationGenerator.extractionGenerateMathOperationTen(),
                )
                96 -> listOf(
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRules(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRules(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRules(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRules(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRules(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRules(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRules(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRules(),
                )
                100 -> listOf(
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtreme(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtreme(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtreme(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtreme(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtreme(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtreme(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtreme(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtreme()
                )
                104 -> listOf(
                    MathOperationGenerator.extractionGenerateMathOperation(),
                    MathOperationGenerator.extractionGenerateMathOperation(),
                    MathOperationGenerator.extractionGenerateMathOperationTen(),
                    MathOperationGenerator.extractionGenerateMathOperationTen(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtremeForMaraton(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtremeForMaraton(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtremeForMaraton(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtremeForMaraton(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtremeForMaraton(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtremeForMaraton(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtremeForMaraton(),
                    MathOperationGenerator.extractionGenerateMathOperationTenWithOtherRulesExtremeForMaraton(),
                )
                105 -> listOf(
                    MathOperation(11,"-", 6),
                    MathOperation(22,"-", 6),
                    MathOperation(13,"-", 7),
                    MathOperation(12,"-", 7),
                    MathOperation(23,"-", 8),
                    MathOperation(34,"-", 8),
                    MathOperation(24,"-", 9),
                    MathOperation(14,"-", 9),
                    MathOperation(34,"-", 6),
                    MathOperation(24,"-", 7)
                )
                106 -> MathOperationGenerator.extractionBeadRulesList(8)
                109 -> listOf(
                    MathOperationGenerator.extractionBeadRulesThreeTwo(),
                    MathOperationGenerator.extractionBeadRulesThreeTwo(),
                    MathOperationGenerator.extractionBeadRulesThreeTwo(),
                    MathOperationGenerator.extractionBeadRulesThreeTwo(),
                    MathOperationGenerator.extractionBeadRulesThreeTwo(),
                    MathOperationGenerator.extractionBeadRulesThreeTwo(),
                    MathOperationGenerator.extractionBeadRulesThreeTwo(),
                    MathOperationGenerator.extractionBeadRulesThreeTwo(),
                    MathOperationGenerator.extractionBeadRulesThreeTwo(),
                )
                113 -> listOf(
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree()
                )
                117 -> listOf(
                    MathOperationGenerator.extractionBeadRules(),
                    MathOperationGenerator.extractionBeadRules(),
                    MathOperationGenerator.extractionBeadRulesThreeTwo(),
                    MathOperationGenerator.extractionBeadRulesThreeTwo(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),
                    MathOperationGenerator.extractionBeadRulesFourThree(),

                    )
                118 -> listOf(
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    )
                122 -> listOf(
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                )
                126 -> listOf(
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                )
                130 -> listOf(
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),

                    )
                131 -> listOf(
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                )
                135 -> listOf(
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                )
                139 -> listOf(
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    )
                140 -> listOf(
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                )
                144 -> listOf(
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),
                    MathOperationGenerator.multiplicationThreeFull(),

                    )
                145 -> listOf(
                    MathOperationGenerator.multiplicationThreeTwoFive(),
                    MathOperationGenerator.multiplicationThreeTwoFive(),
                    MathOperationGenerator.multiplicationThreeTwoFive(),
                    MathOperationGenerator.multiplicationThreeTwoFive(),
                    MathOperationGenerator.multiplicationThreeTwoFive(),
                    MathOperationGenerator.multiplicationThreeTwoFive(),
                    MathOperationGenerator.multiplicationThreeTwoFive(),
                    MathOperationGenerator.multiplicationThreeTwoFive(),
                )
                149 -> listOf(
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                )
                153 -> listOf(
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                    MathOperationGenerator.multiplicationThreeTwoFull(),
                )
                else -> emptyList()
            }
        }

        /**
         * [requestedId] için operasyon yoksa [minLessonId]'ye kadar birer azaltarak ilk dolu id'yi döner.
         */
        fun resolveLessonOperationsId(requestedId: Int, minLessonId: Int): Int {
            var id = requestedId
            while (getLessonOperations(id).isEmpty() && id > minLessonId) {
                id--
            }
            return id
        }

        fun resolveLessonOperationsBlindingId(requestedId: Int, minLessonId: Int): Int {
            var id = requestedId
            while (getLessonOperationsBlinding(id).isEmpty() && id > minLessonId) {
                id--
            }
            return id
        }

        fun getLessonOperationsBlinding(lessonId: Int): List<Any>{
            return when (lessonId) {
                1 -> listOf(
                    listOf(10,3,5,10),
                    listOf(7,20,10,11),
                    listOf(12,10,5,50),
                    listOf(2,5,2,40),
                    listOf(5,3,20,10)
                )
                2 -> listOf(
                    listOf(13,10,1,20),
                    listOf(4,20,50,10),
                    listOf(13,10,5,50),
                    listOf(6,1,10,10),
                    listOf(10,5,10,11)
                )
                3 -> listOf(
                    listOf(10,3,5,10),
                    listOf(7,20,10,11),
                    listOf(12,10,5,50),
                    listOf(2,5,2,40),
                    listOf(5,3,20,10)
                )
                4 -> listOf(
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                )
                5 -> listOf(
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                )
                9 -> listOf(
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                )
                13 -> listOf(
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                    MathOperationGenerator.generateSequence1(3),
                )
                14 -> listOf(
                    MathOperationGenerator.generateSequence5RulesNew(3),
                    MathOperationGenerator.generateSequence5RulesNew(3),
                    MathOperationGenerator.generateSequence5RulesNew(3),
                    MathOperationGenerator.generateSequence5RulesNew(3),
                    MathOperationGenerator.generateSequence5RulesNew(3),
                    MathOperationGenerator.generateSequence5RulesNew(3)
                )
                19 -> listOf(
                    MathOperationGenerator.generateSequence10RulesEasyNew(3),
                    MathOperationGenerator.generateSequence10RulesEasyNew(3),
                    MathOperationGenerator.generateSequence10RulesEasyNew(3),
                    MathOperationGenerator.generateSequence10RulesEasyNew(3),
                    MathOperationGenerator.generateSequence10RulesEasyNew(3),
                    MathOperationGenerator.generateSequence10RulesEasyNew(3),
                )
                22 -> listOf(
                    MathOperationGenerator.generateSequence10RulesEasyOneCount(4),
                    MathOperationGenerator.generateSequence10RulesEasyOneCount(4),
                    MathOperationGenerator.generateSequence10RulesEasyOneCount(4),
                    MathOperationGenerator.generateSequence10RulesEasyOneCount(4),
                    MathOperationGenerator.generateSequence10RulesEasyOneCount(4),
                    MathOperationGenerator.generateSequence10RulesEasyOneCount(4),
                    )
                23 -> listOf(
                    MathOperationGenerator.generateSequence10RulesEasyNew(3),
                    MathOperationGenerator.generateSequence10RulesEasyNew(3),
                    MathOperationGenerator.generateSequence10RulesEasyNew(3),
                    MathOperationGenerator.generateSequence10RulesEasyNew(3),
                    MathOperationGenerator.generateSequence10RulesEasyNew(3),
                    MathOperationGenerator.generateSequence10RulesEasyNew(3),
                    )
                1024 -> listOf(
                    MathOperationGenerator.generateSequence10RulesEasyOldOneCount(4),
                    MathOperationGenerator.generateSequence10RulesEasyOldOneCount(4),
                    MathOperationGenerator.generateSequence10RulesEasyOldOneCount(4),
                    MathOperationGenerator.generateSequence10RulesEasyOldOneCount(4),
                    MathOperationGenerator.generateSequence10RulesEasyOldOneCount(4),
                    MathOperationGenerator.generateSequence10RulesEasyOldOneCount(4),
                    )
                24 -> listOf(
                    MathOperationGenerator.generateSequence10RulesEasyOld(3),
                    MathOperationGenerator.generateSequence10RulesEasyOld(3),
                    MathOperationGenerator.generateSequence10RulesEasyOld(3),
                    MathOperationGenerator.generateSequence10RulesEasyOld(3),
                    MathOperationGenerator.generateSequence10RulesEasyOld(3),
                    MathOperationGenerator.generateSequence10RulesEasyOld(3),
                )
                28 -> listOf(
                    MathOperationGenerator.generateSequence10RulesEasyOld(3),
                    MathOperationGenerator.generateSequence10RulesEasyOld(3),
                    MathOperationGenerator.generateSequence10RulesEasyOld(3),
                    MathOperationGenerator.generateSequence10RulesEasyOld(3),
                    MathOperationGenerator.generateSequence10RulesEasyOld(3),
                    MathOperationGenerator.generateSequence10RulesEasyOld(3),
                )
                29 -> listOf(
                    MathOperationGenerator.generateSequenceBeadRules(3),
                    MathOperationGenerator.generateSequenceBeadRules(3),
                    MathOperationGenerator.generateSequenceBeadRules(3),
                    MathOperationGenerator.generateSequenceBeadRules(3),
                    MathOperationGenerator.generateSequenceBeadRules(3),
                    MathOperationGenerator.generateSequenceBeadRules(3),
                )
                1029 -> listOf(
                    MathOperationGenerator.generateSequenceBeadRules(3),
                    MathOperationGenerator.generateSequenceBeadRules(3),
                    MathOperationGenerator.generateSequenceBeadRules(3),
                    MathOperationGenerator.generateSequenceBeadRules(3),
                    MathOperationGenerator.generateSequenceBeadRules(3),
                    MathOperationGenerator.generateSequenceBeadRules(3),
                )
                34 -> listOf(
                    MathOperationGenerator.generateSequenceExtraction(3),
                    MathOperationGenerator.generateSequenceExtraction(3),
                    MathOperationGenerator.generateSequenceExtraction(3),
                    MathOperationGenerator.generateSequenceExtraction(3),
                    MathOperationGenerator.generateSequenceExtraction(3),
                    MathOperationGenerator.generateSequenceExtraction(3),
                )
                39 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionFiveRules(3),
                    MathOperationGenerator.generateSequenceExtractionFiveRules(3),
                    MathOperationGenerator.generateSequenceExtractionFiveRules(3),
                    MathOperationGenerator.generateSequenceExtractionFiveRules(3),
                    MathOperationGenerator.generateSequenceExtractionFiveRules(3),
                    MathOperationGenerator.generateSequenceExtractionFiveRules(3),
                )
                44 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionTenRules(3),
                    MathOperationGenerator.generateSequenceExtractionTenRules(3),
                    MathOperationGenerator.generateSequenceExtractionTenRules(3),
                    MathOperationGenerator.generateSequenceExtractionTenRules(3),
                    MathOperationGenerator.generateSequenceExtractionTenRules(3),
                    MathOperationGenerator.generateSequenceExtractionTenRules(3),
                )
                49 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionBeadRules(3),
                    MathOperationGenerator.generateSequenceExtractionBeadRules(3),
                    MathOperationGenerator.generateSequenceExtractionBeadRules(3),
                    MathOperationGenerator.generateSequenceExtractionBeadRules(3),
                    MathOperationGenerator.generateSequenceExtractionBeadRules(3),
                    MathOperationGenerator.generateSequenceExtractionBeadRules(3),
                )
                54 -> listOf(
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                )
                1054 -> listOf(
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                    MathOperationGenerator.multiplicationLessFive(),
                )
                58 -> listOf(
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                    MathOperationGenerator.multiplicationLessFiveFull(),
                )
                63 -> listOf(
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                    MathOperationGenerator.multiplicationFull(),
                )
                68 -> listOf(
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                )
                72 -> listOf(
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                    MathOperationGenerator.multiplicationTwo(),
                )
                73 -> listOf(
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                )
                77 -> listOf(
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                    MathOperationGenerator.multiplicationTwoFull(),
                )
                78 -> listOf(
                    MathOperationGenerator.generalCollectionOneDigits(4),
                    MathOperationGenerator.generalCollectionOneDigits(4),
                    MathOperationGenerator.generalCollectionOneDigits(4),
                )
                1000 -> listOf(
                    MathOperationGenerator.generalCollectionOneDigits(6),
                    MathOperationGenerator.generalCollectionOneDigits(6),
                    MathOperationGenerator.generalCollectionOneDigits(6),
                )
                79 -> listOf(
                    MathOperationGenerator.generalCollectionTwoDigits(4),
                    MathOperationGenerator.generalCollectionTwoDigits(4),
                    MathOperationGenerator.generalCollectionTwoDigits(4),
                )
                80 -> listOf(
                    MathOperationGenerator.generalCollectionTwoDigits(4),
                    MathOperationGenerator.generalCollectionTwoDigits(4),
                    MathOperationGenerator.generalCollectionTwoDigits(4),
                )
                1001 -> listOf(
                    MathOperationGenerator.generalCollectionTwoDigits(6),
                    MathOperationGenerator.generalCollectionTwoDigits(6),
                    MathOperationGenerator.generalCollectionTwoDigits(6),
                    )
                81 -> listOf(
                    MathOperationGenerator.generalCollectionThreeDigits(4),
                    MathOperationGenerator.generalCollectionThreeDigits(4),
                    MathOperationGenerator.generalCollectionThreeDigits(4),
                )
                1002 -> listOf(
                    MathOperationGenerator.generalCollectionThreeDigits(6),
                    MathOperationGenerator.generalCollectionThreeDigits(6),
                    MathOperationGenerator.generalCollectionThreeDigits(6),
                )
                82 -> listOf(
                    MathOperationGenerator.generalCollectionThreeDigits(7),
                    MathOperationGenerator.generalCollectionThreeDigits(7),
                    MathOperationGenerator.generalCollectionThreeDigits(7),
                )
                83 -> listOf(
                    //MathOperationGenerator.generalCollectionFourDigits(4),
                    //MathOperationGenerator.generalCollectionFourDigits(4),
                    //MathOperationGenerator.generalCollectionFourDigits(4),
                )
                1003 -> listOf(
                    MathOperationGenerator.generalCollectionOneDigits(15),
                    MathOperationGenerator.generalCollectionOneDigits(15),
                    MathOperationGenerator.generalCollectionOneDigits(15)
                )
                1004 -> listOf(
                    MathOperationGenerator.generalCollectionTwoDigits(10),
                    MathOperationGenerator.generalCollectionTwoDigits(10),
                    MathOperationGenerator.generalCollectionTwoDigits(10)
                )
                1005 -> listOf(
                    MathOperationGenerator.generalCollectionThreeDigits(10),
                    MathOperationGenerator.generalCollectionThreeDigits(10),
                    MathOperationGenerator.generalCollectionThreeDigits(10)
                )
                1006 -> listOf(
                    MathOperationGenerator.generalCollectionOneDigits(20),
                    MathOperationGenerator.generalCollectionOneDigits(20),
                    MathOperationGenerator.generalCollectionOneDigits(20)
                )
                84 -> listOf(
                    MathOperationGenerator.generalCollectionFourDigits(10),
                    MathOperationGenerator.generalCollectionFourDigits(10),
                    MathOperationGenerator.generalCollectionFourDigits(10),
                )
                85 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionRace(4),
                    MathOperationGenerator.generateSequenceExtractionRace(4),
                    MathOperationGenerator.generateSequenceExtractionRace(4),
                )
                1007 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionRace(6),
                    MathOperationGenerator.generateSequenceExtractionRace(6),
                    MathOperationGenerator.generateSequenceExtractionRace(6),
                )
                86 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionRaceTwoDigits(4),
                    MathOperationGenerator.generateSequenceExtractionRaceTwoDigits(4),
                    MathOperationGenerator.generateSequenceExtractionRaceTwoDigits(4),
                )
                1008 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionRaceTwoDigits(6),
                    MathOperationGenerator.generateSequenceExtractionRaceTwoDigits(6),
                    MathOperationGenerator.generateSequenceExtractionRaceTwoDigits(6)
                )
                87 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionRaceTwoDigits(7),
                    MathOperationGenerator.generateSequenceExtractionRaceTwoDigits(7),
                    MathOperationGenerator.generateSequenceExtractionRaceTwoDigits(7),
                )
                88 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionRaceThreeDigits(4),
                    MathOperationGenerator.generateSequenceExtractionRaceThreeDigits(4),
                    MathOperationGenerator.generateSequenceExtractionRaceThreeDigits(4),
                )
                1009 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionRaceHard(15),
                    MathOperationGenerator.generateSequenceExtractionRaceHard(15),
                    MathOperationGenerator.generateSequenceExtractionRaceHard(15),
                )
                1010 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionRaceTwoDigitsHard(10),
                    MathOperationGenerator.generateSequenceExtractionRaceTwoDigitsHard(10),
                    MathOperationGenerator.generateSequenceExtractionRaceTwoDigitsHard(10),
                )
                1011 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionRaceFourDigits(10),
                    MathOperationGenerator.generateSequenceExtractionRaceFourDigits(10),
                    MathOperationGenerator.generateSequenceExtractionRaceFourDigits(10),
                )
                89 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionRaceThreeDigits(7),
                    MathOperationGenerator.generateSequenceExtractionRaceThreeDigits(7),
                    MathOperationGenerator.generateSequenceExtractionRaceThreeDigits(7),
                    MathOperationGenerator.generateSequenceExtractionRaceThreeDigits(7)
                )
                90 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionRaceThreeDigitsHard(10),
                    MathOperationGenerator.generateSequenceExtractionRaceThreeDigitsHard(10),
                    MathOperationGenerator.generateSequenceExtractionRaceThreeDigitsHard(10),
                )
                91 -> listOf(
                    MathOperationGenerator.generateSequenceExtractionRaceHard(20),
                    MathOperationGenerator.generateSequenceExtractionRaceHard(20),
                    MathOperationGenerator.generateSequenceExtractionRaceHard(20),
                )
                100-> listOf(

                )
                else -> emptyList()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        retainInstance = true
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMapBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Geri tuşunu engelleme callback'ini kaydet (başlangıçta isEnabled = false)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, guidePanelBackCallback)

        // Veriyi yükle (lokal → yoksa Firestore → yoksa varsayılan); hazır olunca listeyi kur
        GlobalLessonData.initialize(requireContext(), globalPartId) {
            activity?.runOnUiThread {
                // Firestore yüklemesi view yok edildikten sonra bitebiliyor (Play vitals:
                // getBinding NPE). View yoksa listeyi kurmuyoruz; yeni view kendi yüklemesini yapar.
                if (!isAdded || _binding == null) return@runOnUiThread
                setupRecyclerView()
                changeAdapterList()
            }
        }
        setupGuidePanel()
        setupAskQuestionButton()
        // Sobi'nin günlük testi: "Öğretmene sor"un üstünde ayrı bir düğme (liste ve ders dönüşüne dokunmadan).
        sobiTestButton = MapSobiTestButton(this, binding.root, binding.askQuestionButton)
        
        // View hazır olduğunda scroll listener'ı tetikle
        view.post {
            if (!isAdded || _binding == null) return@post
            // İlk açılışta liste her zaman en üstten başlasın.
            // Sadece state restore senaryosunda eski pozisyonu uygula.
            if (savedInstanceState != null && GlobalValues.scrollPosition > 0) {
                binding.lessonsRecyclerView.scrollToPosition(GlobalValues.scrollPosition)
            }
            
            // Bekleyen maraton rehberi (ChestFragment claim sonrası)
            (activity as? MainActivity)?.tryShowPendingMarathonGuideOnMap("MapFragment.onViewCreated")
        }
    }
    
    private fun setupGuidePanel() {
        // Panel kapandığında MainActivity view'larını tekrar aktif et
        binding.guidePanel.setOnPanelHideListener {
            enableMainActivityViews()
            if (mapTransparentTouchBlockActive || overlayView?.parent != null) {
                MapTouchDiagnostics.reportFromFragment(
                    this,
                    "MapFragment.guidePanel.hide",
                    "WARN_MAP_BLOCK_STILL_ON",
                    "Panel kapandı ama enableMapFragmentViews henüz çağrılmamış olabilir",
                )
            }
            // Rating artık doğrudan çağrılmıyor: ders sonrası kuyruğu dürtülüyor ve
            // sırası geldiyse rating'i o açıyor. Doğrudan çağrı rating'in üç ayrı
            // tetikleyicisinden biriydi ve diğer ekranların üstüne binebiliyordu.
            (activity as? MainActivity)?.pumpPostLessonQueue("MapFragment.guidePanelHidden")
        }
        
        // GuidePanel'in son adımına gelindiğinde recordLayout animasyonunu başlat
        // Her GuidePanel kendi animasyonunu bu callback içinde tanımlayabilir
        binding.guidePanel.setOnLastStepReachedListener {
            if (::lessonsAdapter.isInitialized) {
                // MapFragment için: recordLayout animasyonu
                val activity = requireActivity()
                val coordinatorLayout = activity.findViewById<androidx.coordinatorlayout.widget.CoordinatorLayout>(R.id.coordinator_layout)
                val bottomSheetView = coordinatorLayout?.findViewWithTag<View>(LessonPanel.TAG)
                val recordLayout = bottomSheetView?.findViewById<android.widget.LinearLayout>(R.id.recordLayout)

                recordLayout?.let { recordLayoutView ->
                    // Animasyonun daha önce gösterilip gösterilmediğini kontrol et

                        lessonsAdapter.startPulseAnimationForView(recordLayoutView, stopAnimationOnClick = false)


                    // recordLayout'a tıklandığında: animasyonu durdur + paneli kapat + RecordFragment aç
                    binding.guidePanel.setTargetViewForLastStep(recordLayoutView) {
                        // Animasyonu durdur
                        val animator = recordLayoutView.tag as? android.animation.ValueAnimator
                        animator?.cancel()
                        recordLayoutView.tag = null
                        recordLayoutView.scaleX = 1f
                        recordLayoutView.scaleY = 1f


                        // Ders panelini kapat
                        LessonPanel.dismiss(requireActivity())

                        enableMainActivityViews()
                        enableMapFragmentViews()

                        val chestIndex = MarathonGuideStore.firstMarathonLessonIndex()
                        val chestItem = GlobalLessonData.getLessonItem(chestIndex)
                        if (chestItem != null) {
                            openRecordFragmentFromMarathonGuide(chestItem)
                        }

                        // Panel kapatma işlemi setTargetViewForLastStep içinde otomatik yapılacak
                    }
                }
            }
        }
    }

    private fun setupAskQuestionButton() {
        val authManager = com.example.app.auth.AuthManager().also { it.initialize(requireContext()) }
        AskQuestionButtonBinder.bind(
            fragment = this,
            button = binding.askQuestionButton,
            isTeacher = authManager.getCurrentUserType() == com.example.app.auth.AuthManager.ROLE_TEACHER,
            onAllowedClick = {
                (activity as? MainActivity)?.startQuestionFlow(R.id.fragmentContainerID) { binding.root }
            },
            onReadyForBounce = { startAskQuestionBounceAnimation() },
            // Rehber ya da ders paneli açıkken renk dalgası oynamasın; dikkati onlardan çekmesin.
            canPlayWave = {
                val b = _binding
                val lessonPanelOpen = activity?.findViewById<View>(R.id.coordinator_layout)
                    ?.findViewWithTag<View>(LessonPanel.TAG) != null
                b != null && !b.guidePanel.isShown && !lessonPanelOpen
            },
        )
    }

    private fun startAskQuestionBounceAnimation() {
        val btn = binding.askQuestionButton
        // Denizde süzülür gibi hafif aşağı-yukarı hareket (sabit boyut)
        val translateY = ObjectAnimator.ofFloat(btn, "translationY", 0f, -20f, 0f).apply {
            duration = 1800
            repeatCount = ObjectAnimator.INFINITE
            start()
        }
        askQuestionBounceAnimators = listOf(translateY)
    }
    
    private fun showGuidePanel() {
        // Guide panel verilerini oluştur
        val guideData = listOf(
            GuidePanelData(
                emote = BunnyMascotView.Emote.TEACH_TALK,
                text = appString(R.string.ui_unite_maratonunda_hatasiz_en_hizli_cozumler)
            ),
            GuidePanelData(
                emote = BunnyMascotView.Emote.TEACH_POINT,
                text = appString(R.string.ui_unite_maratonu_panelindeki_rekor_a_tiklayara)
            )
            // Daha fazla resim/text eklenebilir
        )
        
        binding.guidePanel.setGuideData(guideData)

        // MainActivity'deki view'lar zaten disableMainActivityViews() ile devre dışı bırakıldı
        // (gecikme süresinde tıklamalar engellenmesi için onViewCreated'da çağrılıyor)

        // Düzen yukarıdan aşağı: maraton kartı → ders paneli → rehber balonu. Rehber önce ekran
        // dışında hazırlanıyor (karartma açık), kart ekranın üstüne kaydırılıyor, ders paneli
        // kartın altına açılıyor, balon panelin altına yerleştirilip ancak o zaman içeri kayıyor.
        // Eskiden balon sabit yerdeydi (üstten 150dp) ve kart ona göre kaydırılıyordu; ilk
        // maraton listenin başına yakın olduğu için kart balonun altına inemiyor, ders paneli
        // (aktivite koordinatöründe, rehberin üstünde çiziliyor) balonu örtüyordu.
        binding.guidePanel.prepareShow()

        // Panel gizlendiğinde overlay'i ve kilitleri kaldır
        binding.guidePanel.setOnPanelHideListener {
            enableMainActivityViews()
            enableMapTouchRouting()
            // Rating artık doğrudan çağrılmıyor: ders sonrası kuyruğu dürtülüyor ve
            // sırası geldiyse rating'i o açıyor. Doğrudan çağrı rating'in üç ayrı
            // tetikleyicisinden biriydi ve diğer ekranların üstüne binebiliyordu.
            (activity as? MainActivity)?.pumpPostLessonQueue("MapFragment.guidePanelHidden")
        }

        val recycler = binding.lessonsRecyclerView
        val chestIndex = MarathonGuideStore.firstMarathonLessonIndex()
        recycler.stopScroll()
        // Ofset üst dolgudan sonrası için: 0 → kart, liste en üstteyken ilk kartın durduğu yerde.
        (recycler.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(chestIndex, 0)
        recycler.doOnNextLayout {
            recycler.post {
                if (!isAdded || view == null) return@post
                val lessonItem = GlobalLessonData.getLessonItem(chestIndex)
                if (lessonItem != null && ::lessonsAdapter.isInitialized) {
                    lessonsAdapter.showLessonBottomSheet(lessonItem, chestIndex)
                }
                // Ders paneli kendi post'unda yerleşiyor; bu post ondan sonra çalışır.
                val lessonPanel = requireActivity()
                    .findViewById<ViewGroup>(R.id.coordinator_layout)
                    ?.findViewWithTag<View>(LessonPanel.TAG)
                if (lessonPanel == null) {
                    // Panel açılmadı (çevrimdışı vb.): rehber varsayılan yerinde gelsin.
                    binding.guidePanel.slideIn()
                    return@post
                }
                lessonPanel.post {
                    if (!isAdded || view == null) return@post
                    placeGuideBalloonBelow(lessonPanel, chestIndex)
                    binding.guidePanel.slideIn()
                }
            }
        }
    }

    /**
     * Rehber balonunu ders panelinin (ya da kart panelin altındaysa kartın) altına koyar.
     * Sığmazsa ekranın altına dayanır; çok kısa ekranda panelle biraz çakışabilir.
     */
    private fun placeGuideBalloonBelow(lessonPanel: View, chestIndex: Int) {
        val guide = binding.guidePanel
        val parent = guide.parent as? View ?: return
        val density = resources.displayMetrics.density
        val gap = 12f * density
        val edge = 12f * density
        val parentY = IntArray(2).also { parent.getLocationInWindow(it) }[1]
        val panelRootY = IntArray(2).also { lessonPanel.getLocationInWindow(it) }[1]
        val panelCard = lessonPanel.findViewById<View>(R.id.lessonPanelCard)
        // Konum ölçeklemeden (açılış animasyonu 0.92'den büyütüyor) etkilenmesin diye y + yükseklik.
        var bottom = if (panelCard != null && panelCard.height > 0) {
            panelRootY + panelCard.y + panelCard.height
        } else {
            0f
        }
        binding.lessonsRecyclerView.layoutManager?.findViewByPosition(chestIndex)?.let { item ->
            val card = item.findViewById<View>(R.id.lessonCard) ?: item
            val cardY = IntArray(2).also { card.getLocationInWindow(it) }[1]
            bottom = maxOf(bottom, (cardY + card.height).toFloat())
        }
        if (bottom <= 0f) return
        val balloonH = guide.balloonHeight()
        val maxTop = parent.height - edge - balloonH
        val top = (bottom - parentY + gap).coerceAtMost(maxTop)
        guide.placeBalloonTop(top)
    }

    // Konum parametresi kaldırıldı: tahta anahtarı artık [item]'ın kalıcı kimliği.
    private fun openRecordFragmentFromMarathonGuide(item: LessonItem) {
        if (!isAdded) return
        val act = requireActivity()
        val openRecord = {
            act.findViewById<View>(R.id.abacusFragmentContainer).visibility = View.VISIBLE
            act.supportFragmentManager.beginTransaction()
                .setCustomAnimations(
                    R.anim.queue_screen_in,
                    R.anim.queue_screen_out,
                    // popEnter/popExit: LessonAdapter'daki aynı açılış yolunda olduğu gibi,
                    // geri tuşu/X ile kapanışta da kayarak kapansın.
                    R.anim.queue_screen_in,
                    R.anim.queue_screen_out,
                )
                .replace(
                    R.id.abacusFragmentContainer,
                    RecordFragment.newInstance(globalPartId, item.stableId, item.title),
                )
                .addToBackStack(null)
                .commitAllowingStateLoss()
        }
        (act as? MainActivity)?.runAbacusOverlayTransaction("marathonGuide.record") { openRecord() }
            ?: openRecord()
    }

    private var marathonGuidePresentationScheduled = false

    /** [MarathonGuideStore] pending bayrağı set edildiyse ve harita üstü temizse rehber panelini aç. */
    fun maybeShowPendingMarathonGuide(caller: String) {
        if (!isAdded || view == null) {
            Log.d(
                MarathonGuideStore.LOG_TAG,
                "show SKIP | caller=$caller reason=fragment_not_ready isAdded=$isAdded viewNull=${view == null}",
            )
            return
        }
        val ctx = context ?: run {
            Log.d(MarathonGuideStore.LOG_TAG, "show SKIP | caller=$caller reason=context_null")
            return
        }
        MarathonGuideStore.logPrefsSnapshot(ctx, "maybeShow:$caller")
        if (!MarathonGuideStore.isPending(ctx)) {
            Log.d(MarathonGuideStore.LOG_TAG, "show SKIP | caller=$caller reason=not_pending")
            return
        }

        val main = activity as? MainActivity ?: run {
            Log.d(MarathonGuideStore.LOG_TAG, "show SKIP | caller=$caller reason=activity_not_main")
            return
        }
        val blockReason = main.marathonGuideMapBlockReason()
        if (blockReason != null) {
            Log.d(
                MarathonGuideStore.LOG_TAG,
                "show SKIP | caller=$caller reason=map_blocked block=$blockReason",
            )
            return
        }
        if (marathonGuidePresentationScheduled) {
            Log.d(
                MarathonGuideStore.LOG_TAG,
                "show SKIP | caller=$caller reason=presentation_already_scheduled",
            )
            return
        }

        marathonGuidePresentationScheduled = true
        Log.i(MarathonGuideStore.LOG_TAG, "show SCHEDULED | caller=$caller")
        disableMainActivityViews()
        disableMapFragmentViews()
        // Önceden burada 1000ms sabit bir bekleme vardı; asıl amacı reklam/rozet gibi başka
        // overlay'lerle çakışmayı önlemekti ama marathonGuideMapBlockReason() reklam kontrolünü
        // (adCheckForBadgeInProgress) hesaba katmıyordu. O kontrol artık eklendi (bkz.
        // MainActivity.marathonGuideMapBlockReason) ve reklam akışı bittiğinde zaten kendi retry'ını
        // (notifyVisibleAfterOverlayDismiss → maybeShowPendingMarathonGuide) tetikliyor; bu yüzden
        // burada yapay bir süre beklemeye gerek kalmadı.
        view?.post {
            marathonGuidePresentationScheduled = false
            if (!isAdded || view == null) {
                Log.w(
                    MarathonGuideStore.LOG_TAG,
                    "show ABORT | caller=$caller reason=fragment_gone_after_delay",
                )
                return@post
            }
            if (!MarathonGuideStore.isPending(ctx)) {
                Log.w(
                    MarathonGuideStore.LOG_TAG,
                    "show ABORT | caller=$caller reason=pending_cleared_during_delay",
                )
                return@post
            }
            val blockAfterDelay = main.marathonGuideMapBlockReason()
            if (blockAfterDelay != null) {
                Log.w(
                    MarathonGuideStore.LOG_TAG,
                    "show ABORT | caller=$caller reason=map_blocked_after_delay block=$blockAfterDelay",
                )
                return@post
            }
            LessonProgressDiag.logItem(
                "MapFragment.maybeShowGuide",
                globalPartId,
                MarathonGuideStore.firstMarathonLessonIndex(),
                GlobalLessonData.getLessonItem(MarathonGuideStore.firstMarathonLessonIndex()),
                "showNOW",
            )
            Log.i(MarathonGuideStore.LOG_TAG, "show NOW | caller=$caller → showGuidePanel()")
            showGuidePanel()
            MarathonGuideStore.markShown(ctx)
        }
    }
    
    /**
     * Chrome kilidini bu fragment aldıysa ve henüz bırakmadıysa true.
     *
     * [disableMainActivityViews] aynı bekleyen overlay için birden fazla yerden çağrılıyor
     * ([lockTouchForPendingOverlay] + [notifyVisibleAfterOverlayDismiss] EAGER LOCK +
     * [maybeShowPendingMarathonGuide]). Eskiden her çağrı ayrı bir acquire'dı ve sayaç 2'ye
     * çıkıyordu; tek bir [enableMainActivityViews] sayacı 1'de bırakıyor, harita açılırken alt
     * bar ve para paneli kilitli kalıyordu. Bayrak sayesinde fragment kilidi en fazla bir kez
     * tutuyor ve yalnızca kendi aldığını bırakıyor.
     */
    private var mainActivityViewsLocked = false

    private fun disableMainActivityViews() {
        val activity = requireActivity()
        android.util.Log.d("GuideDebug", "disableMainActivityViews called, locking ChromeBlocker. current depth: ${MainActivityChromeBlocker.currentLockDepth()} alreadyLocked=$mainActivityViewsLocked")
        // Sayaç 0 ise bayrak bayat: ensureUnlockedForMapReturn sayacı zorla sıfırlamış, bizim
        // acquire'ımız da onunla gitmiş. O durumda atlamak chrome'u kilitsiz bırakırdı.
        val alreadyHeld = mainActivityViewsLocked && MainActivityChromeBlocker.currentLockDepth() > 0
        if (!alreadyHeld) {
            mainActivityViewsLocked = true
            MainActivityChromeBlocker.acquire(activity)
        }

        // Currency panel (üstteki panel)
        activity.findViewById<View>(R.id.currencyPanel)?.apply {
            isClickable = false
            isFocusable = false
            setOnTouchListener { _, _ -> true } // Touch event'leri consume et
        }
        
        // Enerji text
        activity.findViewById<View>(R.id.energyText)?.apply {
            isClickable = false
            isFocusable = false
            setOnTouchListener { _, _ -> true } // Touch event'leri consume et
            setOnClickListener(null) // Click listener'ı kaldır
        }
        
        // Enerji icon
        activity.findViewById<View>(R.id.energyIcon)?.apply {
            isClickable = false
            isFocusable = false
            setOnTouchListener { _, _ -> true } // Touch event'leri consume et
            setOnClickListener(null) // Click listener'ı kaldır
        }
        
        // Lesson part back button
        activity.findViewById<View>(R.id.lessonPartBackButton)?.apply {
            isEnabled = false
            setOnTouchListener { _, _ -> true }
        }
        
        android.util.Log.d("MapFragment", "MainActivity views disabled")
    }
    
    private var overlayView: View? = null
    /** [disableMapFragmentViews] aktifken true — MapTouchDbg teşhisi. */
    private var mapTransparentTouchBlockActive = false

    data class MapTouchState(
        val transparentOverlayAttached: Boolean,
        val recyclerConsumingTouch: Boolean,
        val touchRoutingEnabled: Boolean,
    )

    fun currentMapTouchState(): MapTouchState? {
        if (!isAdded || view == null) return null
        val overlayAttached = overlayView != null && overlayView?.parent != null
        return MapTouchState(
            transparentOverlayAttached = overlayAttached,
            recyclerConsumingTouch = mapTransparentTouchBlockActive,
            touchRoutingEnabled = !mapTransparentTouchBlockActive,
        )
    }

    private fun disableMapFragmentViews() {
        if (mapTransparentTouchBlockActive) return // Zaten aktifse tekrar ekleme yapma
        mapTransparentTouchBlockActive = true
        guidePanelBackCallback.isEnabled = true
        MapTouchDiagnostics.reportFromFragment(
            this,
            "MapFragment.disableMapFragmentViews",
            "GUIDE_BLOCK_ON",
            "Cup/guide panel — şeffaf overlay ekleniyor",
        )
        // RecyclerView'ı devre dışı bırak (kaydırmayı engelle)
        binding.lessonsRecyclerView.apply {
            isClickable = false
            isFocusable = false
            setOnTouchListener { _, _ -> true } // Touch event'leri consume et
        }
        
        // Overlay view oluştur ve ekle (tüm touch event'leri consume edecek)
        overlayView = View(requireContext()).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            elevation = 100f
            translationZ = 100f
            setOnTouchListener { _, _ -> true } // Tüm touch event'leri consume et
        }
        // Overlay'i root view'a ekle
        (binding.root as? ViewGroup)?.addView(overlayView)
    }
    
    private fun enableMapFragmentViews() {
        android.util.Log.d("GuideDebug", "enableMapFragmentViews called. current depth: ${MainActivityChromeBlocker.currentLockDepth()}")
        val hadBlock = mapTransparentTouchBlockActive || (overlayView?.parent != null)
        mapTransparentTouchBlockActive = false
        guidePanelBackCallback.isEnabled = false
        // Chrome kilidi burada BIRAKILMIYOR: disableMapFragmentViews hiç acquire etmiyor.
        // Eskiden release buradaydı ve enableMainActivityViews de bu fonksiyonu çağırdığı için
        // forceEnableMapTouchRouting iki kez release ediyordu — çift acquire'ı tesadüfen telafi
        // eden, ama başka bir fragment'ın kilidini de düşürebilen bir çapraz eşleşme.
        if (hadBlock) {
            MapTouchDiagnostics.reportFromFragment(
                this,
                "MapFragment.enableMapFragmentViews",
                "MAP_BLOCK_OFF",
                "Şeffaf map overlay / RV touch block kaldırıldı",
            )
        }
        // RecyclerView'ı tekrar aktif et
        binding.lessonsRecyclerView.apply {
            isClickable = true
            isFocusable = true
            setOnTouchListener(null) // Touch listener'ı kaldır
        }
        
        // Overlay'i kaldır
        overlayView?.let { overlay ->
            (binding.root as? ViewGroup)?.removeView(overlay)
            overlayView = null
        }
    }
    
    private fun enableMainActivityViews() {
        val activity = requireActivity()
        
        // Currency panel (üstteki panel)
        activity.findViewById<View>(R.id.currencyPanel)?.apply {
            isClickable = true
            isFocusable = true
            setOnTouchListener(null) // Touch listener'ı kaldır
        }
        
        // Enerji text
        activity.findViewById<View>(R.id.energyText)?.apply {
            isClickable = true
            isFocusable = true
            setOnTouchListener(null) // Touch listener'ı kaldır
        }
        
        // Enerji icon
        activity.findViewById<View>(R.id.energyIcon)?.apply {
            isClickable = true
            isFocusable = true
            setOnTouchListener(null) // Touch listener'ı kaldır
        }
        
        // Lesson part back button
        activity.findViewById<View>(R.id.lessonPartBackButton)?.apply {
            isEnabled = true
            setOnTouchListener(null)
        }
        
        // Bottom navigation
        activity.findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNavigationID)?.apply {
            isClickable = true
            isFocusable = true
            isEnabled = true // Tekrar aktif et
            setOnTouchListener(null) // Touch listener'ı kaldır
            // Menu item'lerini tekrar aktif et
            menu.setGroupEnabled(0, true)
        }
        
        // MainActivity'deki click listener'ları yeniden set et
        if (activity is MainActivity) {
            activity.setupClickListeners()
        }
        
        // disableMainActivityViews'in aldığı kilidin karşılığı. Bayrak yoksa release yok:
        // sayaçta duran kilit başka bir fragment'ın (ChestFragment, LessonResult vb.) ve onu
        // kendi onDestroyView'ı bırakacak.
        if (mainActivityViewsLocked) {
            mainActivityViewsLocked = false
            android.util.Log.d("GuideDebug", "enableMainActivityViews releasing ChromeBlocker. current depth: ${MainActivityChromeBlocker.currentLockDepth()}")
            MainActivityChromeBlocker.release(activity)
        }

        // MapFragment view'larını da tekrar aktif et
        enableMapFragmentViews()

        android.util.Log.d("MapFragment", "MainActivity views enabled")
    }

    override fun onPause() {
        super.onPause()
        // Scroll pozisyonunu GlobalValues'a kaydet (view/layoutManager henüz hazır olmayabilir)
        if (!isAdded) return
        try {
            val lm = binding.lessonsRecyclerView?.layoutManager as? LinearLayoutManager
            if (lm != null) {
                GlobalValues.scrollPosition = lm.findFirstVisibleItemPosition()
            }
        } catch (_: Exception) {
            // binding veya RecyclerView erişilemezse atla
        }
    }

    override fun onDestroyView() {
        if (mapTransparentTouchBlockActive || overlayView?.parent != null) {
            MapTouchDiagnostics.reportFromFragment(
                this,
                "MapFragment.onDestroyView",
                "WARN_TOUCH_BLOCK_LEAK",
                "View yok edilirken şeffaf overlay / RV block hâlâ aktifti",
            )
        }
        askQuestionBounceAnimators?.forEach { it.cancel() }
        askQuestionBounceAnimators = null
        sobiTestButton?.release()
        sobiTestButton = null
        view?.removeCallbacks(lessonProgressConsumeRetry)
        super.onDestroyView()
        // Verileri kaydet
        GlobalLessonData.saveToPreferences(requireContext())
        // View hiyerarşisini bırak (fragment geri yığınında beklerken bellekte kalıyordu).
        _binding = null
    }

    private fun setupRecyclerView() {
        lessonsAdapter = LessonAdapter(
            context = requireContext(),
            items = GlobalLessonData.lessonItems.toMutableList()
        )

        // LessonManager'a adapter'ı set et
        LessonManager.setAdapter(lessonsAdapter)

        // RecyclerView'ı ayarla
        binding.lessonsRecyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            // Dersler alt alta kartlar (item_lesson_card); eski sağa-sola kaydırmalı yol
            // (DynamicOffsetDecoration, LessonItem.offset) kaldırıldı. offset verisi duruyor, kullanılmıyor.

            // Adapter'ı bağla
            adapter = lessonsAdapter

            // Sabit bölüm başlığı kaldırıldı; listenin üst boşluğu düzenden (paddingTop).

            // Genişlik ilk kez >0 olduğunda decoration’ları yeniden ölç (post bazen erken kalabiliyor)
            addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                private var applied = false
                override fun onLayoutChange(
                    v: View, l: Int, t: Int, r: Int, b: Int,
                    oldL: Int, oldT: Int, oldR: Int, oldB: Int
                ) {
                    if (applied || v.width <= 0 || v.height <= 0) return
                    applied = true
                    removeOnLayoutChangeListener(this)
                    invalidateItemDecorations()
                }
            })

            // İlk açılışta (restore yoksa) liste en baştan başlasın.
            post {
                invalidateItemDecorations()
                if (GlobalValues.scrollPosition <= 0) {
                    (layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0)
                }
            }
        }
    }

    private fun changeAdapterList(){
        //GlobalLessonData.initialize(requireContext(),globalPartId)
        lessonsAdapter.updateItems(GlobalLessonData.lessonItems)
        // Part 1'in 6. dersi yeni bittiyse Sobi testi düğmesi ders dönüşünde hemen açılsın.
        sobiTestButton?.refresh(nudge = false)

    }
    
    fun refreshRacePanel() {
        // Race panel açıksa yenile
        lessonsAdapter.refreshRacePanelIfOpen()
    }

    /** Recycler + MainActivity dokunma yönlendirmesini sıfırla (overlay / guide panel sonrası). */
    fun enableMapTouchRouting() {
        if (!isAdded || view == null) return

        // Rehber henüz gösterilmedi ama gösterilecek (isPending) — kilidi burada açıp
        // 1.2-2.8 sn'lik retry penceresinde haritayı tıklanabilir bırakmayalım. Rozet
        // Firestore kontrolü sürüyorsa da aynı sebeple kilit açılmasın (bkz.
        // ChestFragment/ChestResult — GlobalValues.pendingBadgeFirestoreOperation).
        // AskQuestionOpen promosu da aynı sebeple bekliyor olabilir (reklam kontrolü + haritanın
        // temizlenmesi); promo ekrana gelene kadar kilit açılmamalı.
        // Kuyrukta bekleyen ekran varken kilit açılmamalı: kullanıcı rozet/yeni seri/rating
        // ekranlarının ARKASINDAKİ haritaya dokunup başka bir derse girebiliyordu. Kuyruk
        // boşaldığında kilidi kendisi bırakıyor (bkz. MainActivity.runPostLessonQueue).
        if (marathonGuidePresentationScheduled || binding.guidePanel.visibility == View.VISIBLE ||
            MarathonGuideStore.isPending(requireContext()) || GlobalValues.pendingBadgeFirestoreOperation ||
            (activity as? MainActivity)?.isAskQuestionPromoPending() == true ||
            (activity as? MainActivity)?.hasPostLessonQueueWork() == true
        ) {
            android.util.Log.d("GuideDebug", "enableMapTouchRouting SKIP because guide panel is scheduled, visible, pending, badge check in flight or ask-question promo pending")
            return
        }

        forceEnableMapTouchRouting()
    }

    /**
     * Ders sonrası kuyruğunun aldığı kilidi bırakır.
     *
     * Guard'ları BİLEREK atlıyor: bu çağrı kuyruğun kendi `acquire`'ıyla birebir
     * eşleşiyor ve [MainActivityChromeBlocker] sayıcılı — başka bir fragment kilidi hâlâ
     * istiyorsa kendi acquire'ı duruyor, bizimki düşünce sayacı sıfıra inmiyor.
     * (Harita içindeki çağrılar tek kilidi paylaşıyor, bkz. [mainActivityViewsLocked].)
     *
     * Guard'lı [enableMapTouchRouting] burada kullanılamıyor: bırakmayı reddettiğinde
     * kuyruğun borcu ödenmemiş kalıyor ve harita kalıcı olarak kilitli kalabiliyor.
     *
     * ## Tek istisna: rehber paneli ekrandayken
     * Kuyruk, maraton rehberini gösterdiği an işini bitmiş sayıyor (bekleyen iş kalmadı) ve
     * bir sonraki turunda kilidini bırakıyor — rehber ise daha yeni açılmış oluyor. Harita
     * içindeki kilit tek ve paylaşılan bir kilit ([mainActivityViewsLocked]); yukarıdaki
     * "başkasının acquire'ı duruyor" varsayımı fragment'lar arasında doğru, haritanın kendi
     * içinde değil. Burada bırakılınca rehberin arkasındaki harita, alt çubuk ve para
     * paneli tıklanabilir kalıyordu (cihazda görüldü: rehber açıldıktan 84 ms sonra kilit
     * bırakıldı, kullanıcı alt çubuktan başka sekmeye geçebildi).
     *
     * Bu durumda kilit rehbere DEVREDİLİYOR. Borç ödenmemiş kalmıyor: panel kapanırken
     * kendi dinleyicisi ([showGuidePanel]) kilidi koşulsuz bırakıyor. Yukarıdaki sakınca
     * (bırakmayı reddedip bir daha kimsenin bırakmaması) bu yüzden burada yok.
     *
     * Kuyruğun dışından çağırmayın.
     */
    fun releasePostLessonQueueTouchLock() {
        if (isAdded && view != null && binding.guidePanel.visibility == View.VISIBLE) {
            android.util.Log.d("GuideDebug", "releasePostLessonQueueTouchLock SKIP: rehber paneli acik, kilit rehbere devredildi")
            return
        }
        forceEnableMapTouchRouting()
    }

    /** Guard'ları atlayıp kilidi doğrudan kaldırır; yalnızca kuyruk pes ettiğinde. */
    private fun forceEnableMapTouchRouting() {
        if (!isAdded || view == null) return
        enableMapFragmentViews()
        enableMainActivityViews()
        (activity as? MainActivity)?.logMapTouchDiag(
            "MapFragment.enableMapTouchRouting",
            "ENABLE_MAP_TOUCH",
            "Recycler + MainActivity listener'lar sıfırlandı",
        )
    }

    /**
     * Rozet/rehber gösterileceği kesinleşmiş ama içerik henüz hazır değilken (reklam kontrolü,
     * ağ isteği vb. asenkron gecikme) haritayı erkenden kilitler — açılışta 2-3 sn'lik
     * tıklanabilir pencere kalmasın diye. [enableMapTouchRouting] içerik gösterildiğinde veya
     * gösterilmeyeceği netleştiğinde kilidi kaldırır.
     */
    fun lockTouchForPendingOverlay() {
        if (!isAdded || view == null) return
        disableMainActivityViews()
        disableMapFragmentViews()
    }

    /** Ders overlay (Abacus quit, ChestResult vb.) kapandıktan sonra liste ve dokunuşları yenile. */
    fun notifyVisibleAfterOverlayDismiss() {
        if (!isAdded || view == null) return
        
        // EAGER LOCK: Eğer rehber ya da AskQuestionOpen promosu açılacaksa haritanın
        // animasyonunu/rötarını beklemeden kalkanı hemen aç!
        if (MarathonGuideStore.isPending(requireContext()) ||
            (activity as? MainActivity)?.isAskQuestionPromoPending() == true
        ) {
            disableMainActivityViews()
            disableMapFragmentViews()
        }
        
        val chestIdx = MarathonGuideStore.firstMarathonLessonIndex()
        val claimMapIdx = GlobalValues.mapFragmentStepIndex
        LessonProgressDiag.logClaimVsMapAtNotify(
            "MapFragment.notifyVisibleAfterOverlayDismiss",
            globalPartId,
            claimMapIdx,
            LessonManager.getLessonItem(claimMapIdx),
        )
        LessonProgressDiag.logListChestFinishSummary(
            "MapFragment.notifyVisibleAfterOverlayDismiss",
            globalPartId,
            GlobalLessonData.lessonItems,
        )
        LessonProgressDiag.logItem(
            "MapFragment.notifyVisibleAfterOverlayDismiss",
            globalPartId,
            chestIdx,
            GlobalLessonData.getLessonItem(chestIdx),
            "marathonCard",
        )
        LessonProgressDiag.logItem(
            "MapFragment.notifyVisibleAfterOverlayDismiss",
            globalPartId,
            claimMapIdx,
            GlobalLessonData.getLessonItem(claimMapIdx),
            "claimedMapIdx",
        )
        (activity as? MainActivity)?.logMapTouchDiag(
            "MapFragment.notifyVisibleAfterOverlayDismiss",
            "NOTIFY_VISIBLE_ENTER",
        )
        (activity as? MainActivity)?.restoreMapUiAfterLessonOverlayDismiss()
        // Eskiden burada koşulsuz true yapılıyordu: zemin/rozet haritayı kapatırken
        // animasyon onların altında oynayıp bitiyordu. Karar artık tek yerde.
        tryConsumePendingLessonProgress("notifyVisibleAfterOverlayDismiss")
        enableMapTouchRouting()
        (activity as? MainActivity)?.logMapTouchDiag(
            "MapFragment.notifyVisibleAfterOverlayDismiss",
            "NOTIFY_VISIBLE_DONE",
        )
        binding.lessonsRecyclerView.visibility = View.VISIBLE
        if (::lessonsAdapter.isInitialized) {
            lessonsAdapter.updateItems(GlobalLessonData.lessonItems)
        }
        binding.lessonsRecyclerView.invalidate()
        // Rehber doğrudan değil kuyruktan açılıyor: harita görünür olduğunda rozet ya
        // da yeni seri ekranı henüz sırasını beklemiyor olabilir ve rehber onların
        // önüne geçerdi. Kuyruk sırayı biliyor.
        (activity as? MainActivity)?.pumpPostLessonQueue("MapFragment.notifyVisibleAfterOverlayDismiss")
        scheduleMarathonGuideRetriesAfterMapVisible()
    }

    /** Son loglanan engel; aynı satır 250 ms'de bir tekrarlanmasın diye. */
    private var lastLessonProgressBlockReason: String? = null

    private val lessonProgressConsumeRetry = Runnable {
        tryConsumePendingLessonProgress("retry")
    }

    /**
     * Bekleyen kart ilerleme animasyonlarını, harita kullanıcının gözü önündeyse oynatır.
     *
     * Değilse (zemin, rozet, yeni seri, rating, tanıtım…) kartlar ESKİ değerde bekler ve
     * 250 ms'de bir yeniden denenir. Hangi ekranın ne zaman kapandığını tek tek dinlemek
     * yerine yoklama seçildi: kuyruğa yarın eklenecek bir ekran kapanışta haber vermeyi
     * unutsa bile animasyon kaybolmuyor. Yoklama yalnızca bekleyen animasyon VARKEN ve
     * activity önde iken dönüyor; reklam gibi activity'nin arkaya düştüğü durumlarda
     * duruyor, [onResume] yeniden başlatıyor.
     */
    fun tryConsumePendingLessonProgress(caller: String) {
        val v = view ?: return
        if (!isAdded) return
        v.removeCallbacks(lessonProgressConsumeRetry)
        if (GlobalValues.pendingLessonProgressAnimations.isEmpty()) {
            lastLessonProgressBlockReason = null
            return
        }
        val act = activity as? MainActivity ?: return
        val block = act.lessonProgressAnimationBlockReason()
        if (block != null) {
            GlobalValues.canConsumePendingLessonProgressAnimations = false
            if (block != lastLessonProgressBlockReason) {
                lastLessonProgressBlockReason = block
                LessonProgressDiag.log(
                    "MapFragment.tryConsumeProgress",
                    "BEKLIYOR caller=$caller block=$block pending=${GlobalValues.pendingLessonProgressAnimations.keys}",
                )
            }
            if (block != "not_resumed") {
                v.postDelayed(lessonProgressConsumeRetry, LESSON_PROGRESS_RETRY_MS)
            }
            return
        }
        LessonProgressDiag.log(
            "MapFragment.tryConsumeProgress",
            "OYNAT caller=$caller oncekiEngel=$lastLessonProgressBlockReason " +
                "pending=${GlobalValues.pendingLessonProgressAnimations.keys}",
        )
        lastLessonProgressBlockReason = null
        GlobalValues.canConsumePendingLessonProgressAnimations = true
        if (::lessonsAdapter.isInitialized) {
            lessonsAdapter.updateItems(GlobalLessonData.lessonItems)
        }
    }

    /** Sezon kapısı / overlay gecikmesinden sonra bekleyen maraton rehberini tekrar dene. */
    private fun scheduleMarathonGuideRetriesAfterMapVisible() {
        val ctx = context ?: return
        if (!MarathonGuideStore.isPending(ctx)) return
        val delaysMs = longArrayOf(1_200L, 2_800L)
        delaysMs.forEach { delay ->
            view?.postDelayed({
                if (!isAdded || view == null) return@postDelayed
                if (!MarathonGuideStore.isPending(requireContext())) return@postDelayed
                LessonProgressDiag.log(
                    "MapFragment.guideRetry",
                    "delay=${delay}ms pending still true → maybeShow",
                )
                (activity as? MainActivity)
                    ?.pumpPostLessonQueue("MapFragment.guideRetry@${delay}ms")
            }, delay)
        }
        // Eskiden burada 3.2 saniye sonra kilidi ZORLA açan bir güvenlik ağı vardı.
        // Kaldırıldı: kuyruk üç ekran gösteriyorsa bu süre normal olarak aşılıyor ve kilit
        // ekranların ARKASINDAKİ haritayı tıklanabilir bırakıyordu. Aynı işi artık kuyruğun
        // bekçisi yapıyor: süreye değil "bekleyen iş kaldı mı" sorusuna bakıyor ve pes
        // ederken kilidi açıyor (bkz. MainActivity.schedulePostLessonQueueWatchdog).
    }

    override fun onResume() {
        super.onResume()
        sobiTestButton?.refresh()
        // ensureUnlockedForMapReturn sayacı zorla 0'a çektiyse bizim acquire'ımız da gitti;
        // bayrak true kalırsa sonraki enableMainActivityViews başkasının kilidini bırakır.
        if (MainActivityChromeBlocker.currentLockDepth() == 0) {
            mainActivityViewsLocked = false
        }
        // İlerleme animasyonu burada TÜKETİLMİYOR: Fragment.onResume sırasında activity
        // henüz RESUMED değil, reklamdan dönüşte de zemin hâlâ haritanın üstünde olabiliyor.
        // Karar aşağıdaki post'ta veriliyor; o ana kadar kartlar eski değerde bekliyor.
        if (::lessonsAdapter.isInitialized) {
            lessonsAdapter.updateItems(GlobalLessonData.lessonItems)
        }
        view?.post {
            if (!isAdded || _binding == null) return@post
            tryConsumePendingLessonProgress("onResume")
            val act = activity as? MainActivity ?: return@post
            act.logChromeBlockerDiagnostic("MapFragment.onResume")
            val shouldReconcile = act.shouldReconcileAbacusOverlayOnMapResume()
            Log.d(
                MainActivity.FIRST_TUTORIAL_LOG_TAG,
                "MapFragment.onResume | shouldReconcile=$shouldReconcile",
            )
            if (shouldReconcile) {
                act.logMapTouchDiag(
                    "MapFragment.onResume",
                    "PATH_RECONCILE",
                    "shouldReconcile=true",
                )
                act.reconcileAbacusOverlayWhenMapIsBase()
            } else {
                act.logMapTouchDiag(
                    "MapFragment.onResume",
                    "PATH_SANITIZE",
                    "shouldReconcile=false",
                )
                act.sanitizeMapTouchSurface("MapFragment.onResume")
            }
            act.requestSeasonLeaderboardRewardGateIfPending()
            act.tryShowPendingMarathonGuideOnMap("MapFragment.onResume")
            act.logMapTouchDiag("MapFragment.onResume", "ON_RESUME_POST_DONE")
            act.logTouchDiag("MapFragment.onResume.post")
        }
    }
}