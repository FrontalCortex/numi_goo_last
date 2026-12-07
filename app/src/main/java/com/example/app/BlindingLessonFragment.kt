package com.example.app

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AccelerateInterpolator
import android.view.animation.Animation
import android.view.animation.AnimationUtils
import android.view.animation.BounceInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.airbnb.lottie.LottieAnimationView
import com.example.app.GlobalLessonData.globalPartId
import com.example.app.GlobalValues.lessonStep
import com.example.app.GlobalValues.mapFragmentStepIndex
import com.example.app.MapFragment.Companion.getLessonOperationsBlinding
import com.example.app.abacus.AbacusBeadController
import com.example.app.abacus.AbacusSettingsPanel
import com.example.app.abacus.LessonRulesPanel
import com.example.app.abacus.LessonSideButtons
import com.example.app.auth.AuthManager
import com.example.app.databinding.FragmentBlindingLessonBinding
import com.example.app.model.LessonItem
import com.example.app.model.RulesFragment
import androidx.core.view.isInvisible
import androidx.core.content.ContextCompat
import com.example.app.mastery.MasteryDialogs
import com.example.app.mastery.MasteryHud
import com.example.app.mastery.MasteryProgressRepository
import com.example.app.mastery.MasteryResultPanel
import com.example.app.mastery.MasterySequenceGenerator
import com.example.app.mastery.MasteryRoundSession
import com.example.app.mastery.MasteryUnit

class BlindingLessonFragment : Fragment() {
    companion object {
        /** Flaş dizisi değer kaydının sınırı (uzun dizide bile yeter; sunucuya gitmiyor). */
        private const val FLASH_LOG_MAX = 1500
        private const val ARG_DAILY_MODE = "daily_mode"
        private const val ARG_DAILY_PERIOD_KEY = "daily_period_key"
        private const val ARG_DAILY_SLOT_INDEX = "daily_slot_index"
        private const val ARG_DAILY_INTERVAL_MS = "daily_interval_ms"
        private const val ARG_DAILY_PART_ID = "daily_part_id"
        private const val ARG_DAILY_TITLE_UNIT = "daily_title_unit"
        private const val ARG_DAILY_ITEM_INDEX = "daily_item_index"
        private const val PRACTICE_TOUCH_BLOCKER_TAG = "practice_touch_blocker"
        private const val ARG_MASTERY_UNIT = "mastery_unit"
        private const val ARG_MASTERY_LEVEL = "mastery_level"
        private const val ARG_MASTERY_SOURCE = "mastery_source"

        /** Ustalık döngüsünün bir turu: [operations] sırayla gösterilecek sayı dizileri. */
        fun newMasteryInstance(operations: List<Any>, unitId: String, level: Int, source: String): BlindingLessonFragment {
            return BlindingLessonFragment().apply {
                arguments = Bundle().apply {
                    putSerializable("operations", ArrayList(operations))
                    putString(ARG_MASTERY_UNIT, unitId)
                    putInt(ARG_MASTERY_LEVEL, level)
                    putString(ARG_MASTERY_SOURCE, source)
                }
            }
        }

        fun newDailyQuestionInstance(
            operations: List<Any>,
            periodKey: String,
            slotIndex: Int,
            displayIntervalMs: Long?,
            partId: Int,
            titleUnit: String = "",
            itemIndex: Int = -1,
        ): BlindingLessonFragment {
            return BlindingLessonFragment().apply {
                arguments = Bundle().apply {
                    putBoolean(ARG_DAILY_MODE, true)
                    putSerializable("operations", ArrayList(operations))
                    putString(ARG_DAILY_PERIOD_KEY, periodKey)
                    putInt(ARG_DAILY_SLOT_INDEX, slotIndex)
                    putInt(ARG_DAILY_PART_ID, partId)
                    putString(ARG_DAILY_TITLE_UNIT, titleUnit)
                    putInt(ARG_DAILY_ITEM_INDEX, itemIndex)
                    displayIntervalMs?.let { putLong(ARG_DAILY_INTERVAL_MS, it) }
                }
            }
        }
    }
    private lateinit var abacusController: AbacusBeadController
    private var abacusMetricsInitialized = false
    private var originalTargetElevation: Float = 0f

    private var mediaPlayer: MediaPlayer? = null
    private var learningSessionStartMs: Long? = null
    /** lessonSuccessRate telemetrisi için: bu soru ekranına giriş anı ve en az bir cevap verilip verilmediği. */
    private var questionSessionStartMs: Long = 0L
    private var hasSubmittedAnyAnswer: Boolean = false
    private var operations: List<Any> = emptyList()
    private lateinit var numberText: TextView
    private var currentIndex = 0
    private var answerNumber = 0
    private var lastClickTime = 0L
    private var isResultPanelAnimating = false
    private var controlNumber = 0
    private var correctAnswer = 0
    private var totalQuestions = 0
    private lateinit var firstNumberText: TextView
    private lateinit var firstNumberText2: TextView
    private lateinit var operatorText: TextView
    private lateinit var secondNumberText: TextView
    private lateinit var correctAnswerText: TextView
    private lateinit var correctAnswerLabel: TextView
    private lateinit var controlButton: Button
    private lateinit var incorrectPanel: View
    // Sonuç panellerini gezinme çubuğunun arkasına kadar uzatır (ekranın en altından kayarak gelsin)
    private var navBarPanelExtension: NavBarPanelExtension? = null
    private lateinit var correctPanel: View
    private lateinit var lottieView: LottieAnimationView

    private lateinit var fabHint: LottieAnimationView
    private lateinit var tvHint: TextView
    private var isHintVisible = false
    private lateinit var fabHintTouchArea: View
    private lateinit var lessonItem : LessonItem
    private lateinit var rulesBookButton: ImageView
    private lateinit var rulesPanelButton: ImageView

    private lateinit var rulesPanel: LessonRulesPanel

    // Ustalıkta seçici, ünitenin maratonunda varsa (p3–p6: [MasteryRulesTable.usesPicker]).
    private fun usesRulesTablePicker(): Boolean = mastery?.let { com.example.app.mastery.MasteryRulesTable.usesPicker(it.unit) }
        ?: (globalPartId in 4..9 || isDailyQuestionMode)

    /** Kural kitabının bölümü: ustalıkta ünitenin bölümü (maratonuyla aynı içerik), yoksa haritanınki. */
    private val rulesPartId: Int get() = mastery?.unit?.partId ?: globalPartId
    private var resultDialog: Dialog? = null

    private var seconds = 0
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var runnable: Runnable
    private lateinit var timerTextView: TextView
    private var isTimerStarted = false
    private var _binding: FragmentBlindingLessonBinding? = null
    private val binding get() = _binding!!
    private var currentTime: String = "0:00"
    private var isDailyQuestionMode = false
    /** Bir yarış için tek sonuç kaydedilir; bkz. [logCupRaceResultOnce]. */
    private var cupResultLogged = false
    /** Kartın üstünde görünen ünite adı; ankette hangi soruya cevap verildiğini bu söyler. */
    private var dailyQuestionTitleUnit: String = ""
    /** Kaynağın ders listesindeki sırası; [dailyQuestionPartId] ile birlikte kalıcı kimliği verir. */
    private var dailyQuestionItemIndex: Int = -1
    
    // Guide UI Variables
    private lateinit var panelContent: View
    private lateinit var tvGuideText: TextView
    private lateinit var stepDotsContainer: LinearLayout
    private var currentBubbleAnimator: android.animation.ValueAnimator? = null
    private var currentAnimatedView: View? = null
    private var originalTextColor: Int? = null
    private var originalImageTintList: android.content.res.ColorStateList? = null
    private var originalBackgroundTintList: android.content.res.ColorStateList? = null
    private var bubbleImageTintBreathApplied = false
    private var guideTypewriterRunnable: Runnable? = null
    private var controlButtonListener: View.OnTouchListener? = null
    private var fabHintTouchAreaListener: View.OnClickListener? = null
    private val guideContentList = mutableListOf<GuideContent>()
    private var currentGuideIndex = 0
    private var abacusSettings: AbacusSettingsPanel? = null
    /** Kart açılırken kilitlenen periyot; ödül bu anahtarla eşleşmeli. */
    private var dailyQuestionSessionPeriodKey: String? = null
    /** Bu oturumdaki soru indeksi (0..2). */
    private var dailyQuestionSlotIndex: Int = 0
    private var dailyQuestionPartId: Int = -1
    private var lessonStarted = false

    /**
     * Ünite sonu ustalık turu (haritadaki madalyon); null = başka mod. Ders ilerlemesine, kupa
     * yoluna ve cana dokunmaz, ders sonu harita dönüş akışına girmez: kendi sonuç penceresi ve
     * kendi kapanışı var.
     */
    private var mastery: MasteryRoundSession? = null
    private val isMasteryMode: Boolean get() = mastery != null
    /**
     * Ustalık turunda sihirli değneğin tablosu: ünitenin maratonundaki ([MasteryRulesTable]); geçici
     * ders kaydının konumu yok, maratonun (çapa) konumu kullanılıyor. NONE: düğme gizli.
     */
    private val masteryRulesTable: LessonRulesPanel.Table by lazy {
        val unit = mastery?.unit ?: return@lazy LessonRulesPanel.Table.NONE
        val index = GlobalLessonData.createLessonItems(unit.partId).indexOfFirst { it.stableId == unit.anchorId }
        com.example.app.mastery.MasteryRulesTable.forUnit(unit, index)
    }
    private var masteryHud: MasteryHud? = null
    /**
     * Kural kitabı (RulesFragment, sağ üst) açıkken ustalık göstergeleri gizli: göstergeler kodla, yüksek
     * gölgeyle (elevation) ekleniyor, kitap onların altında kalıyordu. Değneğin tablosu açıkken göstergeler
     * görünür kalıyor (kullanıcı kararı).
     */
    private val masteryHudCoverListener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
        val b = _binding ?: return@OnGlobalLayoutListener
        masteryHud?.setCovered(
            b.rulesFragmentContainer.childCount > 0,
        )
    }
    private var masteryResult: MasteryResultPanel? = null

    /**
     * Kupa sonucu bu tur için gönderildi mi.
     *
     * Üç ayrı yol aynı turun sonucunu göndermeye çalışabiliyor: cevap verme, çıkış düğmesi
     * ve geri tuşu. [lessonStarted] cevaptan sonra da true kaldığı için, cevabını verip
     * ekranı geri tuşuyla kapatan kullanıcı kupasını hem kazanıp hem kaybediyordu — üstelik
     * çıkış için ikinci kez enerji ödüyordu.
     *
     * Sunucudaki hız koruması ikinci çağrıyı reddedip logda "Çok hızlı gönderildi"
     * bırakıyordu; yani hata görünür oldu ama sebebi burada. İki çağrı arasında 3 saniyeden
     * fazla geçseydi ikisi de uygulanacaktı.
     */
    private var cupResultSubmitted = false

    private var isShowingSequence = false
    private var currentSequenceIndex = 0
    private var currentSequence: List<Int> = emptyList()
    private val sequenceRevealRunnable: Runnable = Runnable { onSequenceRevealStep() }
    private val showNextNumberRunnable: Runnable = Runnable { onShowNextNumberStep() }
    private val restartSequenceRunnable: Runnable = Runnable { onRestartSequenceAfterReset() }

    /**
     * Sayı az önce silindi ve sıradaki 200 ms içinde gelecek mi.
     *
     * Atlama düğmesi bu sırada basılırsa yok sayılıyor: basış boşluğu yeniden başlatsaydı
     * hızlı basışlarda ekran boş kalır, sıradaki sayı hiç gelmezdi.
     */
    private var sequenceBlankPending = false

    /**
     * Flaş dizisinde abaküsün değer kaydı (abaküslü derste): "Sobi ile analiz et" yalnızca yanlış
     * yapılan işlemleri çözdürsün diye (MistakeAnalyzer.findSequenceMistakes; kullanıcı kararı
     * 31.10.2026). Her sayı göründüğü anda o anki değer de eklenir; [flashMarks] onların sırası.
     * Dizi her başladığında (yeniden başlatma dahil) sıfırlanır.
     */
    private val flashLog = ArrayList<Int>()
    private val flashMarks = ArrayList<Int>()

    private fun markFlashNumber() {
        if (lessonItem.isBlinding != null || !::abacusController.isInitialized) return
        if (flashLog.size >= FLASH_LOG_MAX) return
        flashLog += abacusController.getCurrentValue()
        flashMarks += flashLog.lastIndex
    }

    private fun onSequenceRevealStep() {
        sequenceBlankPending = false
        if (!isShowingSequence) return
        if (currentSequenceIndex >= currentSequence.size) {
            finishSequencePlayback()
            return
        }
        numberText.text = currentSequence[currentSequenceIndex].toString()
        markFlashNumber()
        currentSequenceIndex++
        if (currentSequenceIndex < currentSequence.size) {
            handler.postDelayed(showNextNumberRunnable, lessonItem.timePeriod?.toLong() ?: 1000L)
        } else {
            finishSequencePlayback()
        }
    }

    private fun onShowNextNumberStep() {
        if (!isShowingSequence) return
        if (currentSequenceIndex >= currentSequence.size) {
            finishSequencePlayback()
            return
        }
        numberText.text = ""
        sequenceBlankPending = true
        handler.postDelayed(sequenceRevealRunnable, 200L)
    }

    /**
     * Atlama düğmesi: süresini beklemeden sıradaki sayıya geçer.
     *
     * Kendiliğinden geçişle AYNI yoldan gidiyor (sayı silinir, 200 ms sonra sıradaki gelir).
     * Eskiden sıradaki sayı doğrudan yazılıyordu; art arda iki sayı aynıysa ekranda hiçbir
     * şey değişmiyor ve çocuk geçildiğini anlayamıyordu.
     */
    private fun skipToNextSequenceNumber() {
        if (!isShowingSequence) return
        binding.skipStepButton.playAnimation()
        if (sequenceBlankPending) return
        handler.removeCallbacks(showNextNumberRunnable)
        handler.removeCallbacks(sequenceRevealRunnable)
        onShowNextNumberStep()
    }

    private fun onRestartSequenceAfterReset() {
        if (!isAdded) return
        startShowingSequence(currentSequence)
    }

    private fun stopSequencePlayback() {
        handler.removeCallbacks(showNextNumberRunnable)
        handler.removeCallbacks(sequenceRevealRunnable)
        handler.removeCallbacks(restartSequenceRunnable)
        isShowingSequence = false
        sequenceBlankPending = false
    }

    private fun finishSequencePlayback() {
        isShowingSequence = false
        // Ustalık: cevap süresi sayılar bitince başlar (hızlı tırmanış, [MasteryRoundSession.onPromptShown]).
        mastery?.onPromptShown()
        // Renk arka planın durumundan (bg_depth_hw_control); setBackgroundColor göçen düğmeyi düz dikdörtgene çeviriyordu.
        controlButton.isEnabled = true
        controlButton.setTextColor(resources.getColor(R.color.button_text_enabled, null))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mastery = MasteryUnit.byId(arguments?.getString(ARG_MASTERY_UNIT))?.let { unit ->
            MasteryRoundSession(
                unit,
                unit.level(arguments?.getInt(ARG_MASTERY_LEVEL, 1) ?: 1),
                arguments?.getString(ARG_MASTERY_SOURCE) ?: "panel",
            )
        }
        // Ustalık turu rahatlatma için: haritaya dönüşünde reklam istenmiyor (reklam turlar arasında, "Devam"da:
        // [finishMasteryRound]).
        if (!isMasteryMode) GlobalValues.shouldShowAdOnReturn = true
        // Ustalıkta bayrak kurulmuyor ama turlar arası reklam tur sırasında hazır olsun (yalnız uygun kullanıcıya yükler).
        if (isMasteryMode) GlobalValues.onAdReturnArmed?.invoke()
        isDailyQuestionMode = arguments?.getBoolean(ARG_DAILY_MODE, false) == true
        val intervalMs = if (arguments?.containsKey(ARG_DAILY_INTERVAL_MS) == true) {
            arguments?.getLong(ARG_DAILY_INTERVAL_MS)
        } else {
            null
        }
        if (isDailyQuestionMode) {
            dailyQuestionSessionPeriodKey = arguments?.getString(ARG_DAILY_PERIOD_KEY)
                ?: DailyQuestionPeriod.currentPeriodKey()
            dailyQuestionSlotIndex = arguments?.getInt(ARG_DAILY_SLOT_INDEX, 0)?.coerceIn(0, 2) ?: 0
            dailyQuestionPartId = arguments?.getInt(ARG_DAILY_PART_ID, -1) ?: -1
            dailyQuestionTitleUnit = arguments?.getString(ARG_DAILY_TITLE_UNIT).orEmpty()
            dailyQuestionItemIndex = arguments?.getInt(ARG_DAILY_ITEM_INDEX, -1) ?: -1
        }
        
        // Initialize operations first so we can check it
        operations = arguments?.getSerializable("operations") as? List<Any> ?: emptyList()
        
        val masteryRound = mastery
        lessonItem = if (masteryRound != null) {
            LessonItem(
                // Haritada böyle bir item yok; kimlik yalnızca ölçüm için, ilerleme buradan saklanmaz.
                stableId = masteryRound.unit.analyticsId,
                type = LessonItem.TYPE_LESSON,
                title = appString(R.string.ui_ustalik),
                offset = 0,
                isCompleted = false,
                stepCount = 1,
                currentStep = masteryRound.level.number,
                tutorialIsFinish = true,
                timePeriod = masteryRound.level.intervalMs,
                // Körleme ünitesi (Bölüm 4–6): abaküs gizli, cevap klavyeden ([blindingOrRace]); null: abaküs açık.
                isBlinding = if (masteryRound.unit.blind) true else null,
                // Çarpma ünitesi (Bölüm 3 / 6): soru MathOperation ([showCurrentOperation]); Bölüm 3'te cevap
                // abaküsten (isMultiplication), Bölüm 6'da klavyeden (blindingMultiplication).
                isMultiplication = masteryRound.unit.multiplication != null && !masteryRound.unit.blind,
                blindingMultiplication = masteryRound.unit.multiplication != null && masteryRound.unit.blind,
            )
        } else if (isDailyQuestionMode) {
            val hasMathOperation = operations.firstOrNull() is MathOperation
            LessonItem(
                // Günlük soru bir ders item'ı değil, ilerlemesi saklanmaz — ama kaynağı
                // bellidir: hangi bölümün hangi sandığından üretildiği. Sabit bir yer tutucu
                // kullanılsaydı bütün günlük soru anketleri tek kovada toplanır ve hangi
                // soruya ait oldukları ayırt edilemezdi.
                stableId = "daily_p${dailyQuestionPartId}_i$dailyQuestionItemIndex",
                type = LessonItem.TYPE_LESSON,
                title = dailyQuestionTitleUnit.ifEmpty { appString(R.string.ui_gunluk_soru) },
                offset = 0,
                isCompleted = false,
                stepCount = 1,
                isBlinding = null,
                blindingMultiplication = hasMathOperation,
                isMultiplication = hasMathOperation,
                timePeriod = intervalMs,
            )
        } else if (globalPartId == 9) {
            arguments?.getSerializable("cup_lesson_item") as? LessonItem 
                ?: LessonManager.getLessonItem(0) ?: LessonItem(
                    // Kalıcı değil: kupa modu item'ı bulunamazsa son çare.
                    stableId = "transient_cup_mode_fallback",
                    type = LessonItem.TYPE_LESSON,
                    title = appString(R.string.ui_kupa_modu),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    tutorialIsFinish = true,
                    raceBusyLevel = 1,
                    raceTitle = appString(R.string.ui_kupa_zorlugu),
                )
        } else {
            LessonManager.getLessonItem(mapFragmentStepIndex)!!
        }

        questionSessionStartMs = System.currentTimeMillis()
        hasSubmittedAnyAnswer = false
        cupResultSubmitted = false
        if (isLessonSuccessRateScope()) {
            LessonSuccessRateRepository.recordQuestionEntry(globalPartId, mapFragmentStepIndex, lessonItem.currentStep)
        }

        uploadLessonData()
    }

    /** Günlük soru, ustalık turu ve Kupa Modu (part 9) lessonSuccessRate'e dahil değil — bkz. [LessonSuccessRateRepository]. */
    private fun isLessonSuccessRateScope(): Boolean =
        !isDailyQuestionMode && !isMasteryMode && globalPartId != 9 &&
            (lessonItem.type == LessonItem.TYPE_LESSON || lessonItem.type == LessonItem.TYPE_CHEST)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentBlindingLessonBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        abacusMetricsInitialized = false

        findsId()
        if (isDailyQuestionMode) {
            binding.progressBarContainer.visibility = View.GONE
            binding.hintContainer.visibility = View.GONE
            binding.fabHintTouchArea.visibility = View.GONE
            binding.rulesBookButton.visibility = View.GONE
            binding.rulesPanelButton.visibility = View.GONE
        }
        if (!isMasteryMode) setupAskQuestionButton()
        controlButtonAnim()
        setupStartButton()
        setupQuitButton()
        setupSkipStepButton()
        setupBackPressHandler()
        rulesBookButtonClick()
        rulesPanelButtonClick()
        updateActiveRulesPanelTable()
        rulesBookVisibility()
        initializeGuideSystem()
        resetClickListener()
        blindingOrRace()
        setupAbacusSettingsPanel()
        setupAbacusController()
        setupKeyboardVisibilityListener()
        abacusModeVisibility()
        cupWay()
        if (isMasteryMode) setupMasteryScreen()
    }

    /**
     * Ustalık turunda ders yardımcıları (ipucu, soru sor) yok; yanlış ekranı yumuşak.
     * Sihirli değnek ve kural kitabı ünitenin maratonundaki gibi ([MasteryRulesTable]): p1 / p2 kurallı
     * ünitelerde sabit tablo (kuralsızda düğme yok), p3–p6'da değnek + kitap seçicisi. Tablo / kitap turu
     * durdurmuyor (maratonda da).
     */
    private fun setupMasteryScreen() {
        binding.hintContainer.visibility = View.GONE
        binding.fabHintTouchArea.visibility = View.GONE
        val picker = usesRulesTablePicker()
        binding.rulesBookButton.visibility = if (picker) View.VISIBLE else View.GONE
        binding.rulesPanelButton.visibility =
            if (picker || masteryRulesTable != LessonRulesPanel.Table.NONE) View.VISIBLE else View.GONE
        updateActiveRulesPanelTable()
        binding.askQuestionButton.visibility = View.GONE
        // Çarpmada flaş dizisi yok: "sıradaki sayı" (atla) düğmesi işe yaramaz.
        if (mastery?.unit?.multiplication != null) binding.skipStepButton.visibility = View.GONE
        binding.incorrectIcon.visibility = View.GONE
        binding.incorrectText.text = appString(R.string.ui_ustalik_birlikte_bakalim)
        val soft = ContextCompat.getColor(requireContext(), R.color.lesson_center_gold)
        binding.incorrectText.setTextColor(soft)
        binding.correctAnswerLabel.setTextColor(soft)
        mastery?.let {
            val state = MasteryProgressRepository.local(requireContext(), it.unit)
            masteryHud = MasteryHud(
                binding.root, MasteryProgressRepository.totalCups(requireContext()), state.streak,
                com.example.app.mastery.MasteryLeagueDialogs.badgeRes(
                    com.example.app.mastery.MasteryLeagueRepository.tier(requireContext(), it.unit),
                ),
            )
            binding.root.viewTreeObserver.addOnGlobalLayoutListener(masteryHudCoverListener)
        }
    }

    private fun initializeGuideSystem() {
        panelContent = binding.guidePanelInclude.panelContent
        tvGuideText = binding.guidePanelInclude.tvGuideText
        stepDotsContainer = binding.guidePanelInclude.stepDotsContainer

        // Başlangıçta paneli gizle ki Firestore'dan cevap gelene kadar ekranda yanıp sönmesin
        panelContent.visibility = View.GONE
        setGuideNavButtonsVisibility(View.GONE)

        if (globalPartId == 6) {
            binding.skipStepButton.visibility = View.GONE
            binding.resetButton.visibility = View.GONE
        }
        if (lessonItem.isMultiplication == true) {
            binding.skipStepButton.visibility = View.GONE
        }

        // Atlama ("sıradaki sayı") rehberi (5) hesapta bir kez, ustalık turunda da: Bölüm 1–3 ustalığında
        // düğme görünüyor ama çocuk ustalığa, düğmenin tanıtıldığı körleme derslerinden (p4) önce
        // ulaşabiliyor. Gösterilince `skip_step_tutorial_shown` işaretleniyor (startGuideNumber), derslerde
        // tekrar çıkmıyor. Çarpma ustalığında düğme gizli (setupMasteryScreen), rehber de yok.
        val isSkipStepButtonVisible = mastery?.unit?.multiplication == null &&
            binding.skipStepButton.visibility == View.VISIBLE

        if (isSkipStepButtonVisible) {
            val authManager = AuthManager().also { it.initialize(requireContext()) }
            authManager.checkSkipStepTutorialShown { shown ->
                // Ustalıkta cevap gelmeden tur başladıysa rehber araya girmesin (sayı akışı, seri);
                // işaretlenmediği için sonraki turda gösterilir.
                if (!shown && !(isMasteryMode && lessonStarted)) {
                    startGuideNumber(5)
                } else {
                    startNormalGuide()
                }
            }
        } else {
            startNormalGuide()
        }
    }

    private fun startNormalGuide() {
        if (lessonItem.abacusGuideNumber == null || lessonItem.abacusGuideNumber == 5) {
            panelContent.visibility = View.GONE
            setGuideNavButtonsVisibility(View.GONE)
            return
        }
        if (lessonItem.currentStep == 1) {
            startGuideNumber(lessonItem.abacusGuideNumber!!)
        } else {
            panelContent.visibility = View.GONE
            setGuideNavButtonsVisibility(View.GONE)
        }
    }

    private fun startGuideNumber(guideNumber: Int) {
        if (guideNumber == 6 && !GuideShowTracker.canShow(requireContext(), guideNumber)) {
            // Bu rehber daha önce yeterince gösterildi, bir daha gösterilmesin.
            panelContent.visibility = View.GONE
            setGuideNavButtonsVisibility(View.GONE)
            return
        }
        val guideContents = SharedGuideHelper.getGuideContentsForNumber(
            guideNumber, binding.firstNumberText, binding.secondNumberText,
            binding.kontrolButton, rulesPanelButton, rulesBookButton, binding.skipStepButton, binding.abacusModeButton
        )
        panelContent.visibility = View.GONE
        setGuideNavButtonsVisibility(View.GONE)
        if (guideContents.isNotEmpty()) {
            setGuideContents(guideContents)
            binding.overlay.visibility = View.VISIBLE
            binding.overlay.isClickable = true
            binding.overlay.isFocusable = true
            binding.overlay.alpha = 0.01f
            binding.overlay.setOnClickListener { }
            // postDelayedSafely: view yok edilmişse geri çağrı sessizce atlanır.
            postDelayedSafely(500) {
                enableGuidePanelMode()
                showGuidePanelWithAnimation()
                if (guideNumber == 5) {
                    AuthManager().also { it.initialize(requireContext()) }.setSkipStepTutorialShown()
                }
                if (guideNumber == 6) {
                    GuideShowTracker.recordShown(requireContext(), guideNumber)
                }
            }
        }
    }
    private fun setupAskQuestionButton() {
        val authManager = AuthManager().also { it.initialize(requireContext()) }
        AskQuestionButtonBinder.bind(
            fragment = this,
            button = binding.askQuestionButton,
            isTeacher = authManager.getCurrentUserType() == AuthManager.ROLE_TEACHER,
            onAllowedClick = {
                (activity as? MainActivity)?.startQuestionFlow(R.id.abacusFragmentContainer) { view }
            },
        )
    }


    private fun uploadLessonData(){
        operations = arguments?.getSerializable("operations") as? List<Any> ?: emptyList()

        // Kupa modu: sayılar zaten bundle'dan geldi, ek işlem gerekmez
        if (globalPartId == 9) return

        if (operations.isEmpty()) {
            lessonStep = lessonItem.startStepNumber!!
            // lessonStep değerini kontrol et ve güvenli bir şekilde kullan
            val currentLessonStep = if (lessonStep > 0) lessonStep else 1
            val minLessonId = lessonItem.minLessonOperationsId()
            val requestedLessonId = if (lessonItem.stepIsFinish) {
                lessonItem.finishStepNumber!!
            } else {
                currentLessonStep
            }
            val resolvedLessonId = MapFragment.resolveLessonOperationsBlindingId(
                requestedLessonId,
                minLessonId,
            )
            operations = getLessonOperationsBlinding(resolvedLessonId)

        }
    }
    private fun timeStarter(){
        if(lessonItem.type == 2){
            timerTextView.visibility = View.VISIBLE
        }
        else{
            timerTextView.visibility = View.INVISIBLE
        }
        if(globalPartId == 4 || globalPartId == 5){
            timerTextView.visibility = View.INVISIBLE
        }
    }

    private fun startTimerIfNeeded() {
        if (lessonItem.type == 2 && !isTimerStarted) {
            startTimer()
            isTimerStarted = true
        }
    }

    private fun setupStartButton() {
        com.example.app.homework.DepthPress.attach(binding.startButton)
        binding.startButton.setOnClickListener {
            if (lessonStarted) return@setOnClickListener
            // Ustalıkta rehber (atlama tanıtımı) açıkken tur başlamasın: sayı akışı ve seri rehber
            // bitince başlar (örtü düğmeyi zaten kapatıyor; bu ek güvence).
            if (isMasteryMode && binding.overlay.visibility == View.VISIBLE) return@setOnClickListener
            lessonStarted = true
            binding.startButton.visibility = View.INVISIBLE
            controlButton.visibility = View.VISIBLE
            startTimerIfNeeded()
            mastery?.start(requireContext())
            showCurrentOperation()
        }
    }
    private var rulesPanelVisibleBeforeKeyboard = false

    private fun setupKeyboardVisibilityListener() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            if (binding.numberInput.visibility == View.VISIBLE) {
                if (imeVisible) {
                    rulesPanelVisibleBeforeKeyboard =
                        binding.rulesPanelScrollView.root.visibility == View.VISIBLE
                    binding.rulesPanelScrollView.root.visibility = View.GONE
                    rulesPanelButton.isEnabled = false
                } else {
                    if (rulesPanelVisibleBeforeKeyboard) {
                        binding.rulesPanelScrollView.root.visibility = View.VISIBLE
                    }
                    rulesPanelButton.isEnabled = true
                }
            }
            insets
        }
    }

    private fun blindingOrRace() {
        if (lessonItem.isBlinding == true) {
            binding.abacusLinear.visibility = View.INVISIBLE
            binding.numberInput.visibility = View.VISIBLE
            binding.abacusContainer.visibility = View.INVISIBLE

            val params = binding.rulesPanelScrollView.root.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
            params.height = (160 * resources.displayMetrics.density).toInt()
            params.bottomToTop = R.id.numberInput
            binding.rulesPanelScrollView.root.layoutParams = params
            params.bottomMargin = (5 * resources.displayMetrics.density).toInt()
        } else {
            binding.numberInput.visibility = View.INVISIBLE
            binding.abacusLinear.visibility = View.VISIBLE
        }
        syncAbacusTouchEnabled()
    }
    private fun startTimer() {
        runnable = object : Runnable {
            override fun run() {
                seconds++
                val minutes = seconds / 60
                val secs = seconds % 60
                currentTime = String.format("%d:%02d", minutes, secs)
                timerTextView.text = currentTime
                handler.postDelayed(this, 1000)
            }
        }
        handler.post(runnable)
    }
    private fun findsId(){
        timerTextView = binding.timerTextView
        rulesBookButton = binding.rulesBookButton
        rulesPanelButton = binding.rulesPanelButton
        rulesPanel = LessonRulesPanel(binding.rulesPanelScrollView, layoutInflater, ::rulesPanelFiveIsSubtraction)
        fabHint = binding.fabHint
        tvHint = binding.tvHint
        fabHintTouchArea = binding.fabHintTouchArea
        fubHintClickListener()
        lottieView = binding.lottieView
        correctAnswerText = binding.correctAnswerText
        correctAnswerLabel = binding.correctAnswerLabel
        incorrectPanel = binding.incorrectPanel
        correctPanel = binding.correctPanel
        navBarPanelExtension = NavBarPanelExtension(binding.root, correctPanel, incorrectPanel).also { it.attach() }
        numberText = binding.firstNumberText
        controlButton = binding.kontrolButton
        totalQuestions = operations.size
        firstNumberText = binding.firstNumberText
        firstNumberText2 = binding.firstNumberText2
        operatorText = binding.operator
        secondNumberText = binding.secondNumberText
        timeStarter()
    }
    private fun abacusModeVisibility(){
        // Abaküslü ustalık (Bölüm 1–3): derslerdeki abaküs boyutu düğmesi ve aynı ayar paneli
        // (AbacusSettingsPanel, aynı tercih kaydı). Körleme ustalığında abaküs yok, düğme de yok.
        mastery?.let {
            binding.abacusModeButton.visibility = if (it.unit.blind) View.GONE else View.VISIBLE
            return
        }
        if(globalPartId in listOf(7,8,9)){
            binding.abacusModeButton.visibility= View.VISIBLE
            if(lessonItem.isBlinding == true){
                binding.abacusModeButton.visibility= View.GONE

            }
        }
        else{
            binding.abacusModeButton.visibility = View.GONE
        }
    }

    private fun setupAbacusSettingsPanel() {
        abacusSettings?.detach()
        abacusSettings = AbacusSettingsPanel(
            panel = binding.abacusSettingsPanel,
            abacusContainer = binding.abacusContainer,
            modeButton = binding.abacusModeButton,
            sideButtons = listOf(binding.fabHint, binding.askQuestionButton, binding.resetButton, binding.rulesPanelButton, binding.skipStepButton, binding.abacusModeButton),
            controller = { if (::abacusController.isInitialized) abacusController else null },
            onOpen = {
                resetAbacus()
                abacusController.setEnabled(false)
            },
            onClose = { abacusController.setEnabled(true) },
        ).also { it.attach() }
    }

    private fun resetClickListener() {
        LessonSideButtons.setupReset(binding.resetButton) {
            controlNumber = 0
            when {
                lessonItem.isBlinding == null -> resetAbacus()
                lessonItem.isBlinding == true -> binding.numberInput.setText("")
            }
            if (currentSequence.isNotEmpty()) {
                stopSequencePlayback()
                numberText.text = ""
                handler.postDelayed(restartSequenceRunnable, 200L)
            }
        }
    }
    private fun fubHintClickListener(){
        fabHintTouchArea.setOnClickListener {
            if (!isHintVisible) {
                showHint()
            } else {
                hideHint()
            }
            // veya doğrudan fabHint'in tıklama fonksiyonunu çağır
        }
    }
    private fun showHint() {
        closeRulesPanelIfOpen()
        tvHint.text = lessonItem.lessonHint?.let { splitTextEqually(it) }

        // Play Lottie animation
        fabHint.playAnimation()
        fabHint.setFrame(25)

        // Balon ampulün yanından, kuyruğundan büyüyerek açılır
        tvHint.visibility = View.VISIBLE
        tvHint.startAnimation(AnimationUtils.loadAnimation(context, R.anim.hint_bubble_in))

        isHintVisible = true
    }
    private fun hideHint() {
        // Balon ampule doğru küçülerek kapanır
        fabHint.cancelAnimation()
        fabHint.setFrame(0)

        val closeAnimation = AnimationUtils.loadAnimation(context, R.anim.hint_bubble_out)

        // Animasyon bittiğinde TextView'ı gizle
        closeAnimation.setAnimationListener(object : Animation.AnimationListener {
            override fun onAnimationStart(animation: Animation?) {}

            override fun onAnimationEnd(animation: Animation?) {
                tvHint.visibility = View.GONE
            }

            override fun onAnimationRepeat(animation: Animation?) {}
        })

        // Animasyonu başlat
        tvHint.startAnimation(closeAnimation)
        isHintVisible = false
    }
    private fun splitTextEqually(text: String): String {
        val words = text.split(" ")
        val totalWords = words.size

        // Kelimeleri iki gruba böl
        val firstLine = words.take(totalWords / 2).joinToString(" ")
        val secondLine = words.drop(totalWords / 2).joinToString(" ")

        return "$firstLine\n$secondLine"
    }

    private fun fillIncorrectPanelAnswers() {
        correctAnswerLabel.text = appString(R.string.ui_dogru_cevap_x, answerNumber)
        val current = operations.getOrNull(currentIndex)
        val shown = (current as? List<*>)?.takeIf { isMasteryMode }
        val shownOp = (current as? MathOperation)?.takeIf { isMasteryMode }
        // Ustalık turunda "senin cevabın" yerine sorunun kendisi: birlikte bakılsın. U+200E sağdan
        // sola dillerde sayıların sırası ters görünmesin diye.
        // Çıkarılanlar dizide eksi ([742, -315, -26]): "742 − 315 − 26 = 401" yazılıyor, "+ -315" değil.
        // Çarpma: "23 × 4 = 92".
        correctAnswerText.text = if (shownOp != null) {
            "\u200E" + shownOp.firstNumber + " \u00D7 " + shownOp.secondNumber + " = " + answerNumber
        } else if (shown != null) {
            "\u200E" + shown.filterIsInstance<Int>().mapIndexed { i, n ->
                when {
                    i == 0 -> n.toString()
                    n < 0 -> " \u2212 ${-n}"
                    else -> " + $n"
                }
            }.joinToString("") + " = " + answerNumber
        } else {
            appString(R.string.ui_senin_cevabin_x, controlNumber)
        }
        lastWrongAnswer = controlNumber
        // Kontrol Et anındaki kayıt: panel açıkken oynanan boncuklar analize karışmasın.
        lastFlashLog = flashLog.toList()
        lastFlashMarks = flashMarks.toList()
    }

    private var lastFlashLog: List<Int> = emptyList()
    private var lastFlashMarks: List<Int> = emptyList()

    /** Son yanlış cevap: controlNumber denetimden sonra sıfırlanıyor, analiz ekranı bunu kullanıyor. */
    private var lastWrongAnswer = 0

    /** Bu dersteki yanlış sayısı ve "Birlikte bakalım mı?" balonu ([maybeShowReviewNudge]; ders başına bir kez). */
    private var lessonWrongCount = 0
    private var reviewNudgeShown = false
    private var reviewNudge: SobiNudge? = null

    /**
     * Yanlış cevap panelindeki "Sobi ile analiz et": soru abaküste adım adım yeniden çözülür, Sobi
     * hatanın yerini bulur ([MistakeReviewDialog]; kullanıcı kararı 31.10.2026). Abaküsle cevaplanan
     * flaş dizisinde değer kaydı gider: yalnızca yanlış yapılan işlemler çözdürülür. Klavyeyle
     * cevaplananda kayıt yok; bütün dizi yeniden çözülür, hatayı o çözüş bulur. Kupa modunda da var
     * (kullanıcı kararı 01.11.2026; kupa sonucu Kontrol Et anında yazıldı, analiz onu değiştirmez).
     * Sandık dersinde ekran açıkken süre durur.
     */
    private fun bindReviewButton() {
        // Her yanlışta bir kez çağrılıyor (yanlış paneli açılırken): dersin yanlış sayısı burada.
        lessonWrongCount++
        val button = incorrectPanel.findViewById<View>(R.id.incorrectSobiAnalyze) ?: return
        @Suppress("UNCHECKED_CAST")
        val numbers = (operations.getOrNull(currentIndex) as? List<*>)?.filterIsInstance<Int>()
        if (!MistakeReviewDialog.canReview(numbers) || !SobiAccess.isAllowed(requireContext())) {
            button.visibility = View.GONE
            return
        }
        val answer = lastWrongAnswer
        button.visibility = View.VISIBLE
        com.example.app.homework.DepthPress.attach(button)
        childFragmentManager.setFragmentResultListener(MistakeReviewDialog.RESULT_CLOSED, viewLifecycleOwner) { _, _ ->
            if (isTimerStarted && _binding != null) {
                handler.removeCallbacks(runnable)
                handler.postDelayed(runnable, 1000)
            }
        }
        val openReview = { source: String ->
            if (childFragmentManager.findFragmentByTag(MistakeReviewDialog.TAG) == null) {
                AnalyticsLogger.logSobiOpen(source)
                reviewNudge?.hide()
                if (isTimerStarted) handler.removeCallbacks(runnable)
                // Kayıt yalnızca bu dizinin tamamı izlendiyse (her sayı bir kez işaretli).
                val complete = lastFlashMarks.size == numbers!!.size
                MistakeReviewDialog.newInstance(
                    numbers, answer,
                    log = if (complete) lastFlashLog else emptyList(), lessonItem.title,
                    marks = if (complete) lastFlashMarks else emptyList(),
                )
                    .show(childFragmentManager, MistakeReviewDialog.TAG)
            }
        }
        button.setOnClickListener { openReview(AnalyticsLogger.SOBI_OPEN_LESSON_BLIND) }
        AnalyticsLogger.logSobiReviewShown(AnalyticsLogger.SOBI_REVIEW_LESSON)
        maybeShowReviewNudge(button) { openReview(AnalyticsLogger.SOBI_OPEN_LESSON_NUDGE) }
    }

    /**
     * Derste 2. yanlıştan itibaren, analiz düğmesi görünürken ilk kez: düğmenin yanında öğreticideki
     * "Birlikte bakalım mı?" balonu (ders başına en çok bir kez; 07.12.2026; AbacusFragment'ta da aynı).
     * Yalnızca düz derste: günlük soru, kupa (yarış), ustalık ve Part 9'da yanlış dersi bitiriyor ya da
     * panelin kendi akışı var; oralarda davranış eskisi gibi. Panel 200 ms'de kayarak geliyor; balonun
     * yeri panel yerine oturunca hesaplanmalı. "Tamam", analiz ekranı ve fragment'in yok oluşu kapatıyor.
     */
    private fun maybeShowReviewNudge(button: View, onTap: () -> Unit) {
        if (lessonWrongCount < 2 || reviewNudgeShown) return
        if (isDailyQuestionMode || isMasteryMode || isRacePanelLesson() || globalPartId == 9) return
        val index = currentIndex
        handler.postDelayed({
            val root = _binding?.root as? ViewGroup ?: return@postDelayed
            if (reviewNudgeShown || currentIndex != index || incorrectPanel.visibility != View.VISIBLE) return@postDelayed
            if (childFragmentManager.findFragmentByTag(MistakeReviewDialog.TAG) != null) return@postDelayed
            val nudge = reviewNudge ?: SobiNudge(root).also { reviewNudge = it }
            if (nudge.show(button, appString(R.string.sobi_nudge_wrong), onTap)) {
                reviewNudgeShown = true
                AnalyticsLogger.logSobiNudgeShown(AnalyticsLogger.SOBI_NUDGE_LESSON)
            }
        }, 450L) // öğreticideki yanlış balonuyla aynı gecikme
    }

    /**
     * Sobi'nin kural hafızası ([SobiRuleStats]): flaş dizisinin kuralları. Yanlışta yalnızca abaküs
     * kaydından bulunan hatalı işlemler.
     *
     * Körlemede (abaküs gizli, cevap klavyeyle; Part 4–5 dersleri ve körleme kupa yolu) abaküssüz başarıya
     * gider, soru başına ([SobiRuleStats.recordMental]; kullanıcı kararı 07.11.2026). Eskiden körleme de
     * abaküslü toplama yazılıyordu, ama yalnızca doğrular (klavyede hatanın yeri bulunamıyor): abaküslü
     * oranı şişiriyor, zihinden eksiği hiç göstermiyordu. Sobi testi zihinden soruyu bu sayımla seçiyor.
     *
     * Çarpma ([MathOperation]; 08.11.2026, eskiden yazılmıyordu): basamak çifti, soru başına. Körlemede
     * (Part 6) zihinden "mulM_", abaküs açıkken (kupa yolu, günlük soru) "mulA_".
     */
    private fun recordRuleStats(isCorrect: Boolean) {
        (operations.getOrNull(currentIndex) as? MathOperation)?.let { op ->
            val a = op.firstNumber ?: return
            val b = op.secondNumber ?: return
            // Ustalık turu bir ders değil: haftalık kartın "çözdüğü işlem"ine yazılmıyor (dizide de öyle).
            if (isCorrect && !isDailyQuestionMode && !isMasteryMode) {
                LessonMilestones.noteCorrect(
                    globalPartId, lessonItem.stableId, lessonItem.currentStep,
                    LessonMilestoneRules.binary(a, op.operator, b),
                )
            }
            if (op.operator == "x") {
                SobiRuleStats.recordMultiplication(requireContext(), a, b, isCorrect, withAbacus = lessonItem.isBlinding != true)
            }
            return
        }
        @Suppress("UNCHECKED_CAST")
        val numbers = (operations.getOrNull(currentIndex) as? List<*>)?.filterIsInstance<Int>() ?: return
        // Haftalık kartın "çözdüğü bir işlem"i (günlük soru bir ders bitişi değil).
        if (isCorrect && !isDailyQuestionMode && !isMasteryMode) {
            LessonMilestones.noteCorrect(
                globalPartId, lessonItem.stableId, lessonItem.currentStep, LessonMilestoneRules.sequence(numbers),
            )
        }
        if (lessonItem.isBlinding == true) {
            SobiRuleStats.recordMental(requireContext(), numbers, isCorrect)
            return
        }
        val complete = lastFlashMarks.size == numbers.size
        SobiRuleStats.recordSequence(
            requireContext(), numbers, isCorrect,
            if (complete) lastFlashLog else emptyList(), if (complete) lastFlashMarks else emptyList(), lastWrongAnswer,
        )
    }

    private fun cupWay(){
        if(globalPartId == 9){
            binding.progressBarContainer.visibility = View.GONE
            binding.hintContainer.visibility = View.GONE
            binding.fabHintTouchArea.visibility = View.GONE
        }
        if (globalPartId in listOf(4, 5, 6, 7, 8, 9)) {
            binding.hintContainer.visibility = View.GONE
            binding.fabHintTouchArea.visibility = View.GONE
        }
    }

    private fun recordMasteryAnswer(isCorrect: Boolean) {
        val session = mastery ?: return
        // Beklenen cevap: dizide toplam (çıkarılanlar eksi), çarpmada a × b (3×2 en çok 98.901, Int'e sığar).
        val expected = when (val op = operations.getOrNull(currentIndex)) {
            is List<*> -> op.filterIsInstance<Int>().sum()
            is MathOperation -> (op.firstNumber ?: return) * (op.secondNumber ?: return)
            else -> return
        }
        val answer = session.onAnswer(
            requireContext(), isCorrect,
            expected = expected,
            given = if (isCorrect) expected else lastWrongAnswer,
        ) ?: return
        masteryHud?.onAnswer(answer.gained, answer.state.streak, MasteryProgressRepository.totalCups(requireContext()))
        // Pencere seviyeyi değiştirdi (artış ya da iniş): kalan sorular tur sonunu beklemeden yeni seviyeden.
        val remaining = operations.size - currentIndex - 1
        if (answer.levelChanged && remaining > 0) {
            val level = session.level
            operations = operations.take(currentIndex + 1) +
                session.unit.round(level, remaining)
        }
    }

    /**
     * Tur sonunda klavye açık kalmasın: sonuç paneli ve lig ekranı klavyenin altında kalıyordu.
     * Körlemede cevap alanı (numberInput) sistem klavyesiyle yazılıyor; odak da bırakılıyor.
     */
    private fun hideMasteryKeyboard() {
        val b = _binding ?: return
        val imm = context?.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
            as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(b.numberInput.windowToken ?: b.root.windowToken, 0)
        b.numberInput.clearFocus()
    }

    /** Beş soru bitti: tur işlenir ve ders sonu görünümündeki sonuç paneli açılır. */
    private fun finishMasteryRound() {
        val session = mastery ?: return
        hideMasteryKeyboard()
        val result = session.finish(requireContext()) ?: return
        // Sıralama tur bitince hesaplanır (tur başı ↔ şimdi); ekran sonuç paneli sayınca açılır.
        val climb = session.leagueClimb(requireContext())
        masteryResult = MasteryResultPanel.show(
            root = binding.root,
            passed = result.passed,
            correct = session.correctCount,
            gained = session.gainedCups,
            bestStreak = session.bestStreak,
            totalCups = MasteryProgressRepository.totalCups(requireContext()),
            onRevealed = {
                // Sıra yükseldiyse (ya da terfi) ilerleme ekranı; terfi kutlaması da orada (bir kez).
                if (isAdded) {
                    com.example.app.mastery.MasteryLeagueClimbScreen.showClimb(requireActivity(), session.unit, climb) {}
                }
            },
        ) {
            // Turlar arası geçiş reklamı ("Devam"; sayma, sıralama ve terfi ekranları bitmiş, düğme ancak
            // onlardan sonra açılıyor). Kapılar derslerle aynı (giriş, Pro / öğretmen, 5 dk aralığı, başlangıç
            // kapısı); reklam yoksa / izin yoksa tur hemen başlar, kapanınca (ya da hata) tur başlar. Pro paneli yok.
            val main = activity as? MainActivity ?: return@show
            main.checkAndShowInterstitialAdIfAllowed(
                "mastery_between_rounds", ignoreReturnFlag = true, showAdSkipAfter = false,
                adType = AnalyticsLogger.AD_TYPE_INTERSTITIAL_MASTERY,
            ) {
                if (!main.isFinishing && !main.isDestroyed) MasteryDialogs.startRound(main, session.unit, source = "continue")
            }
        }
    }

    /** Çıkış düğmesi / geri tuşu: son soru cevaplandıysa tur sayılır, yoksa yalnızca bırakılmış olur. */
    private fun leaveMastery() {
        val session = mastery ?: return
        if (lessonStarted) {
            if (session.answered >= operations.size) session.finish(requireContext()) else session.quit(requireContext())
        }
        closeFragment()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun controlButtonAnim() {
        controlButtonListener = View.OnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    com.example.app.homework.DepthPress.down(v)
                    true
                }

                // Kayınca basılı durum ve göçme birlikte değişsin (bkz. DepthPress.move).
                MotionEvent.ACTION_MOVE -> {
                    com.example.app.homework.DepthPress.move(v, event)
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    // Önce çıksın: hızlı çift dokunuşta ve çevrimdışıyken de düğme aşağıda kalmasın.
                    com.example.app.homework.DepthPress.up(v)
                    val currentTime = System.currentTimeMillis()
                    if (currentTime - lastClickTime >= 100) {
                        lastClickTime = currentTime

                        // Son sorudan sonra (ders kapanırken) gelen dokunuş: soru kalmadı, yok say.
                        // Sürüm 21'de operations[currentIndex] burada listenin dışına çıkıp çöktü
                        // (Crashlytics, 08.11.2026: "Index 1 out of bounds for length 1").
                        if (currentIndex !in operations.indices) return@OnTouchListener true

                        // Tıklama işlemini gerçekleştir (cevabı tek kez hesapla)
                        hasSubmittedAnyAnswer = true
                        val isCorrect = stepAnswerAlgorithm()
                        logAnswerEvent(isCorrect)
                        recordRuleStats(isCorrect)
                        recordMasteryAnswer(isCorrect)
                        // Ustalık turunda çubuk yanlışta kızarmıyor.
                        updateProgressBar(isCorrect || isMasteryMode)
                        
                        if (globalPartId == 9) {
                            val winDelta = lessonItem.cupWinDelta ?: 10
                            val lossDelta = lessonItem.cupLossDelta ?: 30
                            submitCupResultOnce(if (isCorrect) winDelta else -lossDelta)
                            logCupRaceResultOnce(
                                if (isCorrect) AnalyticsLogger.CUP_RESULT_WIN
                                else AnalyticsLogger.CUP_RESULT_LOSS,
                            )
                            showResultPanel(isCorrect)
                            controlNumber = 0
                            binding.numberInput.setText("")
                            return@OnTouchListener true
                        }
                        
                        showResultPanel(isCorrect)
                        controlNumber = 0
                        binding.numberInput.setText("")
                    }
                    true
                }

                else -> false
            }
        }
        controlButton.setOnTouchListener(controlButtonListener)
    }
    //Sorudaki sayıları gösterir
    private fun showCurrentOperation() {
        if (operations.isEmpty()) {
            Log.e("AbacusFragment", "Operations list is empty")
            return
        }

        if (lessonItem.blindingMultiplication == true || lessonItem.isMultiplication == true) {
            if (currentIndex < operations.size) {
                val currentOperation = operations[currentIndex] as MathOperation
                // Ustalık çarpması: cevap süresi soru görününce başlar (hedef süre, hızlı tırmanış).
                mastery?.onPromptShown()
                currentOperation.firstNumber?.let { number ->
                    firstNumberText2.text = number.toString()
                }

                currentOperation.operator?.let { op ->
                    operatorText.text = op
                }

                currentOperation.secondNumber?.let { number ->
                    secondNumberText.text = number.toString()
                }
            }
        }
        else{
            if (currentIndex < operations.size) {
                val currentOperation = operations[currentIndex]
                when (currentOperation) {
                    is List<*> -> {
                        mastery?.let { lessonItem.timePeriod = it.beginQuestion() }
                        @Suppress("UNCHECKED_CAST")
                        startShowingSequence(currentOperation as List<Int>)
                    }
                    is Int -> {
                        // Eğer operations bir Int listesi ise, direkt olarak sequence olarak göster
                        startShowingSequence(operations as List<Int>)
                    }
                    is MathOperation -> {
                        currentOperation.firstNumber?.let { number ->
                            numberText.text = number.toString()
                        }
                    }
                }
            }
        }
    }
    private fun setupSkipStepButton() {
        LessonSideButtons.setupSkip(binding.skipStepButton) { skipToNextSequenceNumber() }
    }

    /**
     * Kupa sonucunu tur başına bir kez bildirir.
     *
     * Kupa alanı seçimi üç çağrı yerinde birebir aynı if-else zinciriyle tekrarlanıyordu;
     * artık tek yerde. Miktarı sunucu hesaplıyor (bkz. [CupScoreService]), buradan yalnızca
     * işaret ve hangi yol olduğu gidiyor.
     */
    private fun submitCupResultOnce(delta: Int) {
        if (cupResultSubmitted) return
        cupResultSubmitted = true
        when {
            lessonItem.isMultiplication == true && lessonItem.isBlinding == true ->
                GlobalValues.pendingBlindingImpactCupDelta = delta
            lessonItem.isMultiplication == true ->
                GlobalValues.pendingImpactCupDelta = delta
            lessonItem.isExtraction == true && lessonItem.isBlinding == true ->
                GlobalValues.pendingBlindingExtractionCupDelta = delta
            lessonItem.isExtraction == true ->
                GlobalValues.pendingExtractionCupDelta = delta
            lessonItem.isBlinding == true ->
                GlobalValues.pendingBlindingCupDelta = delta
            else ->
                GlobalValues.pendingCupDelta = delta
        }
        BadgePrecalcHelper.executeCupDeltaUpdateAsync(lessonItem)
    }

    private fun setupQuitButton() {
        binding.quitButton.setOnClickListener {
            if (isMasteryMode) {
                leaveMastery()
                return@setOnClickListener
            }
            if (isDailyQuestionMode && lessonStarted) {
                handleDailyQuestionWrongAnswer()
                return@setOnClickListener
            }
            // cupResultSubmitted: cevabını verip ekranı kapatan kullanıcı "terk etti"
            // sayılmamalı — ne ikinci kez kupa kaybetmeli ne de ikinci kez enerji ödemeli.
            if (globalPartId == 9 && lessonStarted && !cupResultSubmitted) {
                submitCupResultOnce(-(lessonItem.cupLossDelta ?: 30))
                logCupRaceResultOnce(AnalyticsLogger.CUP_RESULT_QUIT)
                spendCupEnergy(AnalyticsLogger.ENERGY_SPEND_CUP_QUIT)
            }
            closeFragment()
        }
    }

    private fun setupBackPressHandler() {
        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if ((activity as? MainActivity)?.isTeacherSelectingQuestionToSend() == true) return

                    val rulesFragment = childFragmentManager.findFragmentByTag("rules_fragment")
                    if (rulesFragment is RulesFragment && rulesFragment.isVisible) {
                        rulesFragment.closeWithAnimation()
                        return
                    }
                    if (isMasteryMode) {
                        leaveMastery()
                        return
                    }
                    if (isDailyQuestionMode && lessonStarted) {
                        handleDailyQuestionWrongAnswer()
                        return
                    }
                    // cupResultSubmitted: cevabını verip ekranı kapatan kullanıcı "terk etti"
                    // sayılmamalı — ne ikinci kez kupa kaybetmeli ne de ikinci kez enerji ödemeli.
                    if (globalPartId == 9 && lessonStarted && !cupResultSubmitted) {
                        submitCupResultOnce(-(lessonItem.cupLossDelta ?: 30))
                        logCupRaceResultOnce(AnalyticsLogger.CUP_RESULT_QUIT)
                        spendCupEnergy(AnalyticsLogger.ENERGY_SPEND_CUP_QUIT)
                    }
                    closeFragment()
                }
            },
        )
    }
    /** Kapanış kayması sürüyor mu; ikinci bir çıkış hareketi araya girmesin. */
    private var isBlindingClosing = false

    /** [finishLesson] bir kez çalışsın; ikinci çağrı ikinci bir sonuç ekranı açmasın. */
    private var lessonFinishStarted = false

    /** Kapanış kaymasının süresi; [AbacusFragment] ve çizimlerle aynı. */
    private val blindingDismissSlideMs = 400L

    private fun closeFragment() {
        // Fragment zaten kaldırılmışsa çık.
        //
        // Buraya iki yoldan birden gelinebiliyor: kullanıcının çıkış/geri hareketi ve sonuç
        // panelinin kapanış animasyonunun bitiş geri çağrısı. Kullanıcı animasyon sürerken
        // (200 ms) çıkarsa fragment önce kalkıyor, sonra geri çağrı çalışıyor ve
        // `parentFragmentManager` "fragment manager'a bağlı değil" diye patlıyordu.
        if (!isAdded || isBlindingClosing) return

        // Ustalık turu ders sonu harita dönüşüne girmiyor: yalnızca katman kayarak kalkıyor.
        if (isMasteryMode) {
            isBlindingClosing = true
            (activity as? MainActivity)?.finishMasteryOverlay(this)
                ?: parentFragmentManager.popBackStack()
            return
        }

        if (isDailyQuestionMode) {
            (activity as? MainActivity)
                ?.finishTasksOverlayAnimated("dailyQuestion.close", fromDailyQuestion = true)
                ?: parentFragmentManager.popBackStack()
            return
        }
        if (globalPartId == 9) {
            parentFragmentManager.setFragmentResult("cupModeResult", android.os.Bundle())
            parentFragmentManager.popBackStack()
            return
        }

        // Ekran sola kayarak kapanıyor ([AbacusFragment.closeFragment] ile aynı çözüm).
        //
        // Pop'un kendi animasyonu burada işe yaramıyor: [performBlindingDismiss] hemen
        // ardından `executePendingTransactions` ile pop'u senkron yapıyor ve
        // `prepareMapReturnAfterLessonClaim` konteyneri GONE'a çekiyor — ikisi de animasyonu
        // öldürüyor. Bu yüzden view elle kaydırılıyor, harita dönüşü de kayma bitince
        // başlıyor.
        val rootView = view
        if (rootView == null) {
            performBlindingDismiss()
            return
        }
        isBlindingClosing = true
        binding.quitButton.isEnabled = false
        rootView.animate().cancel()
        rootView.animate()
            .translationX(-resources.displayMetrics.widthPixels.toFloat() * RtlSupport.endSign(rootView))
            .setDuration(blindingDismissSlideMs)
            .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
            .withEndAction { if (isAdded) performBlindingDismiss() }
            .start()
    }

    /** [closeFragment] kayma animasyonu bittikten sonra: haritaya dönüş akışı. */
    private fun performBlindingDismiss() {
        val main = activity as? MainActivity
        val fm = parentFragmentManager
        if (fm.backStackEntryCount > 0) {
            fm.popBackStack()
            fm.executePendingTransactions()
        } else if (isAdded) {
            fm.beginTransaction()
                .setCustomAnimations(R.anim.queue_screen_in, R.anim.queue_screen_out)
                .remove(this@BlindingLessonFragment)
                .commitNowAllowingStateLoss()
        }
        main?.prepareMapReturnAfterLessonClaim()
        // Yarıda bırakma da türü LESSON olan bir item'dan haritaya dönüş sayılır.
        // Derse girerken yakalanan lessonItem kullanılıyor (global index aramasına güvenilmiyor).
        main?.finalizeMapReturnAfterLessonClaim(
            "BlindingLessonFragment.quit",
            isLessonTypeReturn = ::lessonItem.isInitialized &&
                lessonItem.type == LessonItem.TYPE_LESSON,
            // Ders yarıda bırakıldı: ardından rozet/sandık gelmeyecek, zemin reklam
            // kontrolü için boşuna kalkmasın.
            rewardScreensPossible = false,
        )
    }
    private fun rulesBookButtonClick() {
        rulesBookButton.setOnClickListener {
            openRulesBook()
        }
    }

    private fun rulesPanelButtonClick() {
        rulesPanelButton.setOnClickListener {
            onRulesPanelButtonClicked()
        }
    }

    private fun onRulesPanelButtonClicked() {
        updateActiveRulesPanelTable()
        if (usesRulesTablePicker() && !hasRulesPanelContentToShow()) {
            closeHintIfVisible()
            openRulesBook()
            return
        }
        toggleRulesPanelTable()
    }

    private fun hasRulesPanelContentToShow(): Boolean = rulesPanel.hasContentToShow()

    private fun isRulesPanelVisible(): Boolean = rulesPanel.isVisible

    private fun closeRulesPanelIfOpen() = rulesPanel.closeIfOpen()

    private fun closeHintIfVisible() {
        if (isHintVisible) {
            hideHint()
        }
    }

    private fun updateActiveRulesPanelTable() {
        if (usesRulesTablePicker()) return
        if (isMasteryMode) {
            rulesPanel.activeTable = masteryRulesTable
            return
        }
        val index = lessonItem.mapFragmentIndex ?: return
        rulesPanel.activeTable = when {
            index > 30 && globalPartId == 1 -> LessonRulesPanel.Table.BEAD
            index > 24 && globalPartId == 1 -> LessonRulesPanel.Table.TEN
            index > 17 && globalPartId == 1 -> LessonRulesPanel.Table.TEN_FIVE
            index >= 12 && globalPartId == 1 -> LessonRulesPanel.Table.FIVE
            index > 10 && globalPartId == 2 -> LessonRulesPanel.Table.TEN_EXTRACTION
            index > 5 && globalPartId == 2 -> LessonRulesPanel.Table.FIVE
            else -> LessonRulesPanel.Table.NONE
        }
    }

    private fun applyRulesTableSelection(selection: RulesFragment.RulesTableSelection) {
        rulesPanel.select(selection)
        showActiveRulesPanelTable()
    }

    private fun hideAllRulesPanelTables() = rulesPanel.hideAll()

    /** 5'li tablonun başlığı çıkarma diliyle mi; ders sırası bilinmiyorsa null (başlık değişmez). */
    private fun rulesPanelFiveIsSubtraction(): Boolean? {
        mastery?.let { return com.example.app.mastery.MasteryRulesTable.fiveIsSubtraction(it.unit) }
        val index = lessonItem.mapFragmentIndex ?: return null
        return (globalPartId == 2 && index > 5) || globalPartId == 5
    }

    private fun showActiveRulesPanelTable() {
        closeHintIfVisible()
        rulesPanel.show()
    }

    private fun toggleRulesPanelTable() = rulesPanel.toggle(::showActiveRulesPanelTable)

    private fun rulesBookVisibility() {
        if (usesRulesTablePicker()) {
            rulesBookButton.visibility = View.VISIBLE
            rulesPanelButton.visibility = View.VISIBLE
            return
        }
    }

    private fun openRulesBook() {
        childFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.slide_down, 0)
            .replace(R.id.rulesFragmentContainer, RulesFragment(), "rules_fragment")
            .commit()
        rulesBookSetup()
        changeRulesTableText()
    }

    private fun rulesBookSetup() {
        childFragmentManager.executePendingTransactions()
        val rulesFragment = childFragmentManager.findFragmentByTag("rules_fragment") as? RulesFragment


        if (usesRulesTablePicker()) {
            rulesBookButton.visibility = View.VISIBLE
            rulesPanelButton.visibility = View.VISIBLE
            LessonRulesPanel.enableTablePicker(rulesFragment) { selection ->
                applyRulesTableSelection(selection)
            }
        } else {
            rulesFragment?.setRulesTablePickerEnabled(false)
            rulesFragment?.setOnRulesTableSelectedListener(null)
        }
        applyRulesDividersVisibility(rulesFragment)
        if (!usesRulesTablePicker()) {
            updateActiveRulesPanelTable()
        }
        if(rulesPartId == 5 || rulesPartId == 8 || (isDailyQuestionMode && dailyQuestionPartId == 2)){
            rulesFragment?.setActiveRulesContentSection(RulesFragment.RulesContentSection.EXTRACTION)
            rulesFragment?.updateExtractionFiveRuleTableVisibility(View.VISIBLE)
            rulesFragment?.updateTenRuleExtractionTableLayout(View.VISIBLE)
            rulesFragment?.updateBeadRuleExtractionTableLayout(View.VISIBLE)
        }
        // p3 ustalığı: abaküslü çarpma maratonunun (AbacusFragment) kitabıyla aynı içerik.
        if(rulesPartId == 6 || (isMasteryMode && rulesPartId == 3) || (isDailyQuestionMode && (dailyQuestionPartId == 1 || dailyQuestionPartId == 3))){
            rulesFragment?.setActiveRulesContentSection(RulesFragment.RulesContentSection.ADDITION)
            rulesFragment?.updateFiveRuleTableVisibility(View.VISIBLE)
            rulesFragment?.updateTenRuleFiveTableVisibility(View.VISIBLE)
            rulesFragment?.updateTenRuleTableVisibility(View.VISIBLE)
            rulesFragment?.updateBeadRuleTableVisibility(View.VISIBLE)
            rulesFragment?.updateRulesDividerVisibilities(View.VISIBLE, View.VISIBLE, View.VISIBLE)
            rulesFragment?.updateMultiplicationTablesVisibility(View.VISIBLE)
            Log.d("kol","work")
        }
    }

    private fun applyRulesDividersVisibility(rulesFragment: RulesFragment?) {
        if (usesRulesTablePicker()) {
            rulesFragment?.updateRulesDividerVisibilities(View.VISIBLE, View.VISIBLE, View.VISIBLE)
            return
        }
        val index = lessonItem.mapFragmentIndex ?: return
        val (view1, view2, view3) = when {
            globalPartId == 1 && index > 11 -> Triple(
                if (index > 17) View.VISIBLE else View.INVISIBLE,
                if (index > 24) View.VISIBLE else View.INVISIBLE,
                if (index > 30) View.VISIBLE else View.INVISIBLE
            )
            globalPartId == 2 && index in 11..15 -> Triple(
                View.VISIBLE,
                View.VISIBLE,
                View.INVISIBLE
            )
            globalPartId == 2 && index in 16..20 -> Triple(
                View.VISIBLE,
                View.VISIBLE,
                View.VISIBLE
            )
            else -> Triple(View.INVISIBLE, View.INVISIBLE, View.INVISIBLE)
        }
        rulesFragment?.updateRulesDividerVisibilities(view1, view2, view3)
    }

    private fun changeRulesTableText() {
        val rulesFragment = childFragmentManager.findFragmentByTag("rules_fragment") as? RulesFragment
        rulesFragment?.applyRulesTableHeaderTexts(rulesPartId == 2)
    }


    private fun playSound(soundResId: Int, volume: Float = 1f) {
        val prefs = requireContext().getSharedPreferences("AppPrefs", android.content.Context.MODE_PRIVATE)
        if (!prefs.getBoolean("sound_enabled", true)) return
        mediaPlayer?.release() // Önceki sesi serbest bırak
        mediaPlayer = MediaPlayer.create(requireContext(), soundResId)
        mediaPlayer?.setVolume(volume, volume)
        mediaPlayer?.start()
    }

    @SuppressLint("ClickableViewAccessibility", "MissingInflatedId")
    private fun showResultPanel(isCorrect: Boolean) {
        // Eğer dialog zaten gösteriliyorsa, yeni dialog oluşturma
        if (resultDialog?.isShowing == true) {
            return
        }


        if (isCorrect) {
            // Doğru cevap durumu

            correctAnswer++
            playSound(R.raw.correct_answer_sound, volume = 0.3f)

            if (currentIndex == operations.size - 1 && correctAnswer == totalQuestions) {
                lottieView.visibility = View.VISIBLE
                lottieView.playAnimation()
            }
            correctPanel.translationY = resultPanelHiddenY(correctPanel)
            correctPanel.visibility = View.VISIBLE
            correctPanel.alpha = 0f

            // Overlay'i görünür yap
            binding.root.findViewById<View>(R.id.overlay).visibility = View.VISIBLE

            controlButton.isClickable = false
            controlButton.isFocusable = false
            controlButton.setOnTouchListener(null)

            isResultPanelAnimating = true

            correctPanel.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(200)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction {
                    isResultPanelAnimating = false
                }
                .start()

            // Geri tuşu dinleyicisi
            correctPanel.findViewById<Button>(R.id.continueButton)
                .setOnTouchListener { v, event ->
                    if (isResultPanelAnimating) return@setOnTouchListener true
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            com.example.app.homework.DepthPress.down(v)
                            true
                        }

                        // Kayınca basılı durum ve göçme birlikte değişsin (bkz. DepthPress.move).
                        MotionEvent.ACTION_MOVE -> {
                            com.example.app.homework.DepthPress.move(v, event)
                            true
                        }

                        MotionEvent.ACTION_CANCEL -> {
                            com.example.app.homework.DepthPress.up(v)
                            true
                        }

                        MotionEvent.ACTION_UP -> {
                            if (globalPartId == 9) {
                                com.example.app.homework.DepthPress.up(v)
                                binding.root.findViewById<View>(R.id.overlay).visibility = View.GONE
                                correctPanel.animate()
                                    .translationY(resultPanelHiddenY(correctPanel))
                                    .setDuration(200)
                                    .setInterpolator(AccelerateInterpolator())
                                    .withEndAction {
                                        correctPanel.visibility = View.GONE
                                        finishLessonAfterLastQuestion()
                                    }
                                    .start()
                                return@setOnTouchListener true
                            }
                            if (isResultPanelAnimating) return@setOnTouchListener true
                            isResultPanelAnimating = true
                            val willFinishLesson = currentIndex + 1 > operations.size - 1
                            if (isDailyQuestionMode && willFinishLesson) {
                                v.isEnabled = false
                                addExitTouchBlocker()
                            }
                            currentIndex++
                            com.example.app.homework.DepthPress.up(v)
                            binding.root.findViewById<View>(R.id.overlay).visibility = View.GONE

                            binding.root.postDelayed({
                                if (isAdded) {
                                    controlButton.isClickable = true
                                    controlButton.isFocusable = true
                                    controlButtonListener?.let { listener ->
                                        controlButton.setOnTouchListener(listener)
                                    }
                                }
                            }, 200)

                            correctPanel.animate()
                                .translationY(resultPanelHiddenY(correctPanel))
                                .setDuration(200)
                                .setInterpolator(AccelerateInterpolator())
                                .withEndAction {
                                    correctPanel.visibility = View.GONE
                                    isResultPanelAnimating = false
                                }
                                .start()
                            if(lessonItem.isBlinding == null){
                                resetAbacus()
                            }
                            if (currentIndex <= operations.size - 1) {
                                showCurrentOperation()
                            } else {
                                finishLesson()
                            }
                            true
                        }

                        MotionEvent.ACTION_CANCEL -> {
                            v.animate()
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(120)
                                .setInterpolator(AccelerateDecelerateInterpolator())
                                .start()
                            true
                        }

                        else -> false
                    }
                }
        } else {
            // Yanlış cevap durumu
            playSound(R.raw.incorrect_answer_sound)
            incorrectPanel.translationY = resultPanelHiddenY(incorrectPanel)
            incorrectPanel.visibility = View.VISIBLE
            incorrectPanel.alpha = 0f
            bindReviewButton()
            binding.root.findViewById<View>(R.id.overlay).visibility = View.VISIBLE

            controlButton.isClickable = false
            controlButton.isFocusable = false
            controlButton.setOnTouchListener(null)

            isResultPanelAnimating = true

            incorrectPanel.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(200)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction {
                    isResultPanelAnimating = false
                }
                .start()

            incorrectPanel.findViewById<Button>(R.id.okayButton)
                .setOnTouchListener { v, event ->
                    if (isResultPanelAnimating) return@setOnTouchListener true
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            com.example.app.homework.DepthPress.down(v)
                            true
                        }

                        // Kayınca basılı durum ve göçme birlikte değişsin (bkz. DepthPress.move).
                        MotionEvent.ACTION_MOVE -> {
                            com.example.app.homework.DepthPress.move(v, event)
                            true
                        }

                        MotionEvent.ACTION_CANCEL -> {
                            com.example.app.homework.DepthPress.up(v)
                            true
                        }

                        MotionEvent.ACTION_UP -> {
                            // "Birlikte bakalım mı?" balonu bu yanlışa ait: panel kapanırken o da kapansın.
                            reviewNudge?.hide()
                            if (globalPartId == 9) {
                                com.example.app.homework.DepthPress.up(v)
                                binding.root.findViewById<View>(R.id.overlay).visibility = View.GONE
                                incorrectPanel.animate()
                                    .translationY(resultPanelHiddenY(incorrectPanel))
                                    .setDuration(200)
                                    .setInterpolator(AccelerateInterpolator())
                                    .withEndAction {
                                        // Animasyon fragment kapandıktan sonra da bitebilir.
                                        if (!isAdded || _binding == null) return@withEndAction
                                        incorrectPanel.visibility = View.GONE
                                        showLessonResultFalse()
                                    }
                                    .start()
                                return@setOnTouchListener true
                            }
                            if (isDailyQuestionMode) {
                                v.isEnabled = false
                                addExitTouchBlocker()
                                com.example.app.homework.DepthPress.up(v)
                                binding.root.findViewById<View>(R.id.overlay).visibility = View.GONE
                                incorrectPanel.animate()
                                    .translationY(resultPanelHiddenY(incorrectPanel))
                                    .setDuration(200)
                                    .setInterpolator(AccelerateInterpolator())
                                      .withEndAction {
                                          incorrectPanel.visibility = View.GONE
                                          finishLesson(isWrongDailyQuestion = true)
                                      }
                                    .start()
                                return@setOnTouchListener true
                            }
                            if (isRacePanelLesson()) {
                                com.example.app.homework.DepthPress.up(v)
                                binding.root.findViewById<View>(R.id.overlay).visibility = View.GONE
                                incorrectPanel.animate()
                                    .translationY(resultPanelHiddenY(incorrectPanel))
                                    .setDuration(200)
                                    .setInterpolator(AccelerateInterpolator())
                                      .withEndAction {
                                          incorrectPanel.visibility = View.GONE
                                          finishLesson(isWrongRaceLesson = true)
                                      }
                                    .start()
                                return@setOnTouchListener true
                            }
                            if (isResultPanelAnimating) return@setOnTouchListener true
                            isResultPanelAnimating = true
                            currentIndex++
                            com.example.app.homework.DepthPress.up(v)
                            binding.root.findViewById<View>(R.id.overlay).visibility = View.GONE

                            binding.root.postDelayed({
                                if (isAdded) {
                                    controlButton.isClickable = true
                                    controlButton.isFocusable = true
                                    controlButtonListener?.let { listener ->
                                        controlButton.setOnTouchListener(listener)
                                    }
                                }
                            }, 700)

                            incorrectPanel.animate()
                                .translationY(resultPanelHiddenY(incorrectPanel))
                                .setDuration(200)
                                .setInterpolator(AccelerateInterpolator())
                                .withEndAction {
                                    incorrectPanel.visibility = View.GONE
                                    isResultPanelAnimating = false
                                }
                                .start()
                            if(lessonItem.isBlinding == null){
                                resetAbacus()
                            }
                            if (currentIndex <= operations.size - 1) {
                                showCurrentOperation()
                            } else {
                                finishLesson()
                            }
                            true
                        }

                        MotionEvent.ACTION_CANCEL -> {
                            v.animate()
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(120)
                                .setInterpolator(AccelerateDecelerateInterpolator())
                                .start()
                            true
                        }

                        else -> false
                    }
                }
        }
    }

    private fun updateProgressBar(isCorrect: Boolean) {
        val fill = requireView().findViewById<View>(R.id.progressBarFill)
        val empty = requireView().findViewById<View>(R.id.progressBarEmpty)

        val startWeight = (fill.layoutParams as LinearLayout.LayoutParams).weight
        val endWeight = (currentIndex + 1).toFloat() / operations.size

        // Renkler: yeşil -> sarı -> yeşil
        val colorGreen = Color.parseColor("#7CFC00")    // Yeşil
        val colorYellow = Color.parseColor("#FFFF99")    // Açık sarı
        val colorDarkRed = Color.parseColor("#990000")

        if (isCorrect) {

            val animator = ValueAnimator.ofFloat(startWeight, endWeight)
            animator.duration = 700
            animator.interpolator = DecelerateInterpolator()

            animator.addUpdateListener { animation ->
                val value = animation.animatedValue as Float
                (fill.layoutParams as LinearLayout.LayoutParams).weight = value
                (empty.layoutParams as LinearLayout.LayoutParams).weight = 1 - value
                fill.requestLayout()
                empty.requestLayout()

                // Renk geçişi: ilk yarıda yeşilden sarıya, ikinci yarıda sarıdan yeşile
                val fraction = (value - startWeight) / (endWeight - startWeight)
                val color = when {
                    fraction <= 0.5f -> {
                        // İlk yarı: turuncu -> açık sarı
                        ArgbEvaluator().evaluate(fraction * 2, colorGreen, colorYellow) as Int
                    }

                    else -> {
                        // İkinci yarı: açık sarı -> yeşil
                        ArgbEvaluator().evaluate(
                            (fraction - 0.5f) * 2,
                            colorYellow,
                            colorGreen
                        ) as Int
                    }
                }

                // Drawable'ın rengini güncelle
                val background = fill.background
                if (background is GradientDrawable) {
                    background.setColor(color)
                }
            }

            animator.start()
        } else {
            val animator = ValueAnimator.ofFloat(startWeight, endWeight)
            animator.duration = 700
            animator.interpolator = DecelerateInterpolator()

            animator.addUpdateListener { animation ->
                // Weight (genişlik) animasyonu
                val value = animation.animatedValue as Float
                (fill.layoutParams as LinearLayout.LayoutParams).weight = value
                (empty.layoutParams as LinearLayout.LayoutParams).weight = 1 - value
                fill.requestLayout()
                empty.requestLayout()

                // Basit renk geçişi: yeşilden kırmızıya
                val fraction = (value - startWeight) / (endWeight - startWeight)
                val color = ArgbEvaluator().evaluate(fraction, colorGreen, colorDarkRed) as Int

                // Drawable'ın rengini güncelle
                val background = fill.background
                if (background is GradientDrawable) {
                    background.setColor(color)
                }
            }
            animator.start()
        }

    }


    private fun setupAbacusController() {
        // Animasyon süresi varsayılanda (300 ms) bırakılıyor: eskiden sandık (CHEST) türünde
        // 50 ms'ydi ve boncuklar diğer derslerdekinden çok daha hızlı hareket ediyordu.
        abacusController = AbacusBeadController(
            context = requireContext(),
            root = binding.root,
        )
        abacusController.setup()
        abacusController.onValueChanged = {
            // Sıfırlamanın ara değerleri ve dizi dışındaki oynamalar kayda girmez.
            if (flashMarks.isNotEmpty() && !abacusController.isResetInProgress() && flashLog.size < FLASH_LOG_MAX) {
                val v = abacusController.getCurrentValue()
                if (flashLog.lastOrNull() != v) flashLog += v
            }
        }
        abacusSettings?.applyBeadOffsets(abacusController)
        ensureAbacusMetricsIfVisible()
        syncAbacusTouchEnabled()
    }

    private fun syncAbacusTouchEnabled() {
        if (!::abacusController.isInitialized) return
        val abacusVisible = binding.abacusLinear.visibility == View.VISIBLE
        abacusController.setEnabled(abacusVisible)
        if (abacusVisible) {
            ensureAbacusMetricsIfVisible()
        }
    }

    private fun ensureAbacusMetricsIfVisible() {
        if (abacusMetricsInitialized) return
        if (binding.abacusLinear.visibility != View.VISIBLE) return
        binding.abacusLinear.post {
            if (!isAdded || view == null) return@post
            if (abacusMetricsInitialized) return@post
            if (binding.abacusLinear.visibility != View.VISIBLE) return@post
            val ok = abacusController.computeMovementDistancesFromLayout(ratio = 1.0f, force = true)
            if (ok) {
                abacusMetricsInitialized = true
                abacusController.syncStateFromUi()
            }
        }
    }

    private fun resetAbacus() {
        abacusController.reset()
    }

    private fun stepAnswerAlgorithm(): Boolean {
        if (currentIndex !in operations.indices) {
            return false
        }
        val currentOperation = operations[currentIndex]
        return when (currentOperation) {
            is MathOperation -> {
                if (lessonItem.blindingMultiplication == true || lessonItem.isMultiplication == true) {
                    answerNumber = currentOperation.firstNumber?.times(currentOperation.secondNumber!!) ?: 0
                    
                    if (lessonItem.isMultiplication == true && lessonItem.isBlinding != true) {
                        controlNumber = abacusController.getCurrentValue()
                        if (controlNumber == answerNumber) {
                            controlNumber = 0
                            return true
                        } else {
                            fillIncorrectPanelAnswers()
                            controlNumber = 0
                            return false
                        }
                    } else {
                        val inputText = binding.numberInput.text.toString()
                        if (inputText.isNotEmpty()) {
                            try {
                                controlNumber = inputText.toInt()
                                if (controlNumber == answerNumber) {
                                    controlNumber = 0
                                    true
                                } else {
                                    fillIncorrectPanelAnswers()
                                    controlNumber = 0
                                    false
                                }
                            } catch (e: NumberFormatException) {
                                fillIncorrectPanelAnswers()
                                false
                            }
                        } else {
                            fillIncorrectPanelAnswers()
                            false
                        }
                    }
                } else {
                    // Normal MathOperation işlemi
                    false
                }
            }
            is List<*> -> {

                @Suppress("UNCHECKED_CAST")
                val sequence = currentOperation as List<Int>
                val result = sequence.sum()
                answerNumber = result
                if (currentSequenceIndex > 0) {
                    Log.d("dorumula1", controlNumber.toString())
                    val inputText = binding.numberInput.text.toString()
                    if (inputText.isNotEmpty() || lessonItem.isBlinding == null) {
                        Log.d("dorumula3", controlNumber.toString())
                        try {
                            if (lessonItem.isBlinding == true){
                                controlNumber = inputText.toInt()
                            }
                            Log.d("dorumula", controlNumber.toString())
                            if (lessonItem.isBlinding == null) {
                                controlNumber = abacusController.getCurrentValue()
                            }
                            Log.d("dorumula2", controlNumber.toString())
                            if (controlNumber == answerNumber) {
                                controlNumber = 0
                                true
                            } else {
                                fillIncorrectPanelAnswers()
                                controlNumber = 0
                                false
                            }
                        } catch (e: NumberFormatException) {
                            fillIncorrectPanelAnswers()
                            false
                        }
                    } else {
                        fillIncorrectPanelAnswers()
                        false
                    }
                } else {
                    fillIncorrectPanelAnswers()
                    false
                }
            }
            else -> false
        }
    }
    /**
     * Cevabı GA4'e yazar ([AnalyticsLogger.logLessonAnswer]). Kontrol dinleyicisinden, cevap kutusu /
     * abaküs temizlenmeden çağrılmalı. Cevap bu ekranda ya abaküsten ya klavyeden gelir; yanlışta
     * abaküs değeri [lastWrongAnswer]'da ([controlNumber] denetimde sıfırlanıyor). Kutu boşken ya da
     * akan sayılar daha başlamadan basıldıysa cevap yok sayılır ("bos"): o anda [controlNumber]'daki
     * 0 çocuğun yazdığı bir sayı değil.
     */
    private fun logAnswerEvent(isCorrect: Boolean) {
        // Ustalık turunun cevabı oturumdan yazılıyor ([recordMasteryAnswer]).
        if (!isLessonSuccessRateScope()) return
        val operation = operations.getOrNull(currentIndex) ?: return
        val fromAbacus = if (operation is MathOperation) {
            lessonItem.isMultiplication == true && lessonItem.isBlinding != true
        } else {
            lessonItem.isBlinding == null
        }
        val given = when {
            isCorrect -> answerNumber
            operation is List<*> && currentSequenceIndex == 0 -> null
            fromAbacus -> lastWrongAnswer
            else -> binding.numberInput.text.toString().toIntOrNull()
        }
        AnalyticsLogger.logLessonAnswer(
            lessonId = lessonItem.stableId,
            step = lessonItem.currentStep,
            questionNo = currentIndex + 1,
            isCorrect = isCorrect,
            expected = answerNumber,
            given = given,
        )
    }

    private fun isRacePanelLesson(): Boolean = lessonItem.raceBusyLevel != null

    private fun raceLessonPassed(): Boolean =
        totalQuestions > 0 && correctAnswer == totalQuestions

    /**
     * Son soru (ya da dersi bitiren yanlış cevap) sonrası sonuç akışını başlatır.
     *
     * Eskiden önce ders sonu anketi ([QuestionPanelFragment]) açılıyor, aşağıdaki dallar anket
     * kapanınca çalışıyordu. Anket artık yalnızca tutorial sonunda var
     * ([TutorialQuestionPanelFragment]); buradan doğrudan sonuca geçiliyor.
     *
     * Anket araya girerken bu fragment gizleniyordu, ikinci bir dokunma buraya ulaşamıyordu.
     * Artık öyle bir kalkan yok; ikinci çağrı ikinci bir sonuç ekranı açmasın diye kapı var.
     */
    private fun finishLesson(
        isWrongDailyQuestion: Boolean = false,
        isWrongRaceLesson: Boolean = false
    ) {
        if (!isAdded || lessonFinishStarted) return
        lessonFinishStarted = true

        releaseLaunchTouchBlocker()
        try {
            if (::runnable.isInitialized) {
                handler.removeCallbacks(runnable)
            }
        } catch (e: Exception) {}

        if (isWrongDailyQuestion) {
            handleDailyQuestionWrongAnswer()
        } else if (isWrongRaceLesson) {
            showLessonResultFalse()
        } else {
            finishLessonAfterLastQuestion()
        }
    }

    private fun finishLessonAfterLastQuestion() {
        if (isMasteryMode) {
            finishMasteryRound()
            return
        }
        when {
            isDailyQuestionMode -> handleDailyQuestionLessonComplete()
            // Kupa modu: doğru tamamlandı — +5 delta bırak ve kapat
            globalPartId == 9 -> {
                // Delta ve Firestore yazma işlemi controlButtonListener'da optimistic UI olarak zaten yapıldı.
                closeFragment()
            }
            isRacePanelLesson() || (lessonItem.type == LessonItem.TYPE_CHEST && globalPartId !in setOf(4, 5)) -> {
                if (lessonItem.raceBusyLevel == 0) {
                    closeFragment()
                    return
                }
                val successRate = if (totalQuestions > 0) (correctAnswer.toFloat() / totalQuestions.toFloat()) * 100 else 0f
                val (carpan, toplamPuan) = calculateChestScore(successRate, currentTime)
                if (toplamPuan >= ChestTypeProgressHelper.PASS_SCORE) {
                    showChestResult(carpan, toplamPuan)
                } else {
                    showLessonResultFalse(true)
                }
            }
            globalPartId in setOf(4, 5) -> {
                // Başarı oranını hesapla
                val successRate = if (totalQuestions > 0) (correctAnswer.toFloat() / totalQuestions.toFloat()) * 100 else 0f

                // Eğer başarı %75'ten düşükse başarısız ekranına, değilse sandığa gönder
                if (successRate < 75f) {
                    showLessonResultFalse()
                } else {
                    // Haftalık kart için sandık süresi: Part 4–5 sandıkları ChestResult'a uğramıyor (puan
                    // yok, sonuç LessonResult), süre kaydı burada. Arka planda ve ayrı belgeye; %80 eşiği
                    // LessonMilestones içinde (geçiş eşiği 75, rekor eşiği 80 — bilerek ayrı).
                    if (lessonItem.type == LessonItem.TYPE_CHEST) {
                        LessonMilestones.recordChestRun(
                            globalPartId, lessonItem.stableId, successRate, parseTimeToSeconds(currentTime),
                        )
                    }
                    showLessonResult()
                }
            }
            else -> showLessonResult()
        }
    }

    private fun lessonResultArgs(isChestFailure: Boolean = false): Bundle {
        val successRate = if (totalQuestions > 0) {
            (correctAnswer.toFloat() / totalQuestions.toFloat()) * 100
        } else {
            0f
        }
        val dersPuani = (successRate * 5f).toInt()
        return Bundle().apply {
            putInt("correctAnswers", correctAnswer)
            putInt("totalQuestions", totalQuestions)
            putFloat("successRate", successRate)
            putInt("dersPuani", dersPuani)
            putBoolean("isChestFailure", isChestFailure)
            putLong("questionElapsedMs", System.currentTimeMillis() - questionSessionStartMs)
            // Tip bilgisi burada kesin; sonuç ekranında GlobalLessonData listesi asenkron
            // yenilenmiş olabildiği için indeks aramasına güvenilmiyor.
            putBoolean("isLessonTypeItem", lessonItem.type == LessonItem.TYPE_LESSON)
        }
    }

    /**
     * Kupa modunda (bölüm 9) can harcar ve ölçüme bildirir.
     *
     * Üç çağrı yeri var ve ikisi "yarışı yarıda bıraktı", biri "yanlış cevap verdi" demek.
     * Ayrımı [spendSource] taşıyor: canların çoğu hangi yoldan gidiyor sorusu, duvarın
     * çocuğu nerede vurduğunu söylüyor.
     */
    /**
     * Yarışın sonucunu bir kez bildirir.
     *
     * Cevap verildikten sonra sonuç paneli açıkken geri tuşuna basılırsa bırakma dalı da
     * çalışabiliyor; korumasız bırakılsa aynı yarış hem `loss` hem `quit` sayılır ve bırakma
     * oranı olduğundan yüksek görünürdü.
     */
    private fun logCupRaceResultOnce(result: String) {
        if (cupResultLogged) return
        cupResultLogged = true
        AnalyticsLogger.logCupRaceResult(result, cupModeName(), cupQuestionShape())
    }

    /**
     * Sorunun şekli: kupa aralığı + basamak + sayı adedi + sayılar arası süre.
     *
     * Aynı modda bile soru kupa skoruna göre değişiyor ([CupRuleEngine]); mod tek başına
     * "körleme zor" demekten öteye gitmiyor, hangi şeklin zor olduğunu söylemiyor.
     *
     * Aralık, skorun yüzlüğe yuvarlanmasıyla bulunuyor — tablodaki bütün aralıklar 100 geniş.
     * `CupRuleEngine.resolveConfigs` körleme modunda tabloyu hiç kullanmıyor, aralığı formülle
     * hesaplıyor; yüzlük yuvarlama iki yolda da doğru sonucu veriyor.
     */
    private fun cupQuestionShape(): String {
        val floor = ((GlobalValues.currentLessonOldCupScore ?: 0) / 100) * 100
        return "r${floor}" +
            "_d${lessonItem.cupDigitSize ?: 0}" +
            "_n${lessonItem.cupNumberCount ?: 0}" +
            "_i${lessonItem.timePeriod ?: 0L}"
    }

    /**
     * Kupa modunun ölçüm adı.
     *
     * Sıralama, delta atayan if/else zincirleriyle BİREBİR aynı: körleme birleşimleri önce
     * kontrol ediliyor, yoksa `isBlinding` tek başına eşleşip çarpma/çıkarma modlarını yutar.
     */
    private fun cupModeName(): String = when {
        lessonItem.isMultiplication == true && lessonItem.isBlinding == true -> "blinding_multiplication"
        lessonItem.isMultiplication == true -> "multiplication"
        lessonItem.isExtraction == true && lessonItem.isBlinding == true -> "blinding_extraction"
        lessonItem.isExtraction == true -> "extraction"
        lessonItem.isBlinding == true -> "blinding"
        else -> "normal"
    }

    private fun spendCupEnergy(spendSource: String) {
        val energyManager = (activity as? MainActivity)?.getEnergyManager() ?: return
        energyManager.useEnergy(1)
        AnalyticsLogger.logEnergySpent(
            spendSource = spendSource,
            energyLeft = energyManager.getCurrentEnergy(),
            lessonsThisSession = EnergySessionCounter.bucket(),
            partId = globalPartId,
            lessonId = if (::lessonItem.isInitialized) lessonItem.stableId else null,
        )
    }

    private fun showLessonResultFalse(isChestFailure: Boolean = false) {
        // Sonuç ekranları animasyon/gecikme geri çağrılarından da açılıyor; o sırada
        // fragment kapanmış olabilir. [closeFragment] kendi kapısını koruyor ama buradaki
        // doğrudan transaction'lar da aynı korumaya muhtaç.
        if (!isAdded) return

        // Kupa modu: yanlış yapıldı — -5 delta bırak ve kapat
        if (globalPartId == 9) {
            // Delta ve Firestore yazma işlemi controlButtonListener'da optimistic UI olarak zaten yapıldı.
            spendCupEnergy(AnalyticsLogger.ENERGY_SPEND_CUP_FAIL)
            closeFragment()
            return
        }
        if (lessonItem.raceBusyLevel == 0) {
            closeFragment()
            return
        }
        val lessonResultFalse = LessonResultFalse()
        lessonResultFalse.arguments = lessonResultArgs(isChestFailure)
        parentFragmentManager.beginTransaction()
            .setCustomAnimations(
                R.anim.queue_screen_in,
                R.anim.queue_screen_out,
            )
            .replace(R.id.abacusFragmentContainer, lessonResultFalse)
            .commit()
    }

    private fun showChestResult(carpan: Float, toplamPuan: Int) {
        val chestResultFragment = if (lessonItem.raceBusyLevel != null) {
            ChestFragment()
        } else {
            ChestResult()
        }
        // Başarı oranını hesapla
        val successRate = if (totalQuestions > 0) {
            (correctAnswer.toFloat() / totalQuestions.toFloat()) * 100
        } else {
            0f
        }
        val dersPuani = (successRate * 5f).toInt()
        val worstCupTime = resolveWorstCupTimeFallback()

        val args = Bundle().apply {
            putInt("correctAnswers", correctAnswer)
            putInt("totalQuestions", totalQuestions)
            putFloat("successRate", successRate)
            putString("time", currentTime)
            putInt("dersPuani", dersPuani)
            putInt("worstCupTime", worstCupTime)
            putFloat("carpan", carpan)
            putInt("toplamPuan", toplamPuan)
            putLong("questionElapsedMs", System.currentTimeMillis() - questionSessionStartMs)
        }
        chestResultFragment.arguments = args

        // Yeni fragment'ı abacus container'a ekle
        parentFragmentManager.beginTransaction()
            .setCustomAnimations(
                R.anim.queue_screen_in,
                R.anim.queue_screen_out
            )
            .replace(R.id.abacusFragmentContainer, chestResultFragment)
            .commit()
    }

    private fun parseTimeToSeconds(value: String): Int {
        val parts = value.split(":").map { it.trim() }
        return when (parts.size) {
            2 -> {
                val minutes = parts[0].toIntOrNull() ?: 0
                val seconds = parts[1].toIntOrNull() ?: 0
                minutes * 60 + seconds
            }
            3 -> {
                val hours = parts[0].toIntOrNull() ?: 0
                val minutes = parts[1].toIntOrNull() ?: 0
                val seconds = parts[2].toIntOrNull() ?: 0
                hours * 3600 + minutes * 60 + seconds
            }
            else -> 0
        }
    }

    private fun resolveWorstCupTimeFallback(): Int {
        val fromCurrent = LessonManager.getLessonItem(mapFragmentStepIndex)?.worstCupTime
        if (fromCurrent != null && fromCurrent > 0) return fromCurrent

        val fromTemplate = GlobalLessonData.createLessonItems(GlobalLessonData.globalPartId)
            .getOrNull(mapFragmentStepIndex)
            ?.worstCupTime
        if (fromTemplate != null && fromTemplate > 0) return fromTemplate

        return 240
    }

    private fun calculateChestScore(successRate: Float, timeStr: String): Pair<Float, Int> {
        val dersPuani = (successRate * 5f).toInt()
        val targetTimeSec = parseTimeToSeconds(timeStr)
        val worstCupTime = resolveWorstCupTimeFallback()

        val carpan = if (worstCupTime <= 0) 1f else {
            val rawCarpan = 4f - ((targetTimeSec * 3f) / worstCupTime.toFloat())
            rawCarpan.coerceAtLeast(1f)
        }
        val toplamPuan = kotlin.math.ceil(dersPuani * carpan).toInt()
        return Pair(carpan, toplamPuan)
    }

    private fun isDailyQuestionSessionPeriodValid(): Boolean {
        val sessionKey = dailyQuestionSessionPeriodKey ?: return false
        return sessionKey == DailyQuestionPeriod.currentPeriodKey()
    }

    private fun handleDailyQuestionWrongAnswer() {
        if (!isAdded) return
        val periodKey = dailyQuestionSessionPeriodKey
        if (periodKey.isNullOrEmpty() || !isDailyQuestionSessionPeriodValid()) {
            closeFragment()
            return
        }
        
        AnalyticsLogger.logDailyQuestionResult(
            questionNo = dailyQuestionSlotIndex + 1,
            isCorrect = false,
        )
        DailyQuestionRepository.recordQuestionResult(requireContext(), periodKey, dailyQuestionSlotIndex, isSuccess = false)
        
        DailyQuestionRepository.markPendingDiamondContinue(
            requireContext(),
            periodKey,
            dailyQuestionSlotIndex,
        ) {
            if (!isAdded) return@markPendingDiamondContinue
            DailyQuestionBrokenHeartStore.requestPlayOnNextBind(requireContext(), periodKey)
            closeFragment()
        }
    }

    private fun handleDailyQuestionLessonComplete() {
        if (!isAdded) return
        if (!isDailyQuestionSessionPeriodValid()) {
            closeFragment()
            return
        }
        val periodKey = dailyQuestionSessionPeriodKey ?: run {
            closeFragment()
            return
        }
        
        AnalyticsLogger.logDailyQuestionResult(
            questionNo = dailyQuestionSlotIndex + 1,
            isCorrect = true,
        )
        DailyQuestionRepository.recordQuestionResult(requireContext(), periodKey, dailyQuestionSlotIndex, isSuccess = true)
        
        DailyQuestionRepository.incrementSolvedCount(requireContext(), periodKey) { _ ->
            if (!isAdded) return@incrementSolvedCount
            DailyQuestionBrokenHeartStore.clearBrokenHold116(requireContext(), periodKey)
            closeFragment()
        }
    }

    private fun showLessonResult() {
        // Sonuç ekranları animasyon/gecikme geri çağrılarından da açılıyor; o sırada
        // fragment kapanmış olabilir. [closeFragment] kendi kapısını koruyor ama buradaki
        // doğrudan transaction'lar da aynı korumaya muhtaç.
        if (!isAdded) return

        val lessonResultFragment = LessonResult()
        lessonResultFragment.arguments = lessonResultArgs()
        parentFragmentManager.beginTransaction()
            .setCustomAnimations(
                R.anim.queue_screen_in,
                R.anim.queue_screen_out,
            )
            .replace(R.id.abacusFragmentContainer, lessonResultFragment)
            .commit()
    }
    private fun startShowingSequence(sequence: List<Int>) {
        stopSequencePlayback()
        currentSequence = sequence
        if (currentSequence.isEmpty()) return

        currentSequenceIndex = 0
        isShowingSequence = true
        controlButton.isEnabled = false
        controlButton.setTextColor(resources.getColor(R.color.button_text_disabled, null))

        flashLog.clear()
        flashMarks.clear()
        numberText.text = currentSequence[0].toString()
        markFlashNumber()
        currentSequenceIndex = 1
        handler.postDelayed(showNextNumberRunnable, lessonItem.timePeriod ?: 1000L)
    }

    /** Sonuç panelinin gizliyken durduğu öteleme: gezinme çubuğunun da altında. */
    private fun resultPanelHiddenY(panel: View): Float =
        navBarPanelExtension?.hiddenTranslation(panel) ?: panel.height.toFloat()

    override fun onDestroyView() {
        // Ustalık turu yarıda kaldıysa (ekran kapandı, uygulama kapatıldı) bir kez `quit`; çıkış düğmesi
        // / geri tuşu zaten işlediyse oturum kapalı, ikinci kez atılmaz. Arka plana alma (onStop) turu
        // bitirmiyor: dönünce tur sürer. Yapılandırma değişiminde (döndürme) de bitirilmiyor.
        if (activity?.isChangingConfigurations != true) {
            mastery?.let { if (lessonStarted && !it.isClosed) it.quit(requireContext()) }
        }
        masteryResult?.destroy()
        masteryResult = null
        _binding?.root?.viewTreeObserver?.removeOnGlobalLayoutListener(masteryHudCoverListener)
        masteryHud?.destroy()
        masteryHud = null
        navBarPanelExtension?.detach()
        navBarPanelExtension = null
        if (!hasSubmittedAnyAnswer && ::lessonItem.isInitialized && isLessonSuccessRateScope()) {
            LessonSuccessRateRepository.recordAbandonWithoutAnswer(
                globalPartId,
                mapFragmentStepIndex,
                lessonItem.currentStep,
            )
        }
        stopLearningSessionTracking()
        releaseLaunchTouchBlocker()
        abacusSettings?.detach()
        abacusSettings = null
        // Balonun kendi kapanma zamanlayıcısı var; görünüm giderken bırakılmalı.
        reviewNudge?.hide()
        reviewNudge = null
        super.onDestroyView()
        stopSequencePlayback()
        // Bu fragment'in kendi handler'ına planlanmış tüm gecikmeli işleri iptal et;
        // aksi halde view yok edildikten sonra tetiklenirler.
        handler.removeCallbacksAndMessages(null)
        // View hiyerarşisini bırak (fragment geri yığınında beklerken bellekte kalıyordu).
        _binding = null
    }

    override fun onResume() {
        super.onResume()
        startLearningSessionTracking()
        applyCustomization()
        if (isDailyQuestionMode) {
            binding.root.postDelayed({ releaseLaunchTouchBlocker() }, 320)
        }
    }

    override fun onPause() {
        stopLearningSessionTracking()
        super.onPause()
    }

    /**
     * Applies abacus customization preferences (frame background + bead colours).
     * Called in onResume so changes from [AbacusCustomizationFragment] take effect
     * when the user navigates back.
     */
    private fun applyCustomization() {
        if (_binding == null) return
        binding.abacusContainer.background =
            com.example.app.abacus.AbacusFrameRenderer.buildFrameDrawable(requireContext())
        if (::abacusController.isInitialized) abacusController.refreshAll()
    }

    private fun startLearningSessionTracking() {
        if (learningSessionStartMs == null) {
            learningSessionStartMs = System.currentTimeMillis()
        }
    }

    private fun stopLearningSessionTracking() {
        val startMs = learningSessionStartMs ?: return
        learningSessionStartMs = null
        val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
        val ctx = context ?: return
        if (elapsedMs > 0L) {
            MissionsProgressStore.recordLearningDurationMs(ctx, elapsedMs)
        }
    }

    private fun addExitTouchBlocker() {
        val content = activity?.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (content.findViewWithTag<View>(PRACTICE_TOUCH_BLOCKER_TAG) != null) return
        val blocker = View(requireContext()).apply {
            tag = PRACTICE_TOUCH_BLOCKER_TAG
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            setOnTouchListener { _, _ -> true }
            elevation = 1000f
        }
        content.addView(blocker)
    }

    private fun releaseLaunchTouchBlocker() {
        val content = activity?.findViewById<ViewGroup>(android.R.id.content) ?: return
        content.findViewWithTag<View>(PRACTICE_TOUCH_BLOCKER_TAG)?.let { blocker ->
            content.removeView(blocker)
        }
    }


    
    /**
     * abacusGuideNumber'a göre rehber içeriklerini döndürür
     * @param guideNumber Rehber numarası
     * @return Rehber içerikleri listesi
     */
    
    
    /**
     * Rehber içeriklerini ayarlar
     * @param contents Rehber içerikleri listesi
     */
    fun setGuideContents(contents: List<GuideContent>) {
        guideContentList.clear()
        guideContentList.addAll(contents)
        currentGuideIndex = 0
        
        // Adım göstergesini oluştur
        updateStepIndicator()
        
        // İlk içeriği göster
        if (guideContentList.isNotEmpty()) {
            showGuideContent(0)
        }
    }
    
    /**
     * Adım göstergesini günceller (noktalar)
     */
    private fun updateStepIndicator() {
        val totalSteps = guideContentList.size
        
        // Nokta göstergelerini oluştur
        stepDotsContainer.removeAllViews()
        for (i in 0 until totalSteps) {
            val dotView = TextView(requireContext()).apply {
                text = if (i == currentGuideIndex) "●" else "○"
                textSize = 16f
                setTextColor(android.graphics.Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = if (i < totalSteps - 1) 8.dpToPx() else 0
                }
            }
            stepDotsContainer.addView(dotView)
        }
    }
    
    /**
     * dp değerini px'e çevirir
     */
    private fun Int.dpToPx(): Int {
        return (this * resources.displayMetrics.density).toInt()
    }
    
    /**
     * Bir sonraki rehber içeriğini gösterir
     */
    private fun showNextGuideContent() {
        if (guideContentList.isEmpty() || panelContent.visibility != View.VISIBLE) return

        // Mevcut adımın finishBeadIds'ini kontrol et ve animasyonları çalıştır
        val currentContent = guideContentList[currentGuideIndex]
        currentContent.finishBeadIds?.forEach { beadId ->
            animateGuideBead(beadId)
        }

        // Son adıma geldiysek guide panel'i kapat ve normal ders akışına geç
        if (currentGuideIndex >= guideContentList.size - 1) {
            stopGuideTypewriter()
            // Guide panel'i kapat
            disableGuidePanelMode()
            // Panel'i sola kayarak gizle
            hideGuidePanelWithAnimation()
            setGuideNavButtonsVisibility(View.GONE)
            return
        }

        currentGuideIndex++
        showGuideContent(currentGuideIndex)
    }
    
    private fun setGuideNavButtonsVisibility(visibility: Int) {
        binding.guidePanelInclude.btnBack.visibility = visibility
        binding.guidePanelInclude.btnForward.visibility = visibility
    }

    private fun setupGuideNavButtonListeners() {
        binding.guidePanelInclude.btnBack.setOnClickListener {
            showPreviousGuideContent()
        }
        binding.guidePanelInclude.btnForward.setOnClickListener {
            val content = guideContentList.getOrNull(currentGuideIndex)
            if (content?.requiredClickTarget != null) return@setOnClickListener
            if (content?.waitForRulesTableSelection == true) return@setOnClickListener
            showNextGuideContent()
        }
    }

    /** Guide ilerlemesi yalnızca btnForward ile; overlay/panel tıklaması engellenir. */
    private fun applyGuideForwardBlockOverlay() {
        binding.overlay.setOnTouchListener(null)
        binding.overlay.setOnClickListener { }
        panelContent.setOnClickListener(null)
    }

    /** Adım 3: RulesFragment tıklanabilir, abaküs overlay ile engelli. */
    private fun applyGuideWaitForRulesSelectionOverlay() {
        binding.overlay.visibility = View.VISIBLE
        binding.overlay.isClickable = true
        binding.overlay.isFocusable = true
        binding.overlay.alpha = 0.01f
        binding.overlay.setOnTouchListener { _, _ -> true }
        panelContent.setOnClickListener(null)
        binding.overlay.bringToFront()
        binding.rulesFragmentContainer.bringToFront()
        panelContent.bringToFront()
        binding.guidePanelInclude.btnBack.bringToFront()
        binding.guidePanelInclude.btnForward.bringToFront()
    }



    private fun closeRulesBookIfOpen() {
        val rulesFragment = childFragmentManager.findFragmentByTag("rules_fragment") as? RulesFragment
        if (rulesFragment != null && rulesFragment.isVisible) {
            rulesFragment.closeWithAnimation()
        }
    }

    private fun completeGuideIfWaitingForRulesSelection() {
        val content = guideContentList.getOrNull(currentGuideIndex) ?: return
        if (!content.waitForRulesTableSelection || panelContent.visibility != View.VISIBLE) return
        showNextGuideContent()
    }

    private fun openRulesPanelTableForGuide() {
        updateActiveRulesPanelTable()
        showActiveRulesPanelTable()
        rulesPanelButton.bringToFront()
    }

    private fun handleRequiredClickTarget(content: GuideContent) {
        stopBubbleAnimation()
        content.requiredClickTarget?.elevation = originalTargetElevation
        when (content.requiredClickTarget) {
            rulesBookButton -> openRulesBook()
            rulesPanelButton -> openRulesPanelTableForGuide()
            binding.skipStepButton -> skipToNextSequenceNumber()
        }
        if (content.requiredClickAdvancesGuide) {
            when (content.requiredClickTarget) {
                rulesBookButton -> rulesBookButtonClick()
                rulesPanelButton -> rulesPanelButtonClick()
                binding.skipStepButton -> setupSkipStepButton()
                else -> rulesBookButtonClick()
            }
            showNextGuideContent()
        } else {
            disableGuidePanelMode()
            hideGuidePanelWithAnimation()
            setGuideNavButtonsVisibility(View.GONE)
        }
    }

    private fun applyGuideContentOverlay(content: GuideContent) {
        if (content.requiredClickTarget != null) {
            binding.overlay.visibility = View.VISIBLE
            binding.overlay.isClickable = true
            binding.overlay.isFocusable = true
            binding.overlay.alpha = 0.01f
            content.requiredClickTarget.bringToFront()
            originalTargetElevation = content.requiredClickTarget.elevation
            content.requiredClickTarget.elevation = 15f * resources.displayMetrics.density
            binding.overlay.setOnTouchListener { _, _ -> true }
            panelContent.setOnClickListener(null)
            content.requiredClickTarget.isClickable = true
            content.requiredClickTarget.isFocusable = true
            content.requiredClickTarget.bringToFront()
            content.requiredClickTarget.setOnClickListener {
                handleRequiredClickTarget(content)
            }
        } else if (content.waitForRulesTableSelection) {
            applyGuideWaitForRulesSelectionOverlay()
        } else {
            binding.overlay.visibility = View.VISIBLE
            binding.overlay.isClickable = true
            binding.overlay.isFocusable = true
            binding.overlay.alpha = 0.01f
            applyGuideForwardBlockOverlay()
        }
    }
    
    /**
     * Bir önceki rehber içeriğini gösterir
     */
    private fun showPreviousGuideContent() {
        if (guideContentList.isEmpty() || panelContent.visibility != View.VISIBLE) return
        
        // İlk adımdaysa hiçbir şey yapma
        if (currentGuideIndex == 0) return

        // Geri gidildiğinde backBeadIds (yoksa beadIds) ile boncuk animasyonu
        // Not: finishBeadIds geri gidildiğinde çalıştırılmaz
        val currentContent = guideContentList[currentGuideIndex]
        val beadsOnBack = currentContent.backBeadIds ?: currentContent.beadIds
        beadsOnBack?.let { beadIds ->
            optimizeBeadIdsForReverse(beadIds).forEach { beadId ->
                animateGuideBead(beadId)
            }
        }

        if (currentContent.waitForRulesTableSelection) {
            closeRulesBookIfOpen()
        }

        // Bir önceki adıma git
        currentGuideIndex--
        
        // Önceki adımı göster ama beadIds'ini çalıştırma (çünkü geri dönüşte zaten ters yönde çalıştırdık)
        showGuideContentWithoutBeads(currentGuideIndex)
    }
    
    /**
     * Geri dönüş için boncuk ID'lerini optimize eder
     * Aynı rod'un alt boncuklarından sadece en yüksek numaralı olanı bırakır
     * (Çünkü en yüksek numaralı boncuk zaten tüm boncukları hareket ettirir)
     * @param beadIds Boncuk ID'leri listesi
     * @return Optimize edilmiş boncuk ID'leri listesi
     */
    private fun optimizeBeadIdsForReverse(beadIds: List<String>): List<String> {
        val optimized = mutableListOf<String>()
        val rodGroups = mutableMapOf<String, MutableList<String>>()
        
        // Boncukları rod'lara göre grupla
        beadIds.forEach { beadId ->
            when {
                beadId.startsWith("rod0BottomBead") -> {
                    rodGroups.getOrPut("rod0") { mutableListOf() }.add(beadId)
                }
                beadId.startsWith("rod1BottomBead") -> {
                    rodGroups.getOrPut("rod1") { mutableListOf() }.add(beadId)
                }
                beadId.startsWith("rod2BottomBead") -> {
                    rodGroups.getOrPut("rod2") { mutableListOf() }.add(beadId)
                }
                beadId.startsWith("rod3BottomBead") -> {
                    rodGroups.getOrPut("rod3") { mutableListOf() }.add(beadId)
                }
                beadId.startsWith("rod4BottomBead") -> {
                    rodGroups.getOrPut("rod4") { mutableListOf() }.add(beadId)
                }
                else -> {
                    // Top boncuklar veya diğer boncuklar için direkt ekle
                    optimized.add(beadId)
                }
            }
        }
        
        // Her rod için en yüksek numaralı alt boncuğu ekle
        rodGroups.forEach { (_, beads) ->
            if (beads.isNotEmpty()) {
                // En yüksek numaralı boncuğu bul (Bead4 > Bead3 > Bead2 > Bead1)
                val sortedBeads = beads.sortedByDescending { it ->
                    when {
                        it.contains("Bead4") -> 4
                        it.contains("Bead3") -> 3
                        it.contains("Bead2") -> 2
                        it.contains("Bead1") -> 1
                        else -> 0
                    }
                }
                optimized.add(sortedBeads.first())
            }
        }
        
        return optimized
    }
    
    /**
     * Guide panel aktifken tıklanabilirliği ayarlar
     */
    private fun enableGuidePanelMode() {
        // Overlay'i görünür ve tıklanabilir yap
        binding.overlay.visibility = View.VISIBLE
        binding.overlay.isClickable = true
        binding.overlay.isFocusable = true
        binding.overlay.alpha = 0.01f // Neredeyse görünmez ama tıklanabilir
        
        binding.guidePanelInclude.root.bringToFront()
        binding.guidePanelInclude.root.translationZ = 20f * resources.displayMetrics.density
        
        applyGuideForwardBlockOverlay()
        setupGuideNavButtonListeners()
        
        // Diğer view'ları tıklanamaz yap
        disableOtherViews()
    }
    
    /**
     * Guide panel aktifken diğer view'ları tıklanamaz yapar
     */
    private fun disableOtherViews() {
        // Abaküs ve tüm alt view'lerini tıklanamaz yap
        disableAllClickable(binding.abacusLinear)
        
        // Kontrol butonunu tıklanamaz yap
        binding.kontrolButton.isClickable = false
        binding.kontrolButton.isFocusable = false
        // Control button'un listener'ını geçici olarak kaldır
        binding.kontrolButton.setOnTouchListener(null)
        
        // Hint touch area'yı tıklanamaz yap
        binding.fabHintTouchArea.isClickable = false
        binding.fabHintTouchArea.isFocusable = false
        // Hint touch area'nın listener'ını geçici olarak kaldır
        binding.fabHintTouchArea.setOnClickListener(null)
        
        // Diğer butonları da tıklanamaz yap
        binding.quitButton.isClickable = false
        binding.rulesBookButton.isClickable = false
        binding.askQuestionButton.isClickable = false
        binding.askQuestionButton.isFocusable = false
        binding.askQuestionButton.isEnabled = false
        binding.abacusModeButton.isClickable = false
        binding.abacusModeButton.isFocusable = false
        binding.abacusModeButton.isEnabled = false
    }
    
    /**
     * Guide panel kapatıldığında tıklanabilirliği geri yükler
     */
    private fun disableGuidePanelMode() {
        // Overlay'i gizle
        binding.overlay.visibility = View.GONE
        binding.overlay.isClickable = false
        binding.overlay.isFocusable = false
        binding.overlay.setOnTouchListener(null)
        
        binding.guidePanelInclude.root.translationZ = 0f
        
        // Elevation değerlerini güvenli bir şekilde sıfırla
        rulesBookButton.elevation = 0f
        rulesPanelButton.elevation = 10f * resources.displayMetrics.density
        binding.skipStepButton.elevation = 10f * resources.displayMetrics.density
        binding.abacusModeButton.elevation = 10f * resources.displayMetrics.density
        binding.resetButton.elevation = 10f * resources.displayMetrics.density
        
        // Diğer view'ları tekrar tıklanabilir yap
        enableOtherViews()
    }
    
    /**
     * Diğer view'ları tekrar tıklanabilir yapar
     */
    private fun enableOtherViews() {
        // Abaküs ve tüm alt view'lerini tekrar tıklanabilir yap
        enableAllClickable(binding.abacusLinear)
        
        // Kontrol butonunu tekrar tıklanabilir yap
        binding.kontrolButton.isClickable = true
        binding.kontrolButton.isFocusable = true
        // Control button'un listener'ını geri yükle
        controlButtonListener?.let { listener ->
            binding.kontrolButton.setOnTouchListener(listener)
        }
        
        // Hint touch area'yı tekrar tıklanabilir yap
        binding.fabHintTouchArea.isClickable = true
        binding.fabHintTouchArea.isFocusable = true
        // Hint touch area'nın listener'ını geri yükle
        fabHintTouchAreaListener?.let { listener ->
            binding.fabHintTouchArea.setOnClickListener(listener)
        }
        
        // Diğer butonları da tekrar tıklanabilir yap
        binding.quitButton.isClickable = true
        binding.rulesBookButton.isClickable = true
        rulesPanelButton.isClickable = true
        rulesPanelButton.isFocusable = true
        rulesPanelButtonClick()
        binding.askQuestionButton.isClickable = true
        binding.askQuestionButton.isFocusable = true
        binding.askQuestionButton.isEnabled = true
        binding.abacusModeButton.isClickable = true
        binding.abacusModeButton.isFocusable = true
        binding.abacusModeButton.isEnabled = true
    }
    
    /**
     * Bir view ve tüm alt view'lerini tıklanamaz yapar
     */
    private fun disableAllClickable(view: View) {
        view.isClickable = false
        view.isFocusable = false
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                disableAllClickable(view.getChildAt(i))
            }
        }
    }
    
    /**
     * Bir view ve tüm alt view'lerini tıklanabilir yapar
     */
    private fun enableAllClickable(view: View) {
        view.isClickable = true
        view.isFocusable = true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                enableAllClickable(view.getChildAt(i))
            }
        }
    }
    
    /**
     * Belirli bir index'teki rehber içeriğini gösterir
     * @param index Gösterilecek içeriğin index'i
     */
    private fun showGuideContent(index: Int) {
        if (index < 0 || index >= guideContentList.size) return
        
        // Önceki baloncuk animasyonunu durdur
        stopBubbleAnimation()
        stopGuideTypewriter()
        
        val content = guideContentList[index]
        
        // ImageView ve TextView içeriğini güncelle
        binding.guidePanelInclude.guideMascot.play(content.emote)
        applyGuideTextAndSound(content)
        
        // Adım göstergesini güncelle
        updateStepIndicator()
        
        // Callback fonksiyonunu çağır
        content.onContentShown?.invoke()
        
        // Eğer bu içerik için baloncuk animasyonu hedefi varsa animasyonu başlat
        content.bubbleAnimationTarget?.let { target ->
            animateBubbleEffect(
                target,
                content.bubbleAnimationColor,
                content.bubbleAnimationTintLight,
                maxScale = content.bubbleAnimationMaxScale,
            )
        }
        
        // Eğer bu içerik için hareket ettirilecek boncuklar varsa animasyonu başlat
        content.beadIds?.forEach { beadId ->
            animateGuideBead(beadId)
        }
        
        applyGuideContentOverlay(content)
    }
    
    /**
     * Belirli bir index'teki rehber içeriğini gösterir ama boncuk animasyonlarını çalıştırmaz
     * (Geri dönüş için kullanılır)
     * @param index Gösterilecek içeriğin index'i
     */
    private fun showGuideContentWithoutBeads(index: Int) {
        if (index < 0 || index >= guideContentList.size) return
        
        // Önceki baloncuk animasyonunu durdur
        stopBubbleAnimation()
        stopGuideTypewriter()
        
        val content = guideContentList[index]
        
        // ImageView ve TextView içeriğini güncelle
        binding.guidePanelInclude.guideMascot.play(content.emote)
        applyGuideTextAndSound(content)
        
        // Adım göstergesini güncelle
        updateStepIndicator()
        
        // Callback fonksiyonunu çağır
        content.onContentShown?.invoke()
        
        // Eğer bu içerik için baloncuk animasyonu hedefi varsa animasyonu başlat
        content.bubbleAnimationTarget?.let { target ->
            animateBubbleEffect(
                target,
                content.bubbleAnimationColor,
                content.bubbleAnimationTintLight,
                maxScale = content.bubbleAnimationMaxScale,
            )
        }
        
        // Boncuk animasyonlarını çalıştırma (geri dönüş için)
        
        applyGuideContentOverlay(content)
    }
    
    /**
     * Guide içeriğinde belirtilen boncuğu hareket ettirir
     * Eğer boncuk daha önce hareket ettirildiyse ters yönde hareket ettirir
     * @param beadId Hareket ettirilecek boncuk ID'si (örn: "rod1BottomBead4", "rod0TopBead")
     */
    private fun animateGuideBead(beadId: String) {
        // New shared controller handles all rod ids (rod0..rod4).
        abacusController.animateGuideBead(beadId)
    }

    
    /**
     * Bir widget'e baloncuk animasyonu uygular (1.0 -> 1.4 -> 1.0) ve renk geçişi yapar
     * @param view Animasyon uygulanacak widget
     * @param targetColor Animasyon sırasında kullanılacak hedef renk (null ise sadece scale animasyonu)
     */
    private fun animateBubbleEffect(
        view: View,
        targetColor: Int?,
        tintLight: Int? = null,
        maxScale: Float = 1.4f,
    ) {
        // Önceki animasyonu durdur (güvenlik için)
        stopBubbleAnimation()
        
        // Önceki animasyonun scale'ini sıfırla (eğer varsa)
        view.scaleX = 1.0f
        view.scaleY = 1.0f
        
        // Orijinal rengi al ve sakla (renk animasyonu için)
        var originalColor: Int? = null
        var isTextView = false
        val useImageTintBreath = view is ImageView && targetColor != null && tintLight != null
        
        if (targetColor != null) {
            when (view) {
                is TextView -> {
                    isTextView = true
                    originalColor = view.currentTextColor
                    originalTextColor = originalColor
                }
                is ImageView -> {
                    if (useImageTintBreath) {
                        bubbleImageTintBreathApplied = true
                        originalBackgroundTintList = view.backgroundTintList
                        view.backgroundTintList = android.content.res.ColorStateList.valueOf(targetColor)
                    } else {
                        originalColor = Color.WHITE
                    }
                }
            }
        }
        
        currentAnimatedView = view
        val colorEvaluator = ArgbEvaluator()
        
        // Scale animasyonu (maxScale parametresine göre)
        val scaleAnimator = ValueAnimator.ofFloat(1.0f, maxScale, 1.0f).apply {
            duration = 600 // 0.6 saniye
            repeatCount = ValueAnimator.INFINITE // Sonsuz tekrar
            repeatMode = ValueAnimator.RESTART
            interpolator = AccelerateDecelerateInterpolator()
            
            addUpdateListener { animator ->
                val scale = animator.animatedValue as Float
                view.scaleX = scale
                view.scaleY = scale
                
                if (useImageTintBreath) {
                    val scaleRange = maxScale - 1.0f
                    val fraction = ((scale - 1.0f) / scaleRange).coerceIn(0f, 1f)
                    val currentColor = colorEvaluator.evaluate(fraction, targetColor, tintLight) as Int
                    view.backgroundTintList = ColorStateList.valueOf(currentColor)
                } else if (targetColor != null && originalColor != null) {
                    val scaleRange = maxScale - 1.0f
                    val fraction = ((scale - 1.0f) / scaleRange).coerceIn(0f, 1f)
                    val currentColor = colorEvaluator.evaluate(fraction, originalColor, targetColor) as Int
                    
                    if (isTextView) {
                        (view as TextView).setTextColor(currentColor)
                    } else if (view is ImageView) {
                        view.setColorFilter(currentColor)
                    }
                }
            }
            
            start()
        }
        
        currentBubbleAnimator = scaleAnimator
    }
    
    /**
     * Mevcut baloncuk animasyonunu durdurur
     */
    private fun stopBubbleAnimation() {
        currentBubbleAnimator?.let { animator ->
            if (animator.isRunning) {
                animator.cancel()
            }
            animator.removeAllUpdateListeners()
        }
        currentBubbleAnimator = null
        
        // Önceki view'in scale'ini ve rengini sıfırla
        currentAnimatedView?.let { view ->
            view.scaleX = 1.0f
            view.scaleY = 1.0f
            
            originalTextColor?.let { originalColor ->
                when (view) {
                    is TextView -> view.setTextColor(originalColor)
                    is ImageView -> view.clearColorFilter()
                }
            }
            if (bubbleImageTintBreathApplied && view is ImageView) {
                view.backgroundTintList = originalBackgroundTintList
            }
        }
        
        currentAnimatedView = null
        originalTextColor = null
        originalImageTintList = null
        originalBackgroundTintList = null
        bubbleImageTintBreathApplied = false
    }

    private fun stopGuideTypewriter() {
        guideTypewriterRunnable?.let { tvGuideText.removeCallbacks(it) }
        guideTypewriterRunnable = null
    }

    private fun applyGuideTextAndSound(content: GuideContent) {
        if (content.useTypewriterEffect) {
            showGuideTextWithTypewriter(content.text, tvGuideText, content.typewriterSpeed)
        } else {
            tvGuideText.visibility = View.VISIBLE
            tvGuideText.text = content.text
        }
        playGuideSound(content.soundResource)
    }

    private fun playGuideSound(soundResource: Int?) {
        soundResource?.let { resourceId ->
            try {
                mediaPlayer?.release()
                mediaPlayer = MediaPlayer.create(requireContext(), resourceId)
                mediaPlayer?.setOnCompletionListener {
                    mediaPlayer?.release()
                    mediaPlayer = null
                }
                mediaPlayer?.start()
            } catch (e: Exception) {
                Log.e("AbacusFragment", "Rehber sesi çalma hatası: ${e.message}")
            }
        }
    }

    private fun showGuideTextWithTypewriter(text: String, textView: TextView, speed: Long) {
        guideTypewriterRunnable?.let { textView.removeCallbacks(it) }
        textView.visibility = View.INVISIBLE
        textView.text = text
        textView.post {
            textView.text = ""
            var currentIndex = 0
            guideTypewriterRunnable = object : Runnable {
                override fun run() {
                    if (currentIndex < text.length) {
                        textView.visibility = View.VISIBLE
                        val currentText = if (currentIndex == 0) {
                            text[0].toString()
                        } else {
                            textView.text.toString() + text[currentIndex]
                        }
                        textView.text = currentText
                        currentIndex++
                        textView.postDelayed(this, speed)
                    } else {
                        guideTypewriterRunnable = null
                    }
                }
            }
            textView.post(guideTypewriterRunnable!!)
        }
    }
    
    /**
     * Rehber panelini gösterir veya gizler
     * @param visible true ise gösterir, false ise gizler
     */
    fun setGuidePanelVisibility(visible: Boolean) {
        if (visible) {
            showGuidePanelWithAnimation()
        } else {
            hideGuidePanelWithAnimation()
        }
    }
    
    /**
     * Guide panel'i soldan kayarak gösterir
     */
    private fun showGuidePanelWithAnimation() {
        // Önce panel'i INVISIBLE yaparak genişliğini ölçebilmek için görünür yap (ama görünmez)
        panelContent.visibility = View.INVISIBLE
        panelContent.alpha = 1f
        
        // Panel'in genişliğini ölçmek için layout'u zorla
        panelContent.post {
            // Panel'in genişliğini al
            val panelWidth = panelContent.width
            // Eğer genişlik hala 0 ise, parent'ın genişliğini kullan
            val widthToUse = if (panelWidth > 0) panelWidth else panelContent.rootView.width
            
            // Panel'i ekranın soluna taşı (genişliği kadar sola)
            panelContent.translationX = -widthToUse.toFloat() * RtlSupport.endSign(panelContent)
            
            // Şimdi panel'i görünür yap
            panelContent.visibility = View.VISIBLE
            
            // Soldan sağa kayarak göster
            panelContent.animate()
                .translationX(0f)
                .setDuration(300)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction {
                    setGuideNavButtonsVisibility(View.VISIBLE)
                }
                .start()
        }
    }
    
    /**
     * Guide panel'i sola kayarak gizler
     */
    private fun hideGuidePanelWithAnimation() {
        // Panel'in genişliğini al
        val panelWidth = panelContent.width
        if (panelWidth == 0) {
            // Eğer genişlik henüz ölçülmemişse, direkt gizle
            panelContent.visibility = View.GONE
            return
        }
        
        // Sola kayarak gizle
        panelContent.animate()
            .translationX(-panelWidth.toFloat() * RtlSupport.endSign(panelContent))
            .setDuration(300)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                panelContent.visibility = View.GONE
                panelContent.translationX = 0f // Translation'ı sıfırla
            }
            .start()
    }
    
    /**
     * Rehber içeriğini sıfırlar (ilk içeriğe döner)
     */
    fun resetGuideContent() {
        currentGuideIndex = 0
        if (guideContentList.isNotEmpty()) {
            showGuideContent(0)
        }
    }
    
}
