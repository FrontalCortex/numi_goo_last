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
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.airbnb.lottie.LottieAnimationView
import com.example.app.GlobalLessonData.globalPartId
import com.example.app.GlobalValues.lessonStep
import com.example.app.GlobalValues.mapFragmentStepIndex
import com.example.app.auth.AuthManager
import com.example.app.databinding.FragmentAbacusBinding
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.example.app.model.LessonItem
import com.example.app.model.RulesFragment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.app.abacus.AbacusBeadController
import com.example.app.abacus.AbacusSideButtonFit
import com.example.app.abacus.AbacusBeadMetrics
import com.example.app.abacus.AbacusBeadRenderer
import kotlin.math.log

/**
 * Boncuk animasyonunun süresi; her ders türünde aynı.
 *
 * Eskiden türü sandık (CHEST) olan derslerde 50 ms'ydi: boncuklar diğer derslerdekinden
 * altı kat hızlı hareket ediyor, aynı abaküs iki ayrı şekilde davranıyordu.
 */
private const val BEAD_ANIMATION_MS = 300L

class AbacusFragment : Fragment() {
    /** Quit: girişteki slide_in_left ile uyumlu sağa kayma süresi (slide_out_right). */
    private val abacusDismissSlideMs = 400L
    private var isAbacusSettingsPanelOpen = false
    private var savedAbacusScaleX = 1.0f
    private var savedAbacusScaleY = 1.0f
    // Abaküs sağdaki düğme sütununa sığmazsa küçültür; görünen ölçek = kullanıcı ölçeği × sığdırma payı.
    private var abacusSideFit: AbacusSideButtonFit? = null
    private var savedAbacusMarginBottomDp = 0f
    private var savedBeadScaleX = 1.0f
    private var savedBeadScaleY = 1.0f
    private var savedBeadMarginTopDp = 0f
    private var savedBeadMarginBottomDp = 0f
    private var isAbacusClosing = false

    private var mediaPlayer: MediaPlayer? = null
    private var learningSessionStartMs: Long? = null
    /** lessonSuccessRate telemetrisi için: bu soru ekranına giriş anı ve en az bir cevap verilip verilmediği. */
    private var questionSessionStartMs: Long = 0L
    private var hasSubmittedAnyAnswer: Boolean = false

    private var operations: List<MathOperation> = emptyList()
    private var currentIndex = 0
    /** Bu dersteki yanlış sayısı ve "Birlikte bakalım mı?" balonu ([maybeShowReviewNudge]; ders başına bir kez). */
    private var lessonWrongCount = 0
    private var reviewNudgeShown = false
    private var reviewNudge: SobiNudge? = null
    private var answerNumber = 0
    private var controlNumber = 0
    private var correctAnswer = 0
    private var totalQuestions = 0
    private var lastClickTime = 0L
    private var isResultPanelAnimating = false

    // --- Teşhis: fragment_lesson_result'a giden akışın hızlı çoklu tıklamayla iki kez tetiklenip
    // tetiklenmediğini görmek için ---
    /** Teşhisin yanında kapı da: [finishLesson] ikinci kez sonuç ekranı açmasın. */
    private var lessonFinishStarted = false
    private var lessonResultShown = false
    private lateinit var firstNumberText: TextView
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

    private lateinit var rod0BottomBead4: ImageView
    private lateinit var rod0BottomBead3: ImageView
    private lateinit var rod0BottomBead2: ImageView
    private lateinit var rod0BottomBead1: ImageView
    private lateinit var rod0TopBead: ImageView

    // 2. sütun için boncuklar
    private lateinit var rod1BottomBead4: ImageView
    private lateinit var rod1BottomBead3: ImageView
    private lateinit var rod1BottomBead2: ImageView
    private lateinit var rod1BottomBead1: ImageView
    private lateinit var rod1TopBead: ImageView

    // 3. sütun için boncuklar
    private lateinit var rod2BottomBead4: ImageView
    private lateinit var rod2BottomBead3: ImageView
    private lateinit var rod2BottomBead2: ImageView
    private lateinit var rod2BottomBead1: ImageView
    private lateinit var rod2TopBead: ImageView

    // 4. sütun için boncuklar
    private lateinit var rod3BottomBead4: ImageView
    private lateinit var rod3BottomBead3: ImageView
    private lateinit var rod3BottomBead2: ImageView
    private lateinit var rod3BottomBead1: ImageView
    private lateinit var rod3TopBead: ImageView

    // 5. sütun için boncuklar
    private lateinit var rod4BottomBead4: ImageView
    private lateinit var rod4BottomBead3: ImageView
    private lateinit var rod4BottomBead2: ImageView
    private lateinit var rod4BottomBead1: ImageView
    private lateinit var rod4TopBead: ImageView

    private var isAnimating = false
    private val animatingBeads = mutableSetOf<ImageView>()
    private var oneIsUp = false
    private var twoIsUp = false
    private var threeIsUp = false
    private var fourIsUp = false
    private var topIsDown = false

    // 2. sütun için boolean değişkenler
    private var rod1OneIsUp = false
    private var rod1TwoIsUp = false
    private var rod1ThreeIsUp = false
    private var rod1FourIsUp = false
    private var rod1TopIsDown = false

    // 3. sütun için boolean değişkenler
    private var rod2OneIsUp = false
    private var rod2TwoIsUp = false
    private var rod2ThreeIsUp = false
    private var rod2FourIsUp = false
    private var rod2TopIsDown = false

    // 4. sütun için boolean değişkenler
    private var rod3OneIsUp = false
    private var rod3TwoIsUp = false
    private var rod3ThreeIsUp = false
    private var rod3FourIsUp = false
    private var rod3TopIsDown = false

    // 5. sütun için boolean değişkenler
    private var rod4OneIsUp = false
    private var rod4TwoIsUp = false
    private var rod4ThreeIsUp = false
    private var rod4FourIsUp = false
    private var rod4TopIsDown = false

    private lateinit var fabHint: LottieAnimationView
    private lateinit var tvHint: TextView
    private var isHintVisible = false
    private lateinit var fabHintTouchArea: View
    private var seconds = 0
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var runnable: Runnable
    private lateinit var timerTextView: TextView
    private var isTimerStarted = false
    private var lessonStarted = false
    private lateinit var lessonItem : LessonItem
    private var currentTime: String = "0:00"
    private lateinit var rulesBookButton: ImageView
    private lateinit var rulesPanelButton: ImageView

    private enum class RulesPanelTableType {
        NONE, FIVE, TEN_FIVE, TEN, BEAD, BEAD_EXTRACTION, TEN_EXTRACTION, MULTIPLICATION
    }

    private var activeRulesPanelTable = RulesPanelTableType.NONE
    private var selectedMultiplicationDigit: Int? = null
    private var inflatedMultiplicationDigit: Int? = null

    private fun multiplicationLayoutForDigit(digit: Int): Int = when (digit) {
        1 -> R.layout.multiplication_table_1
        2 -> R.layout.multiplication_table_2
        3 -> R.layout.multiplication_table_3
        4 -> R.layout.multiplication_table_4
        5 -> R.layout.multiplication_table_5
        6 -> R.layout.multiplication_table_6
        7 -> R.layout.multiplication_table_7
        8 -> R.layout.multiplication_table_8
        9 -> R.layout.multiplication_table_9
        else -> R.layout.multiplication_table_1
    }

    // Rehber paneli sistemi

    private val guideContentList = mutableListOf<GuideContent>()
    private var currentGuideIndex = 0
    private lateinit var panelContent: View
    private lateinit var tvGuideText: TextView
    private lateinit var stepDotsContainer: LinearLayout
    private var currentBubbleAnimator: android.animation.ValueAnimator? = null // Mevcut baloncuk animasyonu
    private var currentAnimatedView: View? = null // Şu anda animasyon uygulanan view
    private var originalTextColor: Int? = null // TextView için orijinal renk
    private var originalImageTintList: ColorStateList? = null // ImageView için orijinal tint
    private var originalBackgroundTintList: ColorStateList? = null // Arka plan tint listesi için
    private var bubbleImageTintBreathApplied = false // imageTintList nefes animasyonu aktif mi
    private var guideTypewriterRunnable: Runnable? = null
    private var controlButtonListener: View.OnTouchListener? = null // Control button listener'ını saklamak için
    private var fabHintTouchAreaListener: View.OnClickListener? = null // Hint touch area listener'ını saklamak için

    private var _binding: FragmentAbacusBinding? = null
    private val binding get() = _binding!!
    private var resultDialog: Dialog? = null
    private lateinit var abacusController: AbacusBeadController
    /**
     * Bu sorudaki abaküs değerleri, sırayla (0'dan başlar). Yanlış cevapta MistakeAnalyzer çocuğun
     * nerede yanıldığını bununla buluyor. Sıfırlama sırasındaki ara değerler alınmıyor. Üst sınır:
     * dokunuş başına bir değer; fazlası teşhise gerekmez.
     */
    private val mistakeLog = ArrayList<Int>()
    private val mistakeLogMax = 400
    private var abacusMetricsInitialized = false
    /** true: onCreate'te ders bilgisi bulunamadı; ekran kurulmadan kapatılacak. */
    private var lessonMissing = false
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GlobalValues.shouldShowAdOnReturn = true
        // Android süreci öldürüp activity'yi geri yükleyince fragment yeniden yaratılıyor ama
        // LessonManager/GlobalLessonData belleği boş geliyor (Play vitals NPE). Çökmek yerine
        // ekranı kurmadan haritaya dönüyoruz (bkz. [exitBecauseLessonMissing]).
        val restoredItem = LessonManager.getLessonItem(mapFragmentStepIndex)
        if (restoredItem == null) {
            lessonMissing = true
            android.util.Log.w("AbacusFragment", "onCreate: lessonItem yok (index=$mapFragmentStepIndex), ders kapatılıyor")
            return
        }
        lessonItem = restoredItem

        questionSessionStartMs = System.currentTimeMillis()
        hasSubmittedAnyAnswer = false
        if (isLessonSuccessRateScope()) {
            LessonSuccessRateRepository.recordQuestionEntry(
                GlobalLessonData.globalPartId,
                mapFragmentStepIndex,
                lessonItem.currentStep,
            )
        }

        uploadLessonData()
    }

    /** bkz. [LessonSuccessRateRepository] — sadece TYPE_LESSON/TYPE_CHEST adımları kapsar. */
    private fun isLessonSuccessRateScope(): Boolean =
        lessonItem.type == LessonItem.TYPE_LESSON || lessonItem.type == LessonItem.TYPE_CHEST

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAbacusBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (lessonMissing) {
            exitBecauseLessonMissing(view)
            return
        }
        abacusMetricsInitialized = false
        findIDs()
        
        binding.abacusModeButton.setOnClickListener {
            abacusModeButtonClick()
        }
        setupAbacusSettingsPanel()
        //global lessonItem alınıyor
        rulesBookButton = binding.rulesBookButton
        rulesPanelButton = binding.rulesPanelButton
        rulesBookButtonClick()
        rulesPanelButtonClick()
        updateActiveRulesPanelTable()
        timerTextView = binding.timerTextView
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
        firstNumberText = binding.firstNumberText
        operatorText = binding.operator
        secondNumberText = binding.secondNumberText
        controlButton = binding.kontrolButton
        totalQuestions = operations.size
        controlButtonAnim()
        // Shared abacus controller (used also by AbacusPracticeFragment)
        abacusController = AbacusBeadController(
            context = requireContext(),
            root = binding.root,
            animationDurationMs = BEAD_ANIMATION_MS
        )
        abacusController.setup()
        abacusController.onValueChanged = {
            if (!abacusController.isResetInProgress()) {
                val v = abacusController.getCurrentValue()
                if (mistakeLog.lastOrNull() != v && mistakeLog.size < mistakeLogMax) mistakeLog += v
            }
        }
        ensureAbacusMetricsIfVisible()
        FirebaseAuth.getInstance().currentUser?.uid?.let { uid ->
            val ctx = requireContext().applicationContext
            AbacusCustomizationFirestore.ensureHydrated(requireContext(), uid) {
                if (!isAdded) return@ensureHydrated
                // Bazı boncuk tipleri (ANIMAL*, BOWLING, BALL*) piksel bazlı bitmap işleme ile
                // render edildiği için pahalı; yeni cihazda hydrate edilen çok sayıda farklı tip
                // ana thread'de bir anda render edilirse donmaya yol açar. Önce arka planda ısıt.
                viewLifecycleOwner.lifecycleScope.launch {
                    withContext(Dispatchers.Default) {
                        AbacusBeadRenderer.prewarmAllSlotDrawables(ctx)
                    }
                    if (isAdded) abacusController.refreshAll()
                }
            }
        }

        // Donanım geri tuşu: önce kurallar kitabı paneli (RulesFragment) açıksa,
        // paneldeki çarpı butonuna basılmış gibi kayarak kapat (ve scroll konumunu koru)
        val backCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if ((activity as? MainActivity)?.isTeacherSelectingQuestionToSend() == true) return
                // İlk açılış akışında (hesap yok) haritaya dönülemez; bkz. [setupQuitButton].
                if (isFirstRunLesson()) return

                val rulesFragment = childFragmentManager.findFragmentByTag("rules_fragment")
                if (rulesFragment is RulesFragment && rulesFragment.isVisible) {
                    rulesFragment.closeWithAnimation()
                    return
                }

                closeFragment()
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)
        setupQuitButton()
        rulesBookVisibility()
        // showCurrentOperation() - startButton ile cagirilicak
        setupStartButton()
        
        // Guide panel'i kur (eğer varsa)
        setupGuidePanel()

        setupAskQuestionButton()
    }

    
    private fun setupStartButton() {
        val startButton = binding.root.findViewById<android.view.View>(R.id.startButton)
        
        if (lessonItem.type != 2) {
            // Chest değilse eski sistem (hemen başlar)
            startButton?.visibility = android.view.View.GONE
            binding.kontrolButton.visibility = android.view.View.VISIBLE
            lessonStarted = true
            timeStarter()
            showCurrentOperation()
            return
        }

        // Chest ise başlama butonu aktif olur
        startButton?.visibility = android.view.View.VISIBLE
        binding.kontrolButton.visibility = android.view.View.INVISIBLE
        
        startButton?.let { com.example.app.homework.DepthPress.attach(it) }
        startButton?.setOnClickListener {
            if (lessonStarted) return@setOnClickListener
            lessonStarted = true
            startButton.visibility = android.view.View.INVISIBLE
            binding.kontrolButton.visibility = android.view.View.VISIBLE
            timeStarter()
            showCurrentOperation()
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
    
    /**
     * Rehber paneli sistemini kurar
     */
    private fun setupGuidePanel() {
        panelContent = binding.panelContent
        tvGuideText = binding.tvGuideText
        stepDotsContainer = binding.stepDotsContainer
        
        // abacusGuideNumber kontrolü
        if (lessonItem.abacusGuideNumber == null) {
            // Eğer abacusGuideNumber null ise panel'i gizle ve hiçbir şey yapma
            panelContent.visibility = View.GONE
            setGuideNavButtonsVisibility(View.GONE)
            return
        }
        
        // abacusGuideNumber'a göre içerikleri yükle

        if(lessonItem.abacusGuideNumber != null){
            if(lessonItem.currentStep == 1){
                val guideNumber = lessonItem.abacusGuideNumber!!
                if (guideNumber == 6 && !GuideShowTracker.canShow(requireContext(), guideNumber)) {
                    // Bu rehber daha önce yeterince gösterildi, bir daha gösterilmesin.
                    panelContent.visibility = View.GONE
                    setGuideNavButtonsVisibility(View.GONE)
                    return
                }
                val guideContents = SharedGuideHelper.getGuideContentsForNumber(
                    guideNumber = guideNumber,
                    firstNumberText = firstNumberText,
                    secondNumberText = secondNumberText,
                    kontrolButton = controlButton,
                    rulesPanelButton = rulesPanelButton,
                    rulesBookButton = rulesBookButton,
                    skipStepButton = fabHint,
                    abacusModeButton = binding.abacusModeButton
                )
                // Başlangıçta panel ve guide nav butonları gizli olsun
                panelContent.visibility = View.GONE
                setGuideNavButtonsVisibility(View.GONE)
                if (guideContents.isNotEmpty()) {
                    // 0.5 saniye beklenirken ekrana tıklanmasını engellemek için overlay'i hemen aktif et
                    binding.overlay.visibility = View.VISIBLE
                    binding.overlay.isClickable = true
                    binding.overlay.isFocusable = true
                    binding.overlay.alpha = 0.01f // Neredeyse görünmez ama tıklanabilir
                    // Overlay'e tıklandığında hiçbir şey yapma (panel gelene kadar)
                    binding.overlay.setOnClickListener { /* Panel gelene kadar tıklamayı engelle */ }
                    // Fragment açıldıktan 0.5 saniye sonra panel'i soldan kayarak göster.
                    // postDelayedSafely: view yok edilmişse geri çağrı sessizce atlanır.
                    postDelayedSafely(500) {
                        // İlk adım gösterildikten sonra guide panel modunu aktif et
                        enableGuidePanelMode()
                        setGuideContents(guideContents)
                        showGuidePanelWithAnimation()
                        if (guideNumber == 6) {
                            GuideShowTracker.recordShown(requireContext(), guideNumber)
                        }
                    }

                }
            }
            else {
                panelContent.visibility = View.GONE
                setGuideNavButtonsVisibility(View.GONE)
                Log.d("oyuncu","work")
            }
        }

    }
    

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
            
            // Normal ders akışını başlat
            showCurrentOperation()
            return
        }

        currentGuideIndex++
        showGuideContent(currentGuideIndex)
    }
    
    private fun setGuideNavButtonsVisibility(visibility: Int) {
        binding.btnBack.visibility = visibility
        binding.btnForward.visibility = visibility
    }

    private fun setupGuideNavButtonListeners() {
        binding.btnBack.setOnClickListener {
            showPreviousGuideContent()
        }
        binding.btnForward.setOnClickListener {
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
        binding.btnBack.bringToFront()
        binding.btnForward.bringToFront()
    }

    private fun openRulesBook() {
        childFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.slide_down, 0)
            .replace(R.id.rulesFragmentContainer, RulesFragment(), "rules_fragment")
            .commit()
        rulesBookSetup()
        changeRulesTableText()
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

    private fun handleRequiredClickTarget(content: GuideContent) {
        Log.d("GuideDebug", "handleRequiredClickTarget called with target: ${content.requiredClickTarget}")
        stopBubbleAnimation()
        when (content.requiredClickTarget) {
            rulesBookButton -> openRulesBook()
            rulesPanelButton -> openRulesPanelTableForGuide()
            binding.abacusModeButton -> {
                Log.d("GuideDebug", "abacusModeButton matched in handleRequiredClickTarget")
                abacusModeButtonClick()
            }
        }
        if (content.requiredClickAdvancesGuide) {
            rulesBookButtonClick()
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
            content.requiredClickTarget.elevation = 15f * resources.displayMetrics.density
            binding.overlay.setOnTouchListener { _, _ -> true }
            panelContent.setOnClickListener(null)
            content.requiredClickTarget.visibility = View.VISIBLE
            content.requiredClickTarget.isClickable = true
            content.requiredClickTarget.isFocusable = true
            content.requiredClickTarget.isEnabled = true
            content.requiredClickTarget.bringToFront()
            content.requiredClickTarget.requestLayout()
            Log.d("GuideDebug", "applyGuideContentOverlay: target=${content.requiredClickTarget}, isEnabled=${content.requiredClickTarget.isEnabled}, isClickable=${content.requiredClickTarget.isClickable}, elevation=${content.requiredClickTarget.elevation}")
            content.requiredClickTarget.setOnClickListener {
                Log.d("GuideDebug", "requiredClickTarget CLICKED: ${content.requiredClickTarget}")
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
        
        // Kontrol butonunu ve startButton'u tıklanamaz yap
        binding.kontrolButton.isClickable = false
        binding.kontrolButton.isFocusable = false
        
        binding.root.findViewById<android.view.View>(R.id.startButton)?.let { startBtn ->
            startBtn.isClickable = false
            startBtn.isFocusable = false
        }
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
        
        // Diğer view'ları tekrar tıklanabilir yap
        enableOtherViews()
        
        binding.abacusModeButton.elevation = 10f * resources.displayMetrics.density
    }
    
    /**
     * Diğer view'ları tekrar tıklanabilir yapar
     */
    private fun enableOtherViews() {
        // Abaküs ve tüm alt view'lerini tekrar tıklanabilir yap
        enableAllClickable(binding.abacusLinear)
        
        // Kontrol butonunu ve startButton'u tekrar tıklanabilir yap
        binding.kontrolButton.isClickable = true
        binding.kontrolButton.isFocusable = true
        
        binding.root.findViewById<android.view.View>(R.id.startButton)?.let { startBtn ->
            startBtn.isClickable = true
            startBtn.isFocusable = true
        }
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
        binding.abacusModeButton.setOnClickListener { abacusModeButtonClick() }
        rulesBookButtonClick()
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
        
        // Sobi'nin hâli ve yazıyı güncelle
        binding.guideMascot.play(content.emote)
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
        
        // Sobi'nin hâli ve yazıyı güncelle
        binding.guideMascot.play(content.emote)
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
                        view.backgroundTintList = ColorStateList.valueOf(targetColor)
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
        if (globalPartId == 3 && !hasRulesPanelContentToShow()) {
            closeHintIfVisible()
            openRulesBook()
            return
        }
        toggleRulesPanelTable()
    }

    private fun hasRulesPanelContentToShow(): Boolean {
        if (activeRulesPanelTable == RulesPanelTableType.NONE) return false
        if (activeRulesPanelTable == RulesPanelTableType.MULTIPLICATION && selectedMultiplicationDigit == null) {
            return false
        }
        return true
    }

    private fun isRulesPanelVisible(): Boolean =
        binding.rulesPanelScrollView.visibility == View.VISIBLE

    private fun closeRulesPanelIfOpen() {
        if (isRulesPanelVisible()) {
            hideAllRulesPanelTables()
        }
    }

    private fun closeHintIfVisible() {
        if (isHintVisible) {
            hideHint()
        }
    }

    /** Rehber adımında panel tablosu her zaman açılır (toggle değil). */
    private fun openRulesPanelTableForGuide() {
        updateActiveRulesPanelTable()
        showActiveRulesPanelTable()
        rulesPanelButton.bringToFront()
    }

    private fun updateActiveRulesPanelTable() {
        // Bölüm 1 eşikleri liste konumu: araya ders girince (i13–i14, i18–i19) sonrakiler 1 kayar.
        if (globalPartId == 3) return
        val index = lessonItem.mapFragmentIndex!!
        activeRulesPanelTable = when {
            index > 30 && globalPartId == 1 -> RulesPanelTableType.BEAD
            index > 24 && globalPartId == 1 -> RulesPanelTableType.TEN
            index > 17 && globalPartId == 1 -> RulesPanelTableType.TEN_FIVE
            index >= 12 && globalPartId == 1 -> RulesPanelTableType.FIVE
            index > 15 && globalPartId == 2 -> RulesPanelTableType.BEAD_EXTRACTION
            index > 10 && globalPartId == 2 -> RulesPanelTableType.TEN_EXTRACTION
            index > 5 && globalPartId == 2 -> RulesPanelTableType.FIVE
            else -> RulesPanelTableType.NONE
        }
    }

    private fun applyRulesTableSelection(selection: RulesFragment.RulesTableSelection) {
        when (selection) {
            RulesFragment.RulesTableSelection.FIVE -> activeRulesPanelTable = RulesPanelTableType.FIVE
            RulesFragment.RulesTableSelection.EXTRACTION_FIVE -> activeRulesPanelTable = RulesPanelTableType.FIVE
            RulesFragment.RulesTableSelection.TEN_FIVE -> activeRulesPanelTable = RulesPanelTableType.TEN_FIVE
            RulesFragment.RulesTableSelection.TEN -> activeRulesPanelTable = RulesPanelTableType.TEN
            RulesFragment.RulesTableSelection.TEN_EXTRACTION -> activeRulesPanelTable = RulesPanelTableType.TEN_EXTRACTION
            RulesFragment.RulesTableSelection.BEAD -> activeRulesPanelTable = RulesPanelTableType.BEAD
            RulesFragment.RulesTableSelection.BEAD_EXTRACTION -> activeRulesPanelTable = RulesPanelTableType.BEAD_EXTRACTION
            is RulesFragment.RulesTableSelection.MULTIPLICATION -> {
                activeRulesPanelTable = RulesPanelTableType.MULTIPLICATION
                selectedMultiplicationDigit = selection.digit
            }
        }
        showActiveRulesPanelTable()
    }

    private fun ensureMultiplicationInSlot(digit: Int) {
        val slot = binding.rulesPanelMultiplicationSlot
        if (inflatedMultiplicationDigit != digit) {
            slot.removeAllViews()
            layoutInflater.inflate(multiplicationLayoutForDigit(digit), slot, true)
            inflatedMultiplicationDigit = digit
        }
    }

    private fun hideAllRulesPanelTables() {
        binding.rulesPanelScrollView.visibility = View.GONE
        binding.fiveRuleTableLinearLayout.visibility = View.GONE
        binding.tenRuleFiveTableLayout.visibility = View.GONE
        binding.tenRuleTableLinearLayout.visibility = View.GONE
        binding.BeadRuleTable.visibility = View.GONE
        binding.BeadRuleExtractionTable.visibility = View.GONE
        binding.tenRuleExtractionTableLayout.visibility = View.GONE
        binding.rulesPanelMultiplicationSlot.visibility = View.GONE
    }

    private fun applyRulesPanelFiveText() {
        if ((globalPartId == 2 && lessonItem.mapFragmentIndex!! > 5) || globalPartId == 5) {
            binding.fiveText.text = appString(R.string.ui_cikarilacak_sayi)
            binding.fiveRuleDescriptionText.text = appString(R.string.ui_5_gider_kardes_gelir)

        }else{
            binding.fiveText.text = appString(R.string.ui_eklenecek_sayi)
            binding.fiveRuleDescriptionText.text = appString(R.string.ui_5_gelir_kardes_gider)
        }
    }

    private fun showActiveRulesPanelTable() {
        closeHintIfVisible()
        hideAllRulesPanelTables()
        val activeTable = when (activeRulesPanelTable) {
            RulesPanelTableType.FIVE -> {
                applyRulesPanelFiveText()
                binding.fiveRuleTableLinearLayout
            }
            RulesPanelTableType.TEN_FIVE -> binding.tenRuleFiveTableLayout
            RulesPanelTableType.TEN -> binding.tenRuleTableLinearLayout
            RulesPanelTableType.BEAD -> binding.BeadRuleTable
            RulesPanelTableType.BEAD_EXTRACTION -> binding.BeadRuleExtractionTable
            RulesPanelTableType.TEN_EXTRACTION -> binding.tenRuleExtractionTableLayout
            RulesPanelTableType.MULTIPLICATION -> {
                val digit = selectedMultiplicationDigit
                if (digit != null) {
                    ensureMultiplicationInSlot(digit)
                    binding.rulesPanelMultiplicationSlot
                } else {
                    null
                }
            }
            RulesPanelTableType.NONE -> null
        }
        activeTable?.let {
            binding.rulesPanelScrollView.visibility = View.VISIBLE
            it.visibility = View.VISIBLE
            binding.rulesPanelScrollView.bringToFront()
        }
    }

    private fun toggleRulesPanelTable() {
        if (activeRulesPanelTable == RulesPanelTableType.NONE) return
        if (binding.rulesPanelScrollView.visibility == View.VISIBLE) {
            hideAllRulesPanelTables()
        } else {
            showActiveRulesPanelTable()
        }
    }

    private fun rulesBookVisibility(){
        if (FirebaseAuth.getInstance().currentUser == null) {
            Log.d("lorr","work")
            rulesPanelButton.visibility = View.GONE
            rulesBookButton.visibility = View.GONE
            return
        }
        if (lessonItem.mapFragmentIndex!! < 12 && globalPartId == 1) {
            rulesPanelButton.visibility = View.GONE
            rulesBookButton.visibility = View.GONE
        }else if (lessonItem.mapFragmentIndex!! < 18 && globalPartId == 1) {
            rulesBookButton.visibility = View.INVISIBLE
        }
        else if (lessonItem.mapFragmentIndex!! < 5 && globalPartId == 2) {
            rulesBookButton.visibility = View.GONE
            rulesPanelButton.visibility = View.GONE
        }
        else if (globalPartId == 3) {
            rulesBookButton.visibility = View.VISIBLE
            rulesPanelButton.visibility = View.VISIBLE
        }
    }
    private fun goneExtractionTables(){

    }
    private fun rulesBookSetup(){
        childFragmentManager.executePendingTransactions()
        val rulesFragment = childFragmentManager.findFragmentByTag("rules_fragment") as? RulesFragment

        if(lessonItem.mapFragmentIndex!! >= 12 && globalPartId == 1){
            rulesPanelButton.visibility = View.VISIBLE
            rulesFragment?.updateMultiplicationTablesVisibility(View.GONE)
        }
        if(lessonItem.mapFragmentIndex!! > 17 && globalPartId == 1){
            rulesBookButton.visibility = View.VISIBLE
            rulesFragment?.setActiveRulesContentSection(RulesFragment.RulesContentSection.ADDITION)
            rulesFragment?.updateFiveRuleTableVisibility(View.VISIBLE)
            rulesFragment?.updateTenRuleFiveTableVisibility(View.VISIBLE)
            rulesFragment?.updateTenRuleTableVisibility(View.GONE)
            rulesFragment?.updateBeadRuleTableVisibility(View.GONE)
        }
         if(lessonItem.mapFragmentIndex!! > 24 && globalPartId == 1) {
            rulesFragment?.updateTenRuleTableVisibility(View.VISIBLE)
         }
        if(lessonItem.mapFragmentIndex!! > 30 && globalPartId == 1) {
            rulesFragment?.updateBeadRuleTableVisibility(View.VISIBLE)
        }
        if(lessonItem.mapFragmentIndex!! > 5 && globalPartId == 2){
            rulesPanelButton.visibility = View.VISIBLE
            rulesBookButton.visibility = View.VISIBLE
            rulesFragment?.setActiveRulesContentSection(RulesFragment.RulesContentSection.EXTRACTION)
            rulesFragment?.updateExtractionFiveRuleTableVisibility(View.VISIBLE)
            rulesFragment?.updateTenRuleExtractionTableLayout(View.GONE)
            rulesFragment?.updateBeadRuleExtractionTableLayout(View.GONE)
        }
        if(lessonItem.mapFragmentIndex!! > 10 && globalPartId == 2){
            rulesFragment?.updateTenRuleExtractionTableLayout(View.VISIBLE)
        }
        if(lessonItem.mapFragmentIndex!! > 15 && globalPartId == 2){
            rulesFragment?.updateBeadRuleExtractionTableLayout(View.VISIBLE)
        }
        if(globalPartId == 3){
            rulesBookButton.visibility = View.VISIBLE
            rulesPanelButton.visibility = View.VISIBLE
            rulesFragment?.setActiveRulesContentSection(RulesFragment.RulesContentSection.ADDITION)
            rulesFragment?.updateFiveRuleTableVisibility(View.VISIBLE)
            rulesFragment?.updateTenRuleTableVisibility(View.VISIBLE)
            rulesFragment?.updateTenRuleFiveTableVisibility(View.VISIBLE)
            rulesFragment?.updateBeadRuleTableVisibility(View.VISIBLE)
            rulesFragment?.updateMultiplicationTablesVisibility(View.VISIBLE)
            rulesFragment?.setRulesTablePickerEnabled(true)
            rulesFragment?.setOnRulesTableSelectedListener { selection ->
                applyRulesTableSelection(selection)
                completeGuideIfWaitingForRulesSelection()
            }
        } else {
            rulesFragment?.setRulesTablePickerEnabled(false)
            rulesFragment?.setOnRulesTableSelectedListener(null)
        }
        applyRulesDividersVisibility(rulesFragment)
        if (globalPartId != 3) {
            updateActiveRulesPanelTable()
        }
    }

    private fun applyRulesDividersVisibility(rulesFragment: RulesFragment?) {
        val index = lessonItem.mapFragmentIndex!!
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
            globalPartId == 3 -> Triple(
                View.VISIBLE,
                View.VISIBLE,
                View.VISIBLE
            )
            else -> Triple(View.INVISIBLE, View.INVISIBLE, View.INVISIBLE)
        }
        rulesFragment?.updateRulesDividerVisibilities(view1, view2, view3)
    }

    private fun changeRulesTableText(){
        val rulesFragment = childFragmentManager.findFragmentByTag("rules_fragment") as? RulesFragment
        rulesFragment?.applyRulesTableHeaderTexts(globalPartId == 2)
    }
    private fun splitTextEqually(text: String): String {
        val words = text.split(" ")
        val totalWords = words.size

        // Kelimeleri iki gruba böl
        val firstLine = words.take(totalWords / 2).joinToString(" ")
        val secondLine = words.drop(totalWords / 2).joinToString(" ")

        return "$firstLine\n$secondLine"
    }
    @SuppressLint("SuspiciousIndentation")
    private fun timeStarter(){
        if(lessonItem.type == 2){
        timerTextView.visibility = View.VISIBLE
            if (!isTimerStarted) {
                startTimer()
                isTimerStarted = true

            }
        }
        else{
            timerTextView.visibility = View.INVISIBLE
        }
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

    private fun stopTimer() {
        if (!isTimerStarted) return
        handler.removeCallbacks(runnable)
        isTimerStarted = false
    }
    private fun fubHintClickListener(){
        // Hint touch area listener'ını sakla
        fabHintTouchAreaListener = View.OnClickListener {
            if (!isHintVisible) {
                showHint()
            } else {
                hideHint()
            }
            // veya doğrudan fabHint'in tıklama fonksiyonunu çağır
        }
        fabHintTouchArea.setOnClickListener(fabHintTouchAreaListener)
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
    private fun uploadLessonData(){
        operations = arguments?.getSerializable("operations") as? List<MathOperation> ?: emptyList()
        if (operations.isEmpty()) {
            lessonStep= lessonItem.startStepNumber!!
            // lessonStep değerini kontrol et ve güvenli bir şekilde kullan
            val currentLessonStep = if (lessonStep > 0) lessonStep else 1

            val minLessonId = lessonItem.minLessonOperationsId()
            val requestedLessonId = if (lessonItem.stepIsFinish) {
                lessonItem.finishStepNumber!!
            } else {
                currentLessonStep
            }
            val resolvedLessonId = MapFragment.resolveLessonOperationsId(
                requestedLessonId,
                minLessonId,
            )
            operations = MapFragment.getLessonOperations(resolvedLessonId)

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

                        val ctx = context
                        if (ctx != null && isDeviceOnline(ctx)) {
                            // Tıklama işlemini gerçekleştir
                            hasSubmittedAnyAnswer = true
                            val isCorrect = stepAnswerAlgorithm()
                            logAnswerEvent(isCorrect)
                            recordRuleStats(isCorrect)
                            if (currentIndex == operations.size - 1 && isTimerStarted) {
                                // Son soruda panel butonunu beklemeden süreyi anında durdur.
                                stopTimer()
                            }
                            updateProgressBar(isCorrect)
                            showResultPanel(isCorrect)
                            controlNumber = 0
                        } else if (ctx != null) {
                            (activity as? MainActivity)?.showOfflineFragment()
                                ?: android.widget.Toast.makeText(ctx, appString(R.string.ui_internet_baglantiniz_yok), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    true
                }

                else -> false
            }
        }
        controlButton.setOnTouchListener(controlButtonListener)
        abacusModeVisibility()
    }

    private fun findIDs() {
        // 1. sütun için boncukları bul
        rod0BottomBead4 = binding.rod0BeadBottom4
        rod0BottomBead3 = binding.rod0BeadBottom3
        rod0BottomBead2 = binding.rod0BeadBottom2
        rod0BottomBead1 = binding.rod0BeadBottom1
        rod0TopBead = binding.rod0BeadTop

        // 2. sütun için boncukları bul
        rod1BottomBead4 = binding.rod1BeadBottom4
        rod1BottomBead3 = binding.rod1BeadBottom3
        rod1BottomBead2 = binding.rod1BeadBottom2
        rod1BottomBead1 = binding.rod1BeadBottom1
        rod1TopBead = binding.rod1BeadTop

        // 3. sütun için boncukları bul
        rod2BottomBead4 = binding.rod2BeadBottom4
        rod2BottomBead3 = binding.rod2BeadBottom3
        rod2BottomBead2 = binding.rod2BeadBottom2
        rod2BottomBead1 = binding.rod2BeadBottom1
        rod2TopBead = binding.rod2BeadTop

        // 4. sütun için boncukları bul
        rod3BottomBead4 = binding.rod3BeadBottom4
        rod3BottomBead3 = binding.rod3BeadBottom3
        rod3BottomBead2 = binding.rod3BeadBottom2
        rod3BottomBead1 = binding.rod3BeadBottom1
        rod3TopBead = binding.rod3BeadTop

        // 5. sütun için boncukları bul
        rod4BottomBead4 = binding.rod4BeadBottom4
        rod4BottomBead3 = binding.rod4BeadBottom3
        rod4BottomBead2 = binding.rod4BeadBottom2
        rod4BottomBead1 = binding.rod4BeadBottom1
        rod4TopBead = binding.rod4BeadTop
    }

    private fun showCurrentOperation() {
        if (operations.isEmpty()) {
            Log.e("AbacusFragment", "Operations list is empty")
            return
        }

        if (currentIndex < operations.size) {
            // Yeni soru: abaküs sıfırdan başlıyor (resetAbacus), kayıt da.
            mistakeLog.clear()
            mistakeLog += 0
            val currentOperation = operations[currentIndex]
            currentOperation.firstNumber?.let { number ->
                firstNumberText.text = number.toString()
            }

            currentOperation.operator?.let { op ->
                operatorText.text = op
            }

            currentOperation.secondNumber?.let { number ->
                secondNumberText.text = number.toString()
            }
        }
    }

    private fun stepAnswerAlgorithm(): Boolean {
        if (operations.isEmpty()) {
            Log.e("AbacusFragment", "Operations list is empty")
            return false
        }
        // Son sorudan sonra gelen dokunuş (BlindingLessonFragment'te bu yüzden çöktü, sürüm 21).
        if (currentIndex !in operations.indices) return false

        if (operations[currentIndex].secondNumber == null && operations[currentIndex].firstNumber == null) {
            answerNumber = operations[currentIndex].operator?.toInt() ?: 0
        } else {
            val result = when (operations[currentIndex].operator) {
                "+" -> operations[currentIndex].firstNumber?.plus(operations[currentIndex].secondNumber!!)
                "-" -> operations[currentIndex].firstNumber?.minus(operations[currentIndex].secondNumber!!)
                "x" -> operations[currentIndex].firstNumber?.times(operations[currentIndex].secondNumber!!)
                "/" -> 1
                else -> 0
            }
            answerNumber = result!!
        }
        controlNumber = abacusController.getCurrentValue()
        return if (controlNumber == answerNumber) {
            controlNumber = 0
            true
        } else {
            incorrectText()
            controlNumber = 0
            false
        }
    }

    /**
     * Cevabı GA4'e yazar ([AnalyticsLogger.logLessonAnswer]). Kontrol dinleyicisinden, abaküs
     * sıfırlanmadan ve [currentIndex] ilerlemeden çağrılmalı: verilen değer abaküsten okunuyor
     * ([controlNumber] denetimde sıfırlanıyor). Sonuç paneli açılınca dinleyici söküldüğü için
     * aynı cevap iki kez gitmez.
     */
    private fun logAnswerEvent(isCorrect: Boolean) {
        if (!isLessonSuccessRateScope() || currentIndex !in operations.indices) return
        AnalyticsLogger.logLessonAnswer(
            lessonId = lessonItem.stableId,
            step = lessonItem.currentStep,
            questionNo = currentIndex + 1,
            isCorrect = isCorrect,
            expected = answerNumber,
            given = abacusController.getCurrentValue(),
        )
    }

    /**
     * Yanlış cevap panelindeki "Sobi ile analiz et": hatayı Sobi anlatır, soru adım adım yeniden
     * çözülür ([MistakeReviewDialog]). Teşhis paneli kalabalık gösterdiği için ekranda (kullanıcı
     * kararı 31.10.2026). Yalnızca toplama/çıkarmada; cevap ve değer kaydı bu anki hâliyle gider.
     */
    private fun bindReviewButton() {
        // Her yanlışta bir kez çağrılıyor (yanlış paneli açılırken): dersin yanlış sayısı burada.
        lessonWrongCount++
        val button = incorrectPanel.findViewById<View>(R.id.incorrectSobiAnalyze) ?: return
        val op = operations.getOrNull(currentIndex)
        val first = op?.firstNumber
        val second = op?.secondNumber
        val sign = op?.operator
        val numbers = if (first != null && second != null && (sign == "+" || sign == "-")) {
            listOf(first, if (sign == "-") -second else second)
        } else null
        if (!MistakeReviewDialog.canReview(numbers) || !SobiAccess.isAllowed(requireContext())) {
            button.visibility = View.GONE
            return
        }
        val answer = abacusController.getCurrentValue()
        val log = mistakeLog.toList()
        button.visibility = View.VISIBLE
        com.example.app.homework.DepthPress.attach(button)
        // Sandık dersi süreli: analiz ekranı açıkken süre durur, kapanınca kaldığı yerden devam eder
        // (süre sandık puanına giriyor; analize bakmak çocuğu cezalandırmasın).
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
                MistakeReviewDialog.newInstance(numbers!!, answer, log, lessonItem.title)
                    .show(childFragmentManager, MistakeReviewDialog.TAG)
            }
        }
        button.setOnClickListener { openReview(AnalyticsLogger.SOBI_OPEN_LESSON_ABACUS) }
        AnalyticsLogger.logSobiReviewShown(AnalyticsLogger.SOBI_REVIEW_LESSON)
        maybeShowReviewNudge(button) { openReview(AnalyticsLogger.SOBI_OPEN_LESSON_NUDGE) }
    }

    /**
     * Derste 2. yanlıştan itibaren, analiz düğmesi görünürken ilk kez: düğmenin yanında öğreticideki
     * "Birlikte bakalım mı?" balonu (ders başına en çok bir kez; 07.12.2026). Neden: düğme panelin
     * köşesinde, takılan çocuk çoğu zaman "Tamam"a basıp geçiyor. Panel 200 ms'de kayarak geliyor;
     * balonun yeri panel yerine oturunca hesaplanmalı. Balon panelin metninin üstüne açılıyor,
     * "Tamam"ı örtmüyor; "Tamam", analiz ekranı ve fragment'in yok oluşu onu kapatıyor.
     */
    private fun maybeShowReviewNudge(button: View, onTap: () -> Unit) {
        if (lessonWrongCount < 2 || reviewNudgeShown) return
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
     * Sobi'nin kural hafızası ([SobiRuleStats]): toplama/çıkarma sorusunun kuralları; çarpmada (Part 3,
     * abaküslü) basamak çifti, soru başına (08.11.2026; eskiden çarpma hiç yazılmıyordu).
     */
    private fun recordRuleStats(isCorrect: Boolean) {
        val op = operations.getOrNull(currentIndex) ?: return
        val first = op.firstNumber ?: return
        val second = op.secondNumber ?: return
        val sign = op.operator
        // Haftalık kartın "çözdüğü bir işlem"i: bellekte, ders bitince LessonMilestones yazar.
        if (isCorrect) {
            LessonMilestones.noteCorrect(
                globalPartId, lessonItem.stableId, lessonItem.currentStep,
                LessonMilestoneRules.binary(first, sign, second),
            )
        }
        if (sign == "x") {
            SobiRuleStats.recordMultiplication(requireContext(), first, second, isCorrect, withAbacus = true)
            return
        }
        if (sign != "+" && sign != "-") return
        SobiRuleStats.recordAnswer(
            requireContext(), listOf(first, if (sign == "-") -second else second), isCorrect,
            mistakeLog.toList(), abacusController.getCurrentValue(),
        )
    }

    private fun incorrectText() {
        correctAnswerText.text = appString(R.string.ui_senin_cevabin_x, controlNumber)
        correctAnswerLabel.text = appString(R.string.ui_dogru_cevap_x, answerNumber)
    }

    private fun setupQuitButton() {
        binding.quitButton.setOnClickListener {
            closeFragment()
        }
        // Hesapsız kullanıcı yalnızca ilk açılıştaki zorunlu akışta derse girebiliyor; orada
        // yanlışlıkla çıkıp akışı yarıda bırakmasın diye çıkış butonu gizli.
        if (isFirstRunLesson()) binding.quitButton.visibility = View.INVISIBLE
    }

    private fun isFirstRunLesson(): Boolean = FirebaseAuth.getInstance().currentUser == null

    private fun closeFragment() {
        if (!isAdded || isAbacusClosing) return
        val rootView = view
        if (rootView == null) {
            performAbacusDismiss()
            return
        }
        isAbacusClosing = true
        binding.quitButton.isEnabled = false
        // Sola: ders akışındaki bütün ekranlar gibi. Sağa kayıyordu, yani altından
        // çıkan haritayla ters yönde.
        val slideDistance = -resources.displayMetrics.widthPixels.toFloat() * RtlSupport.endSign(rootView)
        rootView.animate().cancel()
        rootView.animate()
            .translationX(slideDistance)
            .setDuration(abacusDismissSlideMs)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                if (isAdded) {
                    performAbacusDismiss()
                }
            }
            .start()
    }

    /**
     * Ders bilgisi bellekte yokken (süreç yeniden başlatıldı) ekranı kurmadan kapatır.
     * Yaşam döngüsü geri çağrısı içinde fragment işlemi yürütülemediği için bir sonraki
     * kareye erteleniyor.
     */
    private fun exitBecauseLessonMissing(view: View) {
        view.post {
            if (!isAdded || isAbacusClosing || parentFragmentManager.isStateSaved) return@post
            isAbacusClosing = true
            performAbacusDismiss()
        }
    }

    /** [closeFragment] kayma animasyonu bittikten sonra: mevcut haritaya dönüş akışı. */
    private fun performAbacusDismiss() {
        val main = activity as? MainActivity
        android.util.Log.d("MapTouchDiag", "AbacusFragment.quit DISMISS_ENTER path=removeThenPrepare+finalize")
        val fm = parentFragmentManager
        if (fm.backStackEntryCount > 0) {
            fm.popBackStack()
            fm.executePendingTransactions()
        } else if (isAdded) {
            fm.beginTransaction()
                .setCustomAnimations(R.anim.queue_screen_in, R.anim.queue_screen_out)
                .remove(this@AbacusFragment)
                .commitNowAllowingStateLoss()
        }
        main?.prepareMapReturnAfterLessonClaim()
        // Yarıda bırakma da türü LESSON olan bir item'dan haritaya dönüş sayılır.
        // Derse girerken yakalanan lessonItem kullanılıyor (global index aramasına güvenilmiyor).
        main?.finalizeMapReturnAfterLessonClaim(
            "AbacusFragment.quit",
            isLessonTypeReturn = ::lessonItem.isInitialized &&
                lessonItem.type == LessonItem.TYPE_LESSON,
            // Ders yarıda bırakıldı: ardından rozet/sandık gelmeyecek, zemin reklam
            // kontrolü için boşuna kalkmasın.
            rewardScreensPossible = false,
        )
    }

    private fun abacusNumberReturn() {
        if (rod4FourIsUp) {
            controlNumber += 4
        } else if (rod4ThreeIsUp) {
            controlNumber += 3
        } else if (rod4TwoIsUp) {
            controlNumber += 2
        } else if (rod4OneIsUp) {
            controlNumber += 1
        }
        if (rod4TopIsDown) {
            controlNumber += 5
        }
        if (rod3FourIsUp) {
            controlNumber += 40
        } else if (rod3ThreeIsUp) {
            controlNumber += 30
        } else if (rod3TwoIsUp) {
            controlNumber += 20
        } else if (rod3OneIsUp) {
            controlNumber += 10
        }
        if (rod3TopIsDown) {
            controlNumber += 50
        }
        if (rod2FourIsUp) {
            controlNumber += 400
        } else if (rod2ThreeIsUp) {
            controlNumber += 300
        } else if (rod2TwoIsUp) {
            controlNumber += 200
        } else if (rod2OneIsUp) {
            controlNumber += 100
        }
        if (rod2TopIsDown) {
            controlNumber += 500
        }
        if (rod1FourIsUp) {
            controlNumber += 4000
        } else if (rod1ThreeIsUp) {
            controlNumber += 3000
        } else if (rod1TwoIsUp) {
            controlNumber += 2000
        } else if (rod1OneIsUp) {
            controlNumber += 1000
        }
        if (rod1TopIsDown) {
            controlNumber += 5000
        }
        if (fourIsUp) {
            controlNumber += 40000
        } else if (threeIsUp) {
            controlNumber += 30000
        } else if (twoIsUp) {
            controlNumber += 20000
        } else if (oneIsUp) {
            controlNumber += 10000
        }
        if (topIsDown) {
            controlNumber += 50000
        }

    }

    @SuppressLint("SuspiciousIndentation")
    private fun setupBeads() {


        // Boncuklara tıklama işlemleri (1. sütun - rod0)
        rod0BottomBead4.setOnClickListener {
            // Sadece bu boncuğun ve hareket edecek boncukların animasyon durumuna bak
            if (rod0BottomBead4 in animatingBeads) return@setOnClickListener

                if (!fourIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!fourIsUp) beadsToAnimate.add(rod0BottomBead4)
                    if (!threeIsUp) beadsToAnimate.add(rod0BottomBead3)
                    if (!twoIsUp) beadsToAnimate.add(rod0BottomBead2)
                    if (!oneIsUp) beadsToAnimate.add(rod0BottomBead1)

                // Hedef boncuklardan biri animasyondaysa işlem yapma
                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        fourIsUp = true
                        threeIsUp = true
                        twoIsUp = true
                        oneIsUp = true
                        updateRod0BeadsAppearance()
                    }
                } else {
                if (rod0BottomBead4 in animatingBeads) return@setOnClickListener
                    animateBeadsDown(rod0BottomBead4)
                    fourIsUp = false
                    updateRod0BeadsAppearance()
            }
        }

        rod0BottomBead3.setOnClickListener {
            if (rod0BottomBead3 in animatingBeads) return@setOnClickListener

                if (!threeIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!threeIsUp) beadsToAnimate.add(rod0BottomBead3)
                    if (!twoIsUp) beadsToAnimate.add(rod0BottomBead2)
                    if (!oneIsUp) beadsToAnimate.add(rod0BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        threeIsUp = true
                        twoIsUp = true
                        oneIsUp = true
                        updateRod0BeadsAppearance()
                    }
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (fourIsUp) beadsToAnimate.add(rod0BottomBead4)
                    if (threeIsUp) beadsToAnimate.add(rod0BottomBead3)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (fourIsUp) fourIsUp = false
                        threeIsUp = false
                        updateRod0BeadsAppearance()
                }
            }
        }

        rod0BottomBead2.setOnClickListener {
            if (rod0BottomBead2 in animatingBeads) return@setOnClickListener

                if (!twoIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!twoIsUp) beadsToAnimate.add(rod0BottomBead2)
                    if (!oneIsUp) beadsToAnimate.add(rod0BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        twoIsUp = true
                        oneIsUp = true
                        updateRod0BeadsAppearance()
                    }
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (fourIsUp) beadsToAnimate.add(rod0BottomBead4)
                    if (threeIsUp) beadsToAnimate.add(rod0BottomBead3)
                    if (twoIsUp) beadsToAnimate.add(rod0BottomBead2)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (fourIsUp) fourIsUp = false
                        if (threeIsUp) threeIsUp = false
                        twoIsUp = false
                        updateRod0BeadsAppearance()
                }
            }
        }

        rod0BottomBead1.setOnClickListener {
            if (rod0BottomBead1 in animatingBeads) return@setOnClickListener

                if (!oneIsUp) {
                if (rod0BottomBead1 in animatingBeads) return@setOnClickListener
                    animateBeadsUp(rod0BottomBead1)
                    oneIsUp = true
                    updateRod0BeadsAppearance()
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (fourIsUp) beadsToAnimate.add(rod0BottomBead4)
                    if (threeIsUp) beadsToAnimate.add(rod0BottomBead3)
                    if (twoIsUp) beadsToAnimate.add(rod0BottomBead2)
                    if (oneIsUp) beadsToAnimate.add(rod0BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (fourIsUp) fourIsUp = false
                        if (threeIsUp) threeIsUp = false
                        if (twoIsUp) twoIsUp = false
                        oneIsUp = false
                        updateRod0BeadsAppearance()
                }
            }
        }

        // 1. sütun üst boncuk
        rod0TopBead.setOnClickListener {
            if (!isAnimating) {
                if (!topIsDown) {
                    animateBeadDown(rod0TopBead)
                    topIsDown = true
                    updateTopBeadsAppearance()
                } else {
                    animateBeadUp(rod0TopBead)
                    topIsDown = false
                    updateTopBeadsAppearance()
                }
            }
        }

        // 2. sütun için click listener'lar
        rod1BottomBead4.setOnClickListener {
            if (rod1BottomBead4 in animatingBeads) return@setOnClickListener

                if (!rod1FourIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!rod1FourIsUp) beadsToAnimate.add(rod1BottomBead4)
                    if (!rod1ThreeIsUp) beadsToAnimate.add(rod1BottomBead3)
                    if (!rod1TwoIsUp) beadsToAnimate.add(rod1BottomBead2)
                    if (!rod1OneIsUp) beadsToAnimate.add(rod1BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        rod1FourIsUp = true
                        rod1ThreeIsUp = true
                        rod1TwoIsUp = true
                        rod1OneIsUp = true
                        updateRod1BeadsAppearance()
                    }
                } else {
                if (rod1BottomBead4 in animatingBeads) return@setOnClickListener
                    animateBeadsDown(rod1BottomBead4)
                    rod1FourIsUp = false
                    updateRod1BeadsAppearance()
            }
        }

        rod1BottomBead3.setOnClickListener {
            if (rod1BottomBead3 in animatingBeads) return@setOnClickListener

                if (!rod1ThreeIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!rod1ThreeIsUp) beadsToAnimate.add(rod1BottomBead3)
                    if (!rod1TwoIsUp) beadsToAnimate.add(rod1BottomBead2)
                    if (!rod1OneIsUp) beadsToAnimate.add(rod1BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        rod1ThreeIsUp = true
                        rod1TwoIsUp = true
                        rod1OneIsUp = true
                        updateRod1BeadsAppearance()
                    }
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (rod1FourIsUp) beadsToAnimate.add(rod1BottomBead4)
                    if (rod1ThreeIsUp) beadsToAnimate.add(rod1BottomBead3)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (rod1FourIsUp) rod1FourIsUp = false
                        rod1ThreeIsUp = false
                        updateRod1BeadsAppearance()
                }
            }
        }

        rod1BottomBead2.setOnClickListener {
            if (rod1BottomBead2 in animatingBeads) return@setOnClickListener

                if (!rod1TwoIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!rod1TwoIsUp) beadsToAnimate.add(rod1BottomBead2)
                    if (!rod1OneIsUp) beadsToAnimate.add(rod1BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        rod1TwoIsUp = true
                        rod1OneIsUp = true
                        updateRod1BeadsAppearance()
                    }
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (rod1FourIsUp) beadsToAnimate.add(rod1BottomBead4)
                    if (rod1ThreeIsUp) beadsToAnimate.add(rod1BottomBead3)
                    if (rod1TwoIsUp) beadsToAnimate.add(rod1BottomBead2)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (rod1FourIsUp) rod1FourIsUp = false
                        if (rod1ThreeIsUp) rod1ThreeIsUp = false
                        rod1TwoIsUp = false
                        updateRod1BeadsAppearance()
                }
            }
        }

        rod1BottomBead1.setOnClickListener {
            if (rod1BottomBead1 in animatingBeads) return@setOnClickListener

                if (!rod1OneIsUp) {
                    animateBeadsUp(rod1BottomBead1)
                    rod1OneIsUp = true
                    updateRod1BeadsAppearance()
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (rod1FourIsUp) beadsToAnimate.add(rod1BottomBead4)
                    if (rod1ThreeIsUp) beadsToAnimate.add(rod1BottomBead3)
                    if (rod1TwoIsUp) beadsToAnimate.add(rod1BottomBead2)
                    if (rod1OneIsUp) beadsToAnimate.add(rod1BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (rod1FourIsUp) rod1FourIsUp = false
                        if (rod1ThreeIsUp) rod1ThreeIsUp = false
                        if (rod1TwoIsUp) rod1TwoIsUp = false
                        rod1OneIsUp = false
                        updateRod1BeadsAppearance()
                }
            }
        }

        // 2. sütun üst boncuk
        rod1TopBead.setOnClickListener {
            if (!isAnimating) {
                if (!rod1TopIsDown) {
                    animateBeadDown(rod1TopBead)
                    rod1TopIsDown = true
                    updateTopBeadsAppearance()
                } else {
                    animateBeadUp(rod1TopBead)
                    rod1TopIsDown = false
                    updateTopBeadsAppearance()
                }
            }
        }

        // 3. sütun için click listener'lar
        rod2BottomBead4.setOnClickListener {
            if (rod2BottomBead4 in animatingBeads) return@setOnClickListener

                if (!rod2FourIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!rod2FourIsUp) beadsToAnimate.add(rod2BottomBead4)
                    if (!rod2ThreeIsUp) beadsToAnimate.add(rod2BottomBead3)
                    if (!rod2TwoIsUp) beadsToAnimate.add(rod2BottomBead2)
                    if (!rod2OneIsUp) beadsToAnimate.add(rod2BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        rod2FourIsUp = true
                        rod2ThreeIsUp = true
                        rod2TwoIsUp = true
                        rod2OneIsUp = true
                        updateRod2BeadsAppearance()
                    }
                } else {
                if (rod2BottomBead4 in animatingBeads) return@setOnClickListener
                    animateBeadsDown(rod2BottomBead4)
                    rod2FourIsUp = false
                    updateRod2BeadsAppearance()
            }
        }

        rod2BottomBead3.setOnClickListener {
            if (rod2BottomBead3 in animatingBeads) return@setOnClickListener

                if (!rod2ThreeIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!rod2ThreeIsUp) beadsToAnimate.add(rod2BottomBead3)
                    if (!rod2TwoIsUp) beadsToAnimate.add(rod2BottomBead2)
                    if (!rod2OneIsUp) beadsToAnimate.add(rod2BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        rod2ThreeIsUp = true
                        rod2TwoIsUp = true
                        rod2OneIsUp = true
                        updateRod2BeadsAppearance()
                    }
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (rod2FourIsUp) beadsToAnimate.add(rod2BottomBead4)
                    if (rod2ThreeIsUp) beadsToAnimate.add(rod2BottomBead3)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (rod2FourIsUp) rod2FourIsUp = false
                        rod2ThreeIsUp = false
                        updateRod2BeadsAppearance()
                }
            }
        }

        rod2BottomBead2.setOnClickListener {
            if (rod2BottomBead2 in animatingBeads) return@setOnClickListener

                if (!rod2TwoIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!rod2TwoIsUp) beadsToAnimate.add(rod2BottomBead2)
                    if (!rod2OneIsUp) beadsToAnimate.add(rod2BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        rod2TwoIsUp = true
                        rod2OneIsUp = true
                        updateRod2BeadsAppearance()
                    }
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (rod2FourIsUp) beadsToAnimate.add(rod2BottomBead4)
                    if (rod2ThreeIsUp) beadsToAnimate.add(rod2BottomBead3)
                    if (rod2TwoIsUp) beadsToAnimate.add(rod2BottomBead2)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (rod2FourIsUp) rod2FourIsUp = false
                        if (rod2ThreeIsUp) rod2ThreeIsUp = false
                        rod2TwoIsUp = false
                        updateRod2BeadsAppearance()
                }
            }
        }

        rod2BottomBead1.setOnClickListener {
            if (rod2BottomBead1 in animatingBeads) return@setOnClickListener

                if (!rod2OneIsUp) {
                    animateBeadsUp(rod2BottomBead1)
                    rod2OneIsUp = true
                    updateRod2BeadsAppearance()
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (rod2FourIsUp) beadsToAnimate.add(rod2BottomBead4)
                    if (rod2ThreeIsUp) beadsToAnimate.add(rod2BottomBead3)
                    if (rod2TwoIsUp) beadsToAnimate.add(rod2BottomBead2)
                    if (rod2OneIsUp) beadsToAnimate.add(rod2BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (rod2FourIsUp) rod2FourIsUp = false
                        if (rod2ThreeIsUp) rod2ThreeIsUp = false
                        if (rod2TwoIsUp) rod2TwoIsUp = false
                        rod2OneIsUp = false
                        updateRod2BeadsAppearance()
                }
            }
        }

        // 3. sütun üst boncuk
        rod2TopBead.setOnClickListener {
            if (!isAnimating) {
                if (!rod2TopIsDown) {
                    animateBeadDown(rod2TopBead)
                    rod2TopIsDown = true
                    updateTopBeadsAppearance()
                } else {
                    animateBeadUp(rod2TopBead)
                    rod2TopIsDown = false
                    updateTopBeadsAppearance()
                }
            }
        }

        // 4. sütun için click listener'lar
        rod3BottomBead4.setOnClickListener {
            if (rod3BottomBead4 in animatingBeads) return@setOnClickListener

                if (!rod3FourIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!rod3FourIsUp) beadsToAnimate.add(rod3BottomBead4)
                    if (!rod3ThreeIsUp) beadsToAnimate.add(rod3BottomBead3)
                    if (!rod3TwoIsUp) beadsToAnimate.add(rod3BottomBead2)
                    if (!rod3OneIsUp) beadsToAnimate.add(rod3BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        rod3FourIsUp = true
                        rod3ThreeIsUp = true
                        rod3TwoIsUp = true
                        rod3OneIsUp = true
                        updateRod3BeadsAppearance()
                    }
                } else {
                if (rod3BottomBead4 in animatingBeads) return@setOnClickListener
                    animateBeadsDown(rod3BottomBead4)
                    rod3FourIsUp = false
                    updateRod3BeadsAppearance()
            }
        }

        rod3BottomBead3.setOnClickListener {
            if (rod3BottomBead3 in animatingBeads) return@setOnClickListener

                if (!rod3ThreeIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!rod3ThreeIsUp) beadsToAnimate.add(rod3BottomBead3)
                    if (!rod3TwoIsUp) beadsToAnimate.add(rod3BottomBead2)
                    if (!rod3OneIsUp) beadsToAnimate.add(rod3BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        rod3ThreeIsUp = true
                        rod3TwoIsUp = true
                        rod3OneIsUp = true
                        updateRod3BeadsAppearance()
                    }
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (rod3FourIsUp) beadsToAnimate.add(rod3BottomBead4)
                    if (rod3ThreeIsUp) beadsToAnimate.add(rod3BottomBead3)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (rod3FourIsUp) rod3FourIsUp = false
                        rod3ThreeIsUp = false
                        updateRod3BeadsAppearance()
                }
            }
        }

        rod3BottomBead2.setOnClickListener {
            if (rod3BottomBead2 in animatingBeads) return@setOnClickListener

                if (!rod3TwoIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!rod3TwoIsUp) beadsToAnimate.add(rod3BottomBead2)
                    if (!rod3OneIsUp) beadsToAnimate.add(rod3BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        rod3TwoIsUp = true
                        rod3OneIsUp = true
                        updateRod3BeadsAppearance()
                    }
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (rod3FourIsUp) beadsToAnimate.add(rod3BottomBead4)
                    if (rod3ThreeIsUp) beadsToAnimate.add(rod3BottomBead3)
                    if (rod3TwoIsUp) beadsToAnimate.add(rod3BottomBead2)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (rod3FourIsUp) rod3FourIsUp = false
                        if (rod3ThreeIsUp) rod3ThreeIsUp = false
                        rod3TwoIsUp = false
                        updateRod3BeadsAppearance()
                }
            }
        }

        rod3BottomBead1.setOnClickListener {
            if (rod3BottomBead1 in animatingBeads) return@setOnClickListener

                if (!rod3OneIsUp) {
                    animateBeadsUp(rod3BottomBead1)
                    rod3OneIsUp = true
                    updateRod3BeadsAppearance()
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (rod3FourIsUp) beadsToAnimate.add(rod3BottomBead4)
                    if (rod3ThreeIsUp) beadsToAnimate.add(rod3BottomBead3)
                    if (rod3TwoIsUp) beadsToAnimate.add(rod3BottomBead2)
                    if (rod3OneIsUp) beadsToAnimate.add(rod3BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (rod3FourIsUp) rod3FourIsUp = false
                        if (rod3ThreeIsUp) rod3ThreeIsUp = false
                        if (rod3TwoIsUp) rod3TwoIsUp = false
                        rod3OneIsUp = false
                        updateRod3BeadsAppearance()
                }
            }
        }

        // 4. sütun üst boncuk
        rod3TopBead.setOnClickListener {
            if (!isAnimating) {
                if (!rod3TopIsDown) {
                    animateBeadDown(rod3TopBead)
                    rod3TopIsDown = true
                    updateTopBeadsAppearance()
                } else {
                    animateBeadUp(rod3TopBead)
                    rod3TopIsDown = false
                    updateTopBeadsAppearance()
                }
            }
        }

        // 5. sütun için click listener'lar
        rod4BottomBead4.setOnClickListener {
            if (rod4BottomBead4 in animatingBeads) return@setOnClickListener

                if (!rod4FourIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!rod4FourIsUp) beadsToAnimate.add(rod4BottomBead4)
                    if (!rod4ThreeIsUp) beadsToAnimate.add(rod4BottomBead3)
                    if (!rod4TwoIsUp) beadsToAnimate.add(rod4BottomBead2)
                    if (!rod4OneIsUp) beadsToAnimate.add(rod4BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        rod4FourIsUp = true
                        rod4ThreeIsUp = true
                        rod4TwoIsUp = true
                        rod4OneIsUp = true
                        updateRod4BeadsAppearance()
                    }
                } else {
                if (rod4BottomBead4 in animatingBeads) return@setOnClickListener
                    animateBeadsDown(rod4BottomBead4)
                    rod4FourIsUp = false
                    updateRod4BeadsAppearance()
            }
        }

        rod4BottomBead3.setOnClickListener {
            if (rod4BottomBead3 in animatingBeads) return@setOnClickListener

                if (!rod4ThreeIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!rod4ThreeIsUp) beadsToAnimate.add(rod4BottomBead3)
                    if (!rod4TwoIsUp) beadsToAnimate.add(rod4BottomBead2)
                    if (!rod4OneIsUp) beadsToAnimate.add(rod4BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        rod4ThreeIsUp = true
                        rod4TwoIsUp = true
                        rod4OneIsUp = true
                        updateRod4BeadsAppearance()
                    }
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (rod4FourIsUp) beadsToAnimate.add(rod4BottomBead4)
                    if (rod4ThreeIsUp) beadsToAnimate.add(rod4BottomBead3)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (rod4FourIsUp) rod4FourIsUp = false
                        rod4ThreeIsUp = false
                        updateRod4BeadsAppearance()
                }
            }
        }

        rod4BottomBead2.setOnClickListener {
            if (rod4BottomBead2 in animatingBeads) return@setOnClickListener

                if (!rod4TwoIsUp) {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (!rod4TwoIsUp) beadsToAnimate.add(rod4BottomBead2)
                    if (!rod4OneIsUp) beadsToAnimate.add(rod4BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsUp(*beadsToAnimate.toTypedArray())
                        rod4TwoIsUp = true
                        rod4OneIsUp = true
                        updateRod4BeadsAppearance()
                    }
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (rod4FourIsUp) beadsToAnimate.add(rod4BottomBead4)
                    if (rod4ThreeIsUp) beadsToAnimate.add(rod4BottomBead3)
                    if (rod4TwoIsUp) beadsToAnimate.add(rod4BottomBead2)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (rod4FourIsUp) rod4FourIsUp = false
                        if (rod4ThreeIsUp) rod4ThreeIsUp = false
                        rod4TwoIsUp = false
                        updateRod4BeadsAppearance()
                }
            }
        }

        rod4BottomBead1.setOnClickListener {
            if (rod4BottomBead1 in animatingBeads) return@setOnClickListener

                if (!rod4OneIsUp) {
                    animateBeadsUp(rod4BottomBead1)
                    rod4OneIsUp = true
                    updateRod4BeadsAppearance()
                } else {
                    val beadsToAnimate = mutableListOf<ImageView>()
                    if (rod4FourIsUp) beadsToAnimate.add(rod4BottomBead4)
                    if (rod4ThreeIsUp) beadsToAnimate.add(rod4BottomBead3)
                    if (rod4TwoIsUp) beadsToAnimate.add(rod4BottomBead2)
                    if (rod4OneIsUp) beadsToAnimate.add(rod4BottomBead1)

                if (beadsToAnimate.any { it in animatingBeads }) return@setOnClickListener

                    if (beadsToAnimate.isNotEmpty()) {
                        animateBeadsDown(*beadsToAnimate.toTypedArray())
                        if (rod4FourIsUp) rod4FourIsUp = false
                        if (rod4ThreeIsUp) rod4ThreeIsUp = false
                        if (rod4TwoIsUp) rod4TwoIsUp = false
                        rod4OneIsUp = false
                        updateRod4BeadsAppearance()
                }
            }
        }

        // 5. sütun üst boncuk
        rod4TopBead.setOnClickListener {
            if (!isAnimating) {
                if (!rod4TopIsDown) {
                    animateBeadDown(rod4TopBead)
                    rod4TopIsDown = true
                    updateTopBeadsAppearance()
                } else {
                    animateBeadUp(rod4TopBead)
                    rod4TopIsDown = false
                    updateTopBeadsAppearance()
                }
            }
        }
    }

    private fun animateBeadsUp(vararg beads: ImageView) {
        val animationDuration = BEAD_ANIMATION_MS
        val moveDistance = if (::abacusController.isInitialized && abacusController.getBottomMoveDistancePx() > 0f) abacusController.getBottomMoveDistancePx().toInt() else AbacusBeadMetrics.bottomStepPxInt(requireContext())
        beads.forEach { animatingBeads.add(it) }
        beads.forEach { bead ->
            val params = bead.layoutParams as ViewGroup.MarginLayoutParams
            val startMargin = params.bottomMargin
            val endMargin = startMargin + moveDistance

            bead.animate()
                .setDuration(animationDuration)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withStartAction {
                    // Animasyon başlamadan önce yapılacak işlemler
                }
                .withEndAction {
                    params.bottomMargin = endMargin
                    bead.layoutParams = params
                    bead.translationY = 0f
                    animatingBeads.remove(bead)
                }
                .translationY(-moveDistance.toFloat())
                .start()
        }
    }

    private fun animateBeadDown(bead: ImageView) {
        val animationDuration = BEAD_ANIMATION_MS
        val moveDistance = if (::abacusController.isInitialized && abacusController.getTopMoveDistancePx() > 0f) abacusController.getTopMoveDistancePx().toInt() else AbacusBeadMetrics.topStepPxInt(requireContext())
        animatingBeads.add(bead)
        bead.animate()
            .setDuration(animationDuration)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withStartAction {
                // Animasyon başlamadan önce yapılacak işlemler
            }
            .withEndAction {
                animatingBeads.remove(bead)
            }
            .translationY(moveDistance.toFloat())
            .start()
    }

    private fun animateBeadUp(bead: ImageView) {
        val animationDuration = BEAD_ANIMATION_MS
        animatingBeads.add(bead)
        bead.animate()
            .setDuration(animationDuration)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withStartAction {
                // Animasyon başlamadan önce yapılacak işlemler
            }
            .withEndAction {
                animatingBeads.remove(bead)
            }
            .translationY(0f)  // Orijinal konumuna dön
            .start()
    }

    private fun animateBeadsDown(vararg beads: ImageView) {
        val animationDuration = BEAD_ANIMATION_MS
        val moveDistance = if (::abacusController.isInitialized && abacusController.getBottomMoveDistancePx() > 0f) abacusController.getBottomMoveDistancePx().toInt() else AbacusBeadMetrics.bottomStepPxInt(requireContext())
        beads.forEach { animatingBeads.add(it) }
        beads.forEach { bead ->
            val params = bead.layoutParams as ViewGroup.MarginLayoutParams
            val startMargin = params.bottomMargin
            val endMargin = startMargin - moveDistance  // Yukarı çıktığı mesafe kadar aşağı in

            bead.animate()
                .setDuration(animationDuration)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withStartAction {
                    // Animasyon başlamadan önce yapılacak işlemler
                }
                .withEndAction {
                    params.bottomMargin = endMargin
                    bead.layoutParams = params
                    bead.translationY = 0f
                    animatingBeads.remove(bead)
                }
                .translationY(moveDistance.toFloat())  // Aşağı doğru hareket
                .start()
        }
    }

    // Boncukların görünümünü güncelleyen fonksiyon
    private fun updateBeadAppearance(bead: ImageView, isSelected: Boolean) {
        val resourceId = if (isSelected) {
            resources.getIdentifier(
                "soroban_bead_selected",
                "drawable",
                requireContext().packageName
            )
        } else {
            resources.getIdentifier("soroban_bead", "drawable", requireContext().packageName)
        }
        bead.setImageResource(resourceId)
    }
    // 1. sütun için görünüm güncellemeleri
    private fun updateRod0BeadsAppearance() {
        view?.let { view ->
            val bottomBead1 = view.findViewById<ImageView>(R.id.rod0_bead_bottom1)
            val bottomBead2 = view.findViewById<ImageView>(R.id.rod0_bead_bottom2)
            val bottomBead3 = view.findViewById<ImageView>(R.id.rod0_bead_bottom3)
            val bottomBead4 = view.findViewById<ImageView>(R.id.rod0_bead_bottom4)

            updateBeadAppearance(bottomBead1, oneIsUp)
            updateBeadAppearance(bottomBead2, twoIsUp)
            updateBeadAppearance(bottomBead3, threeIsUp)
            updateBeadAppearance(bottomBead4, fourIsUp)
        }
    }
    // 2. sütun için görünüm güncellemeleri
    private fun updateRod1BeadsAppearance() {
        view?.let { view ->
            val bottomBead1 = view.findViewById<ImageView>(R.id.rod1_bead_bottom1)
            val bottomBead2 = view.findViewById<ImageView>(R.id.rod1_bead_bottom2)
            val bottomBead3 = view.findViewById<ImageView>(R.id.rod1_bead_bottom3)
            val bottomBead4 = view.findViewById<ImageView>(R.id.rod1_bead_bottom4)

            updateBeadAppearance(bottomBead1, rod1OneIsUp)
            updateBeadAppearance(bottomBead2, rod1TwoIsUp)
            updateBeadAppearance(bottomBead3, rod1ThreeIsUp)
            updateBeadAppearance(bottomBead4, rod1FourIsUp)
        }
    }
    // 3. sütun için görünüm güncellemeleri
    private fun updateRod2BeadsAppearance() {
        view?.let { view ->
            val bottomBead1 = view.findViewById<ImageView>(R.id.rod2_bead_bottom1)
            val bottomBead2 = view.findViewById<ImageView>(R.id.rod2_bead_bottom2)
            val bottomBead3 = view.findViewById<ImageView>(R.id.rod2_bead_bottom3)
            val bottomBead4 = view.findViewById<ImageView>(R.id.rod2_bead_bottom4)

            updateBeadAppearance(bottomBead1, rod2OneIsUp)
            updateBeadAppearance(bottomBead2, rod2TwoIsUp)
            updateBeadAppearance(bottomBead3, rod2ThreeIsUp)
            updateBeadAppearance(bottomBead4, rod2FourIsUp)
        }
    }
    // 4. sütun için görünüm güncellemeleri
    private fun updateRod3BeadsAppearance() {
        view?.let { view ->
            val bottomBead1 = view.findViewById<ImageView>(R.id.rod3_bead_bottom1)
            val bottomBead2 = view.findViewById<ImageView>(R.id.rod3_bead_bottom2)
            val bottomBead3 = view.findViewById<ImageView>(R.id.rod3_bead_bottom3)
            val bottomBead4 = view.findViewById<ImageView>(R.id.rod3_bead_bottom4)

            updateBeadAppearance(bottomBead1, rod3OneIsUp)
            updateBeadAppearance(bottomBead2, rod3TwoIsUp)
            updateBeadAppearance(bottomBead3, rod3ThreeIsUp)
            updateBeadAppearance(bottomBead4, rod3FourIsUp)
        }
    }
    // 5. sütun için görünüm güncellemeleri
    private fun updateRod4BeadsAppearance() {
        view?.let { view ->
            val bottomBead1 = view.findViewById<ImageView>(R.id.rod4_bead_bottom1)
            val bottomBead2 = view.findViewById<ImageView>(R.id.rod4_bead_bottom2)
            val bottomBead3 = view.findViewById<ImageView>(R.id.rod4_bead_bottom3)
            val bottomBead4 = view.findViewById<ImageView>(R.id.rod4_bead_bottom4)

            updateBeadAppearance(bottomBead1, rod4OneIsUp)
            updateBeadAppearance(bottomBead2, rod4TwoIsUp)
            updateBeadAppearance(bottomBead3, rod4ThreeIsUp)
            updateBeadAppearance(bottomBead4, rod4FourIsUp)
        }
    }

    // Üst boncukların görünümünü güncelleyen fonksiyonlar
    private fun updateTopBeadsAppearance() {

            updateBeadAppearance(rod0TopBead, topIsDown)
            updateBeadAppearance(rod1TopBead, rod1TopIsDown)
            updateBeadAppearance(rod2TopBead, rod2TopIsDown)
            updateBeadAppearance(rod3TopBead, rod3TopIsDown)
            updateBeadAppearance(rod4TopBead, rod4TopIsDown)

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

    override fun onResume() {
        super.onResume()
        startLearningSessionTracking()
        applyCustomization()
    }

    override fun onPause() {
        stopLearningSessionTracking()
        super.onPause()
    }

    /**
     * Applies abacus customization preferences: frame background and bead colours.
     * Called in onResume so changes made in [AbacusCustomizationFragment] take effect
     * when the user navigates back to this fragment.
     */
    private fun applyCustomization() {
        if (_binding == null || lessonMissing || !::abacusController.isInitialized) return
        val ctx = requireContext()
        binding.abacusContainer.background =
            com.example.app.abacus.AbacusFrameRenderer.buildFrameDrawable(ctx)
        abacusController.refreshAll()
    }

    /** Sonuç panelinin gizliyken durduğu öteleme: gezinme çubuğunun da altında. */
    private fun resultPanelHiddenY(panel: View): Float =
        navBarPanelExtension?.hiddenTranslation(panel) ?: panel.height.toFloat()

    override fun onDestroyView() {
        navBarPanelExtension?.detach()
        navBarPanelExtension = null
        if (!hasSubmittedAnyAnswer && ::lessonItem.isInitialized && isLessonSuccessRateScope()) {
            LessonSuccessRateRepository.recordAbandonWithoutAnswer(
                GlobalLessonData.globalPartId,
                mapFragmentStepIndex,
                lessonItem.currentStep,
            )
        }
        stopLearningSessionTracking()
        stopGuideTypewriter()
        abacusSideFit?.detach()
        abacusSideFit = null
        // Balonun kendi kapanma zamanlayıcısı var; görünüm giderken bırakılmalı.
        reviewNudge?.hide()
        reviewNudge = null
        super.onDestroyView()
        // Bellek sızıntısı olmaması için bırak
        mediaPlayer?.stop()
        mediaPlayer?.release()
        mediaPlayer = null
        // Bu fragment'in kendi handler'ına planlanmış tüm gecikmeli işleri iptal et;
        // aksi halde view yok edildikten sonra tetiklenirler.
        handler.removeCallbacksAndMessages(null)
        // View hiyerarşisini bırak (fragment geri yığınında beklerken bellekte kalıyordu).
        _binding = null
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
            playSound(R.raw.correct_answer_sound, volume = 0.3f)

            correctAnswer++

            if (currentIndex == operations.size -1 && correctAnswer == totalQuestions) {
                lottieView.visibility=View.VISIBLE
                lottieView.playAnimation() // Animasyonu başlat
            }
            correctPanel.translationY = resultPanelHiddenY(correctPanel)
            correctPanel.visibility = View.VISIBLE
            correctPanel.alpha = 0f

            // Overlay'i görünür yap
            binding.root.findViewById<View>(R.id.overlay).visibility = View.VISIBLE

            // Control button'u devre dışı bırak
            controlButton.isClickable = false
            controlButton.isFocusable = false
            controlButton.setOnTouchListener(null)

            val continueBtn = correctPanel.findViewById<Button>(R.id.continueButton)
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
                            if (isResultPanelAnimating) return@setOnTouchListener true
                            isResultPanelAnimating = true
                            currentIndex++
                            com.example.app.homework.DepthPress.up(v)
                            resetAbacus()
                            binding.root.findViewById<View>(R.id.overlay).visibility = View.GONE
                            
                            // Kontrol butonunu 0.2 saniye sonra tekrar aktif et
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
            
            // Control button'u devre dışı bırak
            controlButton.isClickable = false
            controlButton.isFocusable = false
            controlButton.setOnTouchListener(null)

            isResultPanelAnimating = true
            
            //correctAnswerText.text = incorrectText()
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
                            if (isResultPanelAnimating) return@setOnTouchListener true
                            // "Birlikte bakalım mı?" balonu bu yanlışa ait: sonraki soruda kalmasın.
                            reviewNudge?.hide()
                            isResultPanelAnimating = true
                            currentIndex++
                            com.example.app.homework.DepthPress.up(v)
                            resetAbacus()
                            binding.root.findViewById<View>(R.id.overlay).visibility = View.GONE

                            // Kontrol butonunu 0.7 saniye sonra tekrar aktif et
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

    private fun showLessonResult() {
        LessonProgressDiag.log(
            "AbacusFragment.showLessonResult",
            "CALLED alreadyShown=$lessonResultShown mapIdx=$mapFragmentStepIndex " +
                "part=${GlobalLessonData.globalPartId} correctAnswer=$correctAnswer totalQuestions=$totalQuestions" +
                if (lessonResultShown) " -> DUPLICATE CALL (şüpheli, muhtemelen hızlı çift tıklama)" else "",
        )
        lessonResultShown = true
        val lessonResultFragment = LessonResult()
        val lessonResultFalse = LessonResultFalse()

        // Başarı oranını hesapla
        val successRate = if (totalQuestions > 0) {
            (correctAnswer.toFloat() / totalQuestions.toFloat()) * 100
        } else {
            0f
        }
        val dersPuani = (successRate * 5f).toInt()

        val args = Bundle().apply {
            putInt("correctAnswers", correctAnswer)
            putInt("totalQuestions", totalQuestions)
            putFloat("successRate", successRate)
            putInt("dersPuani", dersPuani)
            putLong("questionElapsedMs", System.currentTimeMillis() - questionSessionStartMs)
            // Tip bilgisi burada kesin; sonuç ekranında GlobalLessonData listesi asenkron
            // yenilenmiş olabildiği için indeks aramasına güvenilmiyor.
            putBoolean("isLessonTypeItem", lessonItem.type == LessonItem.TYPE_LESSON)
        }
        lessonResultFragment.arguments = args
        val argsFalse = Bundle().apply {
            putInt("correctAnswers", correctAnswer)
            putInt("totalQuestions", totalQuestions)
            putFloat("successRate", successRate)
            putInt("dersPuani", dersPuani)
            putBoolean("isLessonTypeItem", lessonItem.type == LessonItem.TYPE_LESSON)
        }
        lessonResultFalse.arguments = argsFalse

        // Yeni fragment'ı abacus container'a ekle
        if (successRate < 75f) {
            parentFragmentManager.beginTransaction()
                .setCustomAnimations(
                    R.anim.queue_screen_in,
                    R.anim.queue_screen_out
                )
                .replace(R.id.abacusFragmentContainer, lessonResultFalse)
                .commit()
        } else {
            parentFragmentManager.beginTransaction()
                .setCustomAnimations(
                    R.anim.queue_screen_in,
                    R.anim.queue_screen_out
                )
                .replace(R.id.abacusFragmentContainer, lessonResultFragment)
                .commit()
        }
    }

    /**
     * Son soru bitince sonuç ekranına geçer.
     *
     * Eskiden önce ders sonu anketi ([QuestionPanelFragment]) açılıyor, sonuç ekranı anket
     * kapanınca geliyordu. Anket artık yalnızca tutorial sonunda var
     * ([TutorialQuestionPanelFragment]); buradan doğrudan sonuca geçiliyor.
     *
     * Anket araya girerken bu fragment gizleniyordu, ikinci bir dokunma buraya ulaşamıyordu.
     * Artık öyle bir kalkan yok; ikinci çağrı ikinci bir sonuç ekranı açmasın diye kapı var.
     */
    private fun finishLesson() {
        LessonProgressDiag.log(
            "AbacusFragment.finishLesson",
            "CALLED alreadyFinished=$lessonFinishStarted mapIdx=$mapFragmentStepIndex " +
                "part=${GlobalLessonData.globalPartId} currentIndex=$currentIndex totalQuestions=$totalQuestions" +
                if (lessonFinishStarted) " -> DUPLICATE CALL (şüpheli, muhtemelen hızlı çift tıklama)" else "",
        )
        if (lessonFinishStarted) return
        lessonFinishStarted = true
        stopTimer() // Sonuç ekranındayken timer çalışmasın diye durduruyoruz.
        if (lessonItem.type == LessonItem.TYPE_CHEST) {
            val (carpan, toplamPuan) = calculateChestScore(currentSuccessRate(), currentTime)
            if (toplamPuan < ChestTypeProgressHelper.PASS_SCORE) {
                showLessonResultFalseOnly(true)
            } else {
                showChestResult(carpan, toplamPuan)
            }
        } else {
            showLessonResult()
        }
    }

    private fun currentSuccessRate(): Float {
        return if (totalQuestions > 0) {
            (correctAnswer.toFloat() / totalQuestions.toFloat()) * 100
        } else {
            0f
        }
    }

    private fun showLessonResultFalseOnly(isChestFailure: Boolean = false) {
        val lessonResultFalse = LessonResultFalse()
        val successRate = currentSuccessRate()
        val dersPuani = (successRate * 5f).toInt()
        val argsFalse = Bundle().apply {
            putInt("correctAnswers", correctAnswer)
            putInt("totalQuestions", totalQuestions)
            putFloat("successRate", successRate)
            putInt("dersPuani", dersPuani)
            putBoolean("isChestFailure", isChestFailure)
            putBoolean("isLessonTypeItem", lessonItem.type == LessonItem.TYPE_LESSON)
        }
        lessonResultFalse.arguments = argsFalse

        parentFragmentManager.beginTransaction()
            .setCustomAnimations(
                R.anim.queue_screen_in,
                R.anim.queue_screen_out
            )
            .replace(R.id.abacusFragmentContainer, lessonResultFalse)
            .commit()
    }

    private fun showChestResult(carpan: Float, toplamPuan: Int) {
        val chestResultFragment = ChestResult()

        val successRate = currentSuccessRate()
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
        stopTimer()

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


    private fun abacusModeButtonClick() {
        if (!isAbacusSettingsPanelOpen) {
            // Panelı aç: 0 → 25. frame
            binding.abacusModeButton.setMinAndMaxFrame(0, 25)
            binding.abacusModeButton.playAnimation()
            showAbacusSettingsPanel()
        } else {
            // Panelı kapat: 25 → 45. frame
            binding.abacusModeButton.setMinAndMaxFrame(25, 45)
            binding.abacusModeButton.playAnimation()
            hideAbacusSettingsPanel()
        }
    }

    private fun abacusModeVisibility() {
        binding.abacusModeButton.visibility = View.VISIBLE
        if (lessonItem.isBlinding == true) {
            binding.abacusModeButton.visibility = View.GONE
            return
        }
        if (globalPartId == 1) {
            if(mapFragmentStepIndex == 1){
                binding.abacusModeButton.visibility = View.GONE
                binding.rulesBookButton.visibility = View.GONE
            }
            val firstChestIndex = GlobalLessonData.lessonItems.indexOfFirst { it.type == LessonItem.TYPE_CHEST }
            if (firstChestIndex != -1 && mapFragmentStepIndex < firstChestIndex) {
                binding.abacusModeButton.visibility = View.GONE
            } else if (firstChestIndex == -1 && mapFragmentStepIndex <= 3) {
                binding.abacusModeButton.visibility = View.GONE
            }
        }
    }

    private fun showAbacusSettingsPanel() {
        resetAbacus()
        abacusController.setEnabled(false)
        isAbacusSettingsPanelOpen = true
        com.example.app.abacus.AbacusSettingsPanel.slideIn(binding.abacusSettingsPanel)
    }

    private fun hideAbacusSettingsPanel() {
        abacusController.setEnabled(true)
        isAbacusSettingsPanelOpen = false
        com.example.app.abacus.AbacusSettingsPanel.slideOut(binding.abacusSettingsPanel)
    }

    private fun setAllBeadsScale(scaleX: Float?, scaleY: Float?) {
        val allViews = getAllChildren(binding.abacusContainer)
        for (v in allViews) {
            if (v.id != View.NO_ID) {
                try {
                    val idName = resources.getResourceEntryName(v.id)
                    if (idName.contains("bead") && v is ImageView) {
                        scaleX?.let { v.scaleX = it }
                        scaleY?.let { v.scaleY = it }
                    }
                } catch (e: Exception) {
                    // Ignore views without resource names
                }
            }
        }
    }

    private fun setAllBeadsMargins(marginTopDp: Float?, marginBottomDp: Float?) {
        val density = resources.displayMetrics.density
        val allViews = getAllChildren(binding.abacusContainer)
        for (v in allViews) {
            if (v.id != View.NO_ID) {
                try {
                    val idName = resources.getResourceEntryName(v.id)
                    if (idName.contains("bead") && v is ImageView) {
                        if (marginTopDp != null && idName.contains("top")) {
                            val params = v.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                            params?.topMargin = (marginTopDp * density).toInt()
                            v.layoutParams = params
                        }
                        if (marginBottomDp != null && idName.contains("bottom")) {
                            val params = v.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                            val baseMarginDp = when {
                                idName.contains("bottom1") -> 82f
                                idName.contains("bottom2") -> 58f
                                idName.contains("bottom3") -> 34f
                                idName.contains("bottom4") -> 10f
                                else -> 0f
                            }
                            params?.bottomMargin = ((baseMarginDp + marginBottomDp) * density).toInt()
                            v.layoutParams = params
                        }
                    }
                } catch (e: Exception) {
                    // Ignore views without resource names
                }
            }
        }
    }


    private fun getAllChildren(v: View): List<View> {
        val visited = ArrayList<View>()
        val unvisited = ArrayList<View>()
        unvisited.add(v)
        while (unvisited.isNotEmpty()) {
            val child = unvisited.removeAt(0)
            visited.add(child)
            if (child is ViewGroup) {
                for (i in 0 until child.childCount) {
                    unvisited.add(child.getChildAt(i))
                }
            }
        }
        return visited
    }


    private fun loadAbacusSettings() {
        val prefs = requireContext().getSharedPreferences("AbacusUISettings", android.content.Context.MODE_PRIVATE)
        savedAbacusScaleX = prefs.getFloat("savedAbacusScaleX", 1.0f)
        savedAbacusScaleY = prefs.getFloat("savedAbacusScaleY", 1.0f)
        savedAbacusMarginBottomDp = prefs.getFloat("savedAbacusMarginBottomDp", 0f)
        savedBeadScaleX = prefs.getFloat("savedBeadScaleX", 1.0f)
        savedBeadScaleY = prefs.getFloat("savedBeadScaleY", 1.0f)
        savedBeadMarginTopDp = prefs.getFloat("savedBeadMarginTopDp", 0f)
        savedBeadMarginBottomDp = prefs.getFloat("savedBeadMarginBottomDp", 0f)
    }

    private fun saveAbacusSettings() {
        val prefs = requireContext().getSharedPreferences("AbacusUISettings", android.content.Context.MODE_PRIVATE)
        prefs.edit().apply {
            putFloat("savedAbacusScaleX", savedAbacusScaleX)
            putFloat("savedAbacusScaleY", savedAbacusScaleY)
            putFloat("savedAbacusMarginBottomDp", savedAbacusMarginBottomDp)
            putFloat("savedBeadScaleX", savedBeadScaleX)
            putFloat("savedBeadScaleY", savedBeadScaleY)
            putFloat("savedBeadMarginTopDp", savedBeadMarginTopDp)
            putFloat("savedBeadMarginBottomDp", savedBeadMarginBottomDp)
            apply()
        }
    }

    private fun clearAbacusSettings() {
        val prefs = requireContext().getSharedPreferences("AbacusUISettings", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
        savedAbacusScaleX = 1.0f
        savedAbacusScaleY = 1.0f
        savedAbacusMarginBottomDp = 0f
        savedBeadScaleX = 1.0f
        savedBeadScaleY = 1.0f
        savedBeadMarginTopDp = 0f
        savedBeadMarginBottomDp = 0f
    }
    private fun setupAbacusSettingsPanel() {
        loadAbacusSettings()

        val density = resources.displayMetrics.density

        abacusSideFit?.detach()
        abacusSideFit = AbacusSideButtonFit(
            abacus = binding.abacusContainer,
            sideButtons = listOf(binding.fabHint, binding.askQuestionButton, binding.rulesPanelButton, binding.abacusModeButton),
            gapPx = 6f * density,
        ).also {
            it.attach()
            it.setUserScale(savedAbacusScaleX, savedAbacusScaleY)
        }
        val initParams = binding.abacusContainer.layoutParams as? android.view.ViewGroup.MarginLayoutParams
        if (savedAbacusMarginBottomDp > 0f) {
            initParams?.bottomMargin = (savedAbacusMarginBottomDp * density).toInt()
            binding.abacusContainer.layoutParams = initParams
        }

        if (savedAbacusMarginBottomDp == 0f) {
            val params = binding.abacusContainer.layoutParams as? android.view.ViewGroup.MarginLayoutParams
            savedAbacusMarginBottomDp = (params?.bottomMargin ?: 0) / density
        }

        // Abacus boyutları (0.5x ile 2.0x aralığında ayarlansın, progress 0-100)
        binding.seekBarScaleX.progress = ((savedAbacusScaleX - 0.5f) * (100f / 1.5f)).toInt().coerceIn(0, 100)
        binding.seekBarScaleY.progress = ((savedAbacusScaleY - 0.5f) * (100f / 1.5f)).toInt().coerceIn(0, 100)
        binding.seekBarMarginBottom.progress = savedAbacusMarginBottomDp.toInt().coerceIn(0, 100)
        
        // Boncuk boyutları (0.5x ile 2.0x aralığında ayarlansın, progress 0-100)
        binding.seekBarBeadScaleX.progress = ((savedBeadScaleX - 0.5f) * (100f / 1.5f)).toInt().coerceIn(0, 100)
        binding.seekBarBeadScaleY.progress = ((savedBeadScaleY - 0.5f) * (100f / 1.5f)).toInt().coerceIn(0, 100)
        
        binding.seekBarBeadMarginTop.progress = savedBeadMarginTopDp.toInt().coerceIn(0, 30)
        binding.seekBarBeadMarginBottom.progress = savedBeadMarginBottomDp.toInt().coerceIn(0, 50)

        // Panel açıldığında kaydedilmiş boncuk boyutlarını ve boşluklarını uygula
        setAllBeadsScale(savedBeadScaleX, savedBeadScaleY)
        setAllBeadsMargins(savedBeadMarginTopDp, savedBeadMarginBottomDp)

        binding.seekBarScaleX.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val scale = 0.5f + (progress / 100f) * 1.5f
                abacusSideFit?.setUserScaleX(scale)
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })

        binding.seekBarScaleY.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val scale = 0.5f + (progress / 100f) * 1.5f
                abacusSideFit?.setUserScaleY(scale)
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })

        binding.seekBarMarginBottom.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val params = binding.abacusContainer.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                params?.bottomMargin = (progress * density).toInt()
                binding.abacusContainer.layoutParams = params
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })

        binding.seekBarBeadScaleX.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                // 0-100 -> 0.5 - 2.0
                val scale = 0.5f + (progress / 100f) * 1.5f
                setAllBeadsScale(scale, null)
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })

        binding.seekBarBeadScaleY.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val scale = 0.5f + (progress / 100f) * 1.5f
                setAllBeadsScale(null, scale)
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })
        
        binding.seekBarBeadMarginTop.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                setAllBeadsMargins(progress.toFloat(), null)
                binding.abacusContainer.post {
                    if (::abacusController.isInitialized) {
                        val topOffsetPx = progress * density
                        val bottomOffsetPx = binding.seekBarBeadMarginBottom.progress * density
                        abacusController.setBeadMarginOffsets(bottomOffsetPx, topOffsetPx)
                        abacusController.computeMovementDistancesFromLayout(force = true)
                    }
                }
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })

        binding.seekBarBeadMarginBottom.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                setAllBeadsMargins(null, progress.toFloat())
                binding.abacusContainer.post {
                    if (::abacusController.isInitialized) {
                        val topOffsetPx = binding.seekBarBeadMarginTop.progress * density
                        val bottomOffsetPx = progress * density
                        abacusController.setBeadMarginOffsets(bottomOffsetPx, topOffsetPx)
                        abacusController.computeMovementDistancesFromLayout(force = true)
                    }
                }
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })

        binding.abacusSettingsResetButton.setOnClickListener {
            // Default progress for 1.0f on 0.5-2.0 scale is 33
            val defaultProgress = ((1.0f - 0.5f) * (100f / 1.5f)).toInt()
            
            // Abacus default: 1.0f, 1.0f
            binding.seekBarScaleX.progress = defaultProgress
            binding.seekBarScaleY.progress = defaultProgress
            
            // Margin bottom default
            val defaultMarginPx = resources.getDimensionPixelSize(R.dimen.tutorial_abacus_linear_margin_bottom)
            binding.seekBarMarginBottom.progress = (defaultMarginPx / density).toInt()
            
            // Bead default: 1.0f, 1.0f
            binding.seekBarBeadScaleX.progress = defaultProgress
            binding.seekBarBeadScaleY.progress = defaultProgress
            
            binding.seekBarBeadMarginTop.progress = 0
            binding.seekBarBeadMarginBottom.progress = 0
            
            abacusSideFit?.setUserScale(1.0f, 1.0f)
            
            val params = binding.abacusContainer.layoutParams as? android.view.ViewGroup.MarginLayoutParams
            params?.bottomMargin = defaultMarginPx
            binding.abacusContainer.layoutParams = params
            
            setAllBeadsScale(1.0f, 1.0f)
            setAllBeadsMargins(0f, 0f)
            
            clearAbacusSettings()
            
            binding.abacusContainer.post {
                if (::abacusController.isInitialized) {
                    abacusController.setBeadMarginOffsets(0f, 0f)
                    abacusController.computeMovementDistancesFromLayout(force = true)
                }
            }
        }

        binding.abacusSettingsSaveButton.setOnClickListener {
            // Mevcut degerleri kaydet
            // Görünen ölçek değil kullanıcının seçtiği ölçek kaydedilir (sığdırma payı ekrana göre değişir).
            savedAbacusScaleX = abacusSideFit?.userScaleX ?: binding.abacusContainer.scaleX
            savedAbacusScaleY = abacusSideFit?.userScaleY ?: binding.abacusContainer.scaleY
            val params = binding.abacusContainer.layoutParams as? android.view.ViewGroup.MarginLayoutParams
            savedAbacusMarginBottomDp = ((params?.bottomMargin ?: 0) / density)
            
            savedBeadScaleX = 0.5f + (binding.seekBarBeadScaleX.progress / 100f) * 1.5f
            savedBeadScaleY = 0.5f + (binding.seekBarBeadScaleY.progress / 100f) * 1.5f
            
            savedBeadMarginTopDp = binding.seekBarBeadMarginTop.progress.toFloat()
            savedBeadMarginBottomDp = binding.seekBarBeadMarginBottom.progress.toFloat()
            
            // Offset'leri controller'a kaydet
            if (::abacusController.isInitialized) {
                abacusController.setBeadMarginOffsets(
                    savedBeadMarginBottomDp * density,
                    savedBeadMarginTopDp * density
                )
                abacusController.computeMovementDistancesFromLayout(force = true)
                abacusController.forceRecaptureInitialPositions()
            }
            
            saveAbacusSettings()
            
            hideAbacusSettingsPanel()
            binding.abacusModeButton.setMinAndMaxFrame(25, 45)
            binding.abacusModeButton.playAnimation()
        }
        

    }



    private fun isDeviceOnline(context: android.content.Context): Boolean {
        val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return false
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) ||
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
        } else {
            @Suppress("DEPRECATION")
            val info = cm.activeNetworkInfo
            @Suppress("DEPRECATION")
            info != null && info.isConnected
        }
    }
}
