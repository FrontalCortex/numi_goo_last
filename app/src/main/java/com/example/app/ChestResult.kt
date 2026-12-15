package com.example.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.animation.ArgbEvaluator
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Bundle
import android.util.Log
import androidx.fragment.app.Fragment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import com.airbnb.lottie.LottieAnimationView
import com.example.app.GlobalLessonData.globalPartId
import com.example.app.GlobalValues.mapFragmentStepIndex
import com.example.app.databinding.FragmentChestResultBinding
import com.example.app.model.LessonItem
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.max

class ChestResult : Fragment() {
    private var _binding: FragmentChestResultBinding? = null
    private val binding get() = _binding!!

    private lateinit var lessonItem : LessonItem
    private var correctAnswers: Int = 0
    private var totalQuestions: Int = 0
    private var successRate: Float = 0F
    private var time: String = ""
    private var dersPuani: Int = 0
    private var toplamPuan: Int = 0
    private var worstCupTime: Int = 0
    private var questionElapsedMs: Long = -1L
    private var targetTimeSeconds: Int = 0
    private var carpan: Float = 1f
    private var scoreCap: Int = 1
    private var cupPoint2Threshold: Int = 1
    private var displayedScore: Int = 0
    private var hasFinalizedScore: Boolean = false
    private var starSoundPool: SoundPool? = null
    private var starSoundId: Int = 0
    private var isStarSoundLoaded: Boolean = false
    private var star1Played = false
    private var star2Played = false
    private var star3Played = false
    private val runningAnimators = mutableListOf<Animator>()
    private var isViewBeingDestroyed: Boolean = false
    private var shouldIncrementChestRecordBreakMission: Boolean = false


    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentChestResultBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        MainActivityChromeBlocker.acquire(requireActivity())
        isViewBeingDestroyed = false
        lessonItem = LessonManager.getLessonItem(mapFragmentStepIndex)!!
        arguments?.let { bundle ->
            correctAnswers = bundle.getInt("correctAnswers", 0)
            totalQuestions = bundle.getInt("totalQuestions", 0)
            time = bundle.getString("time", "")
            dersPuani = bundle.getInt("dersPuani", 0)
            worstCupTime = bundle.getInt("worstCupTime", 0)
            questionElapsedMs = bundle.getLong("questionElapsedMs", -1L)
            successRate = bundle.getFloat("successRate", 0f)
            targetTimeSeconds = parseTimeToSeconds(time) ?: 0
            carpan = bundle.getFloat("carpan", 1f)
            toplamPuan = bundle.getInt("toplamPuan", 0)
            scoreCap = resolveScoreCap()
            cupPoint2Threshold = resolveCupPoint2Threshold()
        }
        continueFragment()
        prepareInitialUiState()
        setupStarSound()
        playEndMascot()
        setupStarMarkerPositions()
        startRevealSequence()
        record()
    }
    private fun record() {
        if (lessonItem.type != LessonItem.TYPE_CHEST) return
        if (lessonItem.record != null && toplamPuan > lessonItem.record!!) {
            shouldIncrementChestRecordBreakMission = true
        }
        val m = LessonItem.mergeChestRun(lessonItem, toplamPuan, SeasonClock.currentSeason())
        lessonItem.record = m.record
        lessonItem.leaderboardSeasonId = m.leaderboardSeasonId
        lessonItem.leaderboardSeasonBest = m.leaderboardSeasonBest
        // Haftalık kart için sandık süresi (ilk / en iyi): puan süreyi saklamıyor. Arka planda ve ayrı
        // belgeye yazılır; bu ekranın akışını beklemez, hatası akışı durdurmaz (LessonMilestones).
        LessonMilestones.recordChestRun(globalPartId, lessonItem.stableId, successRate, parseTimeToSeconds(time))
    }

    private fun continueFragment() {
        // Göçen düğme (bg_depth_result_continue): basılıyken dudak kadar iner.
        com.example.app.homework.DepthPress.attach(binding.claimButton)
        binding.claimButton.setOnClickListener {
            val shouldPassRecordBreakMission = shouldIncrementChestRecordBreakMission
            shouldIncrementChestRecordBreakMission = false
            val shouldSkipChest =
                lessonItem.type == LessonItem.TYPE_CHEST && lessonItem.stepIsFinish

            MarathonGuideStore.logLessonSnapshot(
                "ChestResult.continue",
                globalPartId,
                mapFragmentStepIndex,
                lessonItem,
            )
            Log.d(
                MarathonGuideStore.LOG_TAG,
                "ChestResult.continue | shouldSkipChest=$shouldSkipChest " +
                    "(ChestFragment atlan─▒r, scheduleIfEligible ├ğa─şr─▒lmaz)",
            )

            if (shouldSkipChest) {
                val idx = mapFragmentStepIndex
                val chestItemBefore = LessonManager.getLessonItem(idx)
                LessonSuccessRateRepository.recordItemReplay(globalPartId, idx)
                if (chestItemBefore?.type == LessonItem.TYPE_CHEST && chestItemBefore.stepIsFinish != true) {
                    (activity as? MainActivity)?.justFinishedChestForRating = true
                }
                var gainedStars = 0
                val shouldIncrementKarate = if (chestItemBefore != null && chestItemBefore.type == LessonItem.TYPE_CHEST) {
                    val karateFlag = ChestTypeProgressHelper.shouldIncrementKarateForFirstThreeStars(chestItemBefore, toplamPuan)
                    val merged = LessonItem.mergeChestRun(chestItemBefore, toplamPuan, SeasonClock.currentSeason())
                    val newRecord = merged.record!!
                    val newIcon = ChestTypeProgressHelper.resolvedChestIcon(chestItemBefore, newRecord)
                    val oldStars = ChestTypeProgressHelper.starCountForChestIcon(chestItemBefore.stepCupIcon)
                    val newStars = ChestTypeProgressHelper.starCountForChestIcon(newIcon)
                    gainedStars = (newStars - oldStars).coerceAtLeast(0)
                    val updated = merged.copy(stepCupIcon = newIcon)
                    LessonManager.updateLessonItem(requireContext(), idx, updated)
                    lessonItem = updated
                    karateFlag
                } else {
                    false
                }

                val beforeSnap = MissionsProgressStore.getSnapshot(requireContext())
                MissionsProgressStore.applyPendingLearningMinutes(requireContext())
                if (shouldPassRecordBreakMission) {
                    MissionsProgressStore.recordChestRecordBreakProgress(requireContext())
                }
                if (gainedStars > 0) {
                    MissionsProgressStore.recordChestStarGainProgress(requireContext(), gainedStars)
                }
                val afterSnap = MissionsProgressStore.getSnapshot(requireContext(), applyCloudHydrate = false)
                val hasMissionProgress = MissionsProgressStore.hasVisibleMissionProgress(requireContext(), beforeSnap, afterSnap)

                fun navigateAfterKaratePayloads(payloads: List<BadgeLevelUpPayload>) {
                    val fm = parentFragmentManager
                    if (hasMissionProgress) {
                        fm.beginTransaction()
                            .setCustomAnimations(
                                R.anim.queue_screen_in,
                                R.anim.queue_screen_out,
                            )
                            .replace(
                                R.id.abacusFragmentContainer,
                                MissionChestRewardFragment.newInstance(
                                    before = beforeSnap,
                                    after = afterSnap,
                                    openBadgeAfterContinue = payloads.isNotEmpty(),
                                    badgePayloadQueue = payloads.map { BadgeProgressFirestore.payloadToQueueItem(it) },
                                ),
                            )
                            .commit()
                    } else {
                        val main = activity as? MainActivity
                        main?.logMapTouchDiag(
                            "ChestResult.claim",
                            "CLAIM_MAP_RETURN",
                            "removeThenPrepare+finalize",
                        )
                        // FragmentTransaction'ın setCustomAnimations'ı burada güvenilir oynamıyor
                        // (abacusFragmentContainer prepareMapReturnAfterLessonClaim içinde GONE'a alınıyor);
                        // bu yüzden view'ı elle kaydırıp animasyon bitince kaldırıyoruz.
                        var mapReturnHandled = false
                        val completeMapReturn: () -> Unit = {
                            if (!mapReturnHandled) {
                                mapReturnHandled = true
                                if (isAdded) {
                                    fm.beginTransaction()
                                        .remove(this@ChestResult)
                                        .commitNowAllowingStateLoss()
                                }
                                main?.prepareMapReturnAfterLessonClaim()
                                main?.let {
                                    it.logTouchDiag("ChestResult.claimAfterRemove.beforeFinalize")
                                    MainActivityChromeBlocker.release(it)
                                    it.finalizeMapReturnAfterLessonClaim(
                                        caller = "ChestResult.claimAfterRemove",
                                        badgePayloads = payloads,
                                        // Derse girerken yakalanan lessonItem; dönüş sırasındaki
                                        // liste temizliğinden etkilenmiyor.
                                        isLessonTypeReturn =
                                            lessonItem.type == LessonItem.TYPE_LESSON,
                                    )
                                }
                            }
                        }
                        // Zemin, kayma BAŞLAMADAN kalkıyor; bkz. [LessonResult]'taki aynı
                        // düzeltme. Zemini completeMapReturn'e bırakmak, yani animasyon
                        // BİTTİKTEN sonraya, haritanın önce görünüp sonra zeminle
                        // kapatılmasına yol açıyor.
                        //
                        // Aşağıdaki rozet dalı zaten [raisePostLessonQueueOverlayEarly]
                        // çağırıyor ama o yalnızca belirli bölümlerde ve KOŞULLU çalışıyor;
                        // buradaki kaldırma koşulsuz ve her dönüşü kapsıyor.
                        main?.raisePostLessonBackdropForHandoff("ChestResult.claim")
                        val rootView = binding.root
                        rootView.animate()
                            // Sola çıkıyor: ders sonrası zincirindeki bütün ekranlar gibi.
                            .translationX(-rootView.width.toFloat() * RtlSupport.endSign(rootView))
                            .setDuration(400L)
                            .withEndAction { completeMapReturn() }
                            .start()
                        // Animasyon kesintiye uğrar da withEndAction hiç çalışmazsa (arka plana alma,
                        // view'ın penceresinden kopması vb.) haritaya dönüşü garantiye alan yedek.
                        android.os.Handler(android.os.Looper.getMainLooper())
                            .postDelayed({ completeMapReturn() }, 700L)
                    }
                }

                // Arayüzü anında ilerlet (0ms gecikme)
                navigateAfterKaratePayloads(emptyList())

                val shouldIncrementTornado = globalPartId == 4
                val shouldIncrementVolcano = globalPartId == 8
                if (shouldIncrementKarate || shouldIncrementTornado || shouldIncrementVolcano) {
                    val safeFm = parentFragmentManager
                    val safeActivity = activity as? MainActivity
                    GlobalValues.pendingBadgeFirestoreOperation = true
                    // Rozet kontrolü asenkron (Firestore round-trip) — sonucu netleşene kadar
                    // haritayı erkenden kilitle (bkz. ChestFragment'teki aynı düzeltme).
                    (safeActivity?.supportFragmentManager?.findFragmentById(R.id.fragmentContainerID) as? MapFragment)
                        ?.lockTouchForPendingOverlay()
                    // Zemin de şimdi kalksın: bu ekran birazdan görünmez olacak ve rozet
                    // gelene kadar arada harita açığa çıkıyor (bkz. ChestFragment'teki aynı düzeltme).
                    safeActivity?.raisePostLessonQueueOverlayEarly()
                    BadgeProgressFirestore.incrementBadgeProgressAndDetectLevelUp(
                        incrementDart = false,
                        incrementBowlingBy = 0,
                        incrementKarate = shouldIncrementKarate,
                        incrementRocketDailyLessons = false,
                        incrementGolf = false,
                        incrementTornado = shouldIncrementTornado,
                        incrementVolcano = shouldIncrementVolcano,
                        onDone = { payloads ->
                            GlobalValues.pendingBadgeFirestoreOperation = false
                            (safeActivity?.supportFragmentManager?.findFragmentById(R.id.fragmentContainerID) as? MapFragment)
                                ?.enableMapTouchRouting()
                            if (payloads.isNotEmpty()) {
                                val stringPayloads = payloads.map { BadgeProgressFirestore.payloadToQueueItem(it) }
                                val missionFragment = safeFm.findFragmentById(R.id.abacusFragmentContainer) as? MissionChestRewardFragment
                                if (missionFragment != null && missionFragment.isAdded) {
                                    missionFragment.setBadgePayloads(stringPayloads)
                                } else if (safeActivity != null) {
                                    safeActivity.enqueuePendingBadgePayloads(payloads, stringPayloads)
                                }
                            } else {
                                safeActivity?.tryShowPendingMarathonGuideOnMap("ChestResult.badgeFirestoreOnDone.noPayloads")
                            }
                        },
                    )
                }
            } else {
                parentFragmentManager.beginTransaction()
                    // Girişe BİLEREK animasyon verilmiyor.
                    //
                    // Denendi: girişe de kayma verilince iki ekranın arasında boşluk
                    // açılıyor ve abacusFragmentContainer saydam olduğu için o boşluktan
                    // HARİTA görünüyor. Kabı opak yapmak da çözüm değil — o zaman ders
                    // ekranları haritanın üstüne kayarken arkada harita yerine düz bir
                    // panel kalıyor (bkz. activity_main.xml'deki kap yorumu).
                    //
                    // Bu haliyle gelen ChestFragment tam ekran ve opak olduğu için boşluk
                    // hiç oluşmuyor; ekran kaymadan, anında değişiyor. Gerçekten kayması
                    // istenirse geçiş boyunca postLessonBackdrop kaldırılmalı (8dp, bu
                    // kabın altında) — o zaman boşluktan harita değil zemin görünür.
                    .setCustomAnimations(0, R.anim.queue_screen_out)
                    .replace(
                        R.id.abacusFragmentContainer,
                        ChestFragment().apply {
                            arguments = Bundle().apply {
                                putBoolean(ARG_PENDING_CHEST_RECORD_BREAK_MISSION, shouldPassRecordBreakMission)
                                putFloat("successRate", successRate)
                                putInt("toplamPuan", toplamPuan)
                                putInt("dersPuani", dersPuani)
                                putLong("questionElapsedMs", questionElapsedMs)
                            }
                        },
                    )
                    .commit()
            }
        }
    }

    /**
     * Sandık sonucu Sobi'si: dersle aynı torbadan sıradaki sahne ([LessonEndMascot]).
     * Ekran sağdan kayarak girerken Sobi bekliyor; giriş bitince sahne başlıyor.
     */
    private fun playEndMascot() {
        val emote = LessonEndMascot.nextSuccess(requireContext())
        binding.mascotView.postDelayed({ _binding?.mascotView?.play(emote) }, LessonEndMascot.ENTER_DELAY_MS)
    }

    private fun prepareInitialUiState() {
        binding.claimButton.isEnabled = false
        binding.claimButton.visibility = View.INVISIBLE
        binding.claimButton.alpha = 0f
        binding.successRate.text = "0%"
        binding.totalScoreLargeText.text = "0"
        displayedScore = 0
        hasFinalizedScore = false
        updateScoreProgressBar(animatedScore = 0, previousScore = 0)
        binding.totalTime.text = "0:00"
        binding.multiplierText.text = "x0.00"
        binding.timeBox.alpha = 0f
        binding.timeBox.visibility = View.INVISIBLE
        binding.multiplierBubble.alpha = 0f
        binding.multiplierBubble.visibility = View.INVISIBLE
        binding.scoreImpactFlash.alpha = 0f
        binding.scoreImpactFlash.visibility = View.INVISIBLE
        star1Played = false
        star2Played = false
        star3Played = false
        resetStarMarker(binding.starMarker1)
        resetStarMarker(binding.starMarker2)
        resetStarMarker(binding.starMarker3)
    }

    private fun startRevealSequence() {
        if (successRate.toInt() <= 0) {
            startPhase2()
            return
        }
        val phase1ScoreAnimator = ValueAnimator.ofInt(0, dersPuani).apply {
            duration = 2000L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val scoreValue = it.animatedValue as Int
                binding.totalScoreLargeText.text = scoreValue.toString()
                updateScoreProgressBar(animatedScore = scoreValue, previousScore = displayedScore)
                displayedScore = scoreValue
            }
        }
        val phase1SuccessAnimator = ValueAnimator.ofInt(0, successRate.toInt()).apply {
            duration = 2000L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                binding.successRate.text = "${it.animatedValue as Int}%"
            }
        }
        val phase1Set = AnimatorSet().apply {
            playTogether(phase1ScoreAnimator, phase1SuccessAnimator)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    startPhase2()
                }
            })
        }
        trackAndStart(phase1Set)
    }

    private fun startPhase2() {
        binding.timeBox.visibility = View.VISIBLE
        trackAndStart(
            ObjectAnimator.ofFloat(binding.timeBox, View.ALPHA, 0f, 1f).apply {
                duration = 220L
            }
        )
        binding.multiplierBubble.visibility = View.INVISIBLE
        binding.multiplierBubble.alpha = 0f
        positionBubbleOverTimeBox {
            binding.multiplierBubble.visibility = View.VISIBLE
            binding.multiplierBubble.alpha = 1f
        }

        val phase2TimeAnimator = ValueAnimator.ofInt(0, targetTimeSeconds).apply {
            duration = 2000L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                binding.totalTime.text = formatSeconds(it.animatedValue as Int)
            }
        }
        val phase2CarpanAnimator = ValueAnimator.ofFloat(0f, carpan).apply {
            duration = 2000L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val value = it.animatedValue as Float
                binding.multiplierText.text = "x${String.format("%.2f", value)}"
            }
        }
        val phase2Set = AnimatorSet().apply {
            playTogether(phase2TimeAnimator, phase2CarpanAnimator)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    animateBubbleToScore()
                }
            })
        }
        trackAndStart(phase2Set)
    }

    private fun animateBubbleToScore() {
        if (hasFinalizedScore) return
        val bubbleLoc = IntArray(2)
        val scoreLoc = IntArray(2)
        binding.multiplierBubble.getLocationInWindow(bubbleLoc)
        binding.totalScoreLargeText.getLocationInWindow(scoreLoc)

        val bubbleCenterX = bubbleLoc[0] + binding.multiplierBubble.width / 2f
        val bubbleCenterY = bubbleLoc[1] + binding.multiplierBubble.height / 2f
        val scoreCenterX = scoreLoc[0] + binding.totalScoreLargeText.width / 2f
        val scoreCenterY = scoreLoc[1] + binding.totalScoreLargeText.height / 2f
        val deltaX = scoreCenterX - bubbleCenterX
        val deltaY = scoreCenterY - bubbleCenterY

        val moveX = ObjectAnimator.ofFloat(binding.multiplierBubble, View.TRANSLATION_X, 0f, deltaX)
        val moveY = ObjectAnimator.ofFloat(binding.multiplierBubble, View.TRANSLATION_Y, 0f, deltaY)
        val moveSet = AnimatorSet().apply {
            duration = 650L
            interpolator = DecelerateInterpolator(1.4f)
            playTogether(moveX, moveY)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (hasFinalizedScore) return
                    playScoreImpactAndFinalize()
                }
            })
        }
        trackAndStart(moveSet)
    }

    private fun playScoreImpactAndFinalize() {
        val rootLoc = IntArray(2)
        val scoreLoc = IntArray(2)
        binding.root.getLocationInWindow(rootLoc)
        binding.totalScoreLargeText.getLocationInWindow(scoreLoc)
        val impactX = scoreLoc[0] - rootLoc[0] + (binding.totalScoreLargeText.width / 2f) - (binding.scoreImpactFlash.width / 2f)
        val impactY = scoreLoc[1] - rootLoc[1] + (binding.totalScoreLargeText.height / 2f) - (binding.scoreImpactFlash.height / 2f)

        binding.scoreImpactFlash.x = impactX
        binding.scoreImpactFlash.y = impactY
        binding.scoreImpactFlash.visibility = View.VISIBLE
        binding.scoreImpactFlash.scaleX = 0.5f
        binding.scoreImpactFlash.scaleY = 0.5f

        val flashAlpha = ObjectAnimator.ofFloat(binding.scoreImpactFlash, View.ALPHA, 0f, 1f, 0f).apply {
            duration = 100L
        }
        val flashScaleX = ObjectAnimator.ofFloat(binding.scoreImpactFlash, View.SCALE_X, 0.5f, 2f).apply {
            duration = 100L
        }
        val flashScaleY = ObjectAnimator.ofFloat(binding.scoreImpactFlash, View.SCALE_Y, 0.5f, 2f).apply {
            duration = 100L
        }
        val impactSet = AnimatorSet().apply {
            playTogether(flashAlpha, flashScaleX, flashScaleY)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (hasFinalizedScore) return
                    binding.scoreImpactFlash.visibility = View.INVISIBLE
                    binding.multiplierBubble.visibility = View.INVISIBLE
                    animateFinalScoreTransition()
                }
            })
        }
        trackAndStart(impactSet)
    }

    private fun animateFinalScoreTransition() {
        if (hasFinalizedScore) return
        val startScore = displayedScore
        if (startScore == toplamPuan) {
            finalizeScoreDisplay()
            return
        }
        val finalScoreAnimator = ValueAnimator.ofInt(startScore, toplamPuan).apply {
            duration = 2000L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val scoreValue = it.animatedValue as Int
                binding.totalScoreLargeText.text = scoreValue.toString()
                updateScoreProgressBar(animatedScore = scoreValue, previousScore = displayedScore)
                displayedScore = scoreValue
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (hasFinalizedScore) return
                    finalizeScoreDisplay()
                }
            })
        }
        trackAndStart(finalScoreAnimator)
    }

    private fun finalizeScoreDisplay() {
        if (hasFinalizedScore) return
        hasFinalizedScore = true
        binding.scoreImpactFlash.visibility = View.INVISIBLE
        binding.multiplierBubble.visibility = View.INVISIBLE
        updateScoreProgressBar(animatedScore = toplamPuan, previousScore = displayedScore)
        displayedScore = toplamPuan
        binding.totalScoreLargeText.text = toplamPuan.toString()
        playFinalScorePop()
        playClaimButtonAppear()
    }

    private fun playClaimButtonAppear() {
        binding.claimButton.alpha = 0f
        binding.claimButton.visibility = View.VISIBLE
        binding.claimButton.isEnabled = true

        trackAndStart(
            ObjectAnimator.ofFloat(binding.claimButton, View.ALPHA, 0f, 1f).apply {
                duration = 300L
            }
        )
    }

    private fun playFinalScorePop() {
        val popX = ObjectAnimator.ofFloat(binding.totalScoreLargeText, View.SCALE_X, 1f, 1.1f, 1f).apply {
            duration = 260L
        }
        val popY = ObjectAnimator.ofFloat(binding.totalScoreLargeText, View.SCALE_Y, 1f, 1.1f, 1f).apply {
            duration = 260L
        }
        trackAndStart(AnimatorSet().apply { playTogether(popX, popY) })
    }

    private fun positionBubbleOverTimeBox(onPositioned: (() -> Unit)? = null) {
        binding.root.post {
            val rootLoc = IntArray(2)
            val timeLoc = IntArray(2)
            binding.root.getLocationInWindow(rootLoc)
            binding.timeBox.getLocationInWindow(timeLoc)
            val centerX = timeLoc[0] - rootLoc[0] + (binding.timeBox.width / 2f) - (binding.multiplierBubble.width / 2f)
            val topY = timeLoc[1] - rootLoc[1] - binding.multiplierBubble.height - 16f
            binding.multiplierBubble.translationX = 0f
            binding.multiplierBubble.translationY = 0f
            binding.multiplierBubble.x = centerX
            binding.multiplierBubble.y = max(0f, topY)
            onPositioned?.invoke()
        }
    }



    private fun updateScoreProgressBar(animatedScore: Int, previousScore: Int) {
        val fill = binding.scoreProgressBarFill
        val empty = binding.scoreProgressBarEmpty

        val clampedScore = animatedScore.coerceIn(0, scoreCap)
        val progress = (clampedScore.toFloat() / scoreCap.toFloat()).coerceIn(0f, 1f)

        val fillParams = fill.layoutParams as android.widget.LinearLayout.LayoutParams
        val emptyParams = empty.layoutParams as android.widget.LinearLayout.LayoutParams
        fillParams.weight = progress
        emptyParams.weight = 1f - progress
        fill.layoutParams = fillParams
        empty.layoutParams = emptyParams

        val colorGreen = Color.parseColor("#7CFC00")
        val colorYellow = Color.parseColor("#FFFF99")
        val colorDarkRed = Color.parseColor("#990000")
        val isIncreasing = animatedScore >= previousScore

        val color = if (isIncreasing) {
            if (progress <= 0.5f) {
                ArgbEvaluator().evaluate(progress * 2f, colorGreen, colorYellow) as Int
            } else {
                ArgbEvaluator().evaluate((progress - 0.5f) * 2f, colorYellow, colorGreen) as Int
            }
        } else {
            ArgbEvaluator().evaluate(progress, colorGreen, colorDarkRed) as Int
        }

        val background = fill.background
        if (background is GradientDrawable) {
            background.setColor(color)
        }

        maybeTriggerStarMarkers(previousScore, animatedScore)
    }



    private fun resolveScoreCap(): Int {
        val currentCupPoint = LessonManager.getLessonItem(mapFragmentStepIndex)?.cupPoint1
        if (currentCupPoint != null && currentCupPoint > 0) return currentCupPoint

        val templateCupPoint = GlobalLessonData.createLessonItems(globalPartId)
            .getOrNull(mapFragmentStepIndex)
            ?.cupPoint1
        if (templateCupPoint != null && templateCupPoint > 0) return templateCupPoint

        return 1
    }

    private fun resolveCupPoint2Threshold(): Int {
        val currentCupPoint2 = LessonManager.getLessonItem(mapFragmentStepIndex)?.cupPoint2
        if (currentCupPoint2 != null && currentCupPoint2 > 0) return currentCupPoint2

        val templateCupPoint2 = GlobalLessonData.createLessonItems(globalPartId)
            .getOrNull(mapFragmentStepIndex)
            ?.cupPoint2
        if (templateCupPoint2 != null && templateCupPoint2 > 0) return templateCupPoint2

        return max(1, scoreCap / 2)
    }

    private fun setupStarMarkerPositions() {
        binding.scoreProgressZone.post {
            val width = binding.scoreProgressZone.width.toFloat().coerceAtLeast(1f)
            placeStarMarker(binding.starMarker1, threshold = ChestTypeProgressHelper.PASS_SCORE, zoneWidth = width)
            placeStarMarker(binding.starMarker2, threshold = cupPoint2Threshold, zoneWidth = width)
            placeStarMarker(binding.starMarker3, threshold = scoreCap, zoneWidth = width)
        }
    }

    private fun placeStarMarker(marker: LottieAnimationView, threshold: Int, zoneWidth: Float) {
        val safeThreshold = threshold.coerceIn(0, scoreCap)
        val ratio = (safeThreshold.toFloat() / scoreCap.toFloat()).coerceIn(0f, 1f)
        val centerX = ratio * zoneWidth
        // Clamp yok: y─▒ld─▒zlar─▒n progress bar s─▒n─▒rlar─▒ d─▒┼ş─▒na ta┼şmas─▒na izin ver.
        val x = centerX - marker.width / 2f
        val barCenterY = binding.scoreProgressBarContainer.y + (binding.scoreProgressBarContainer.height / 2f)
        val y = barCenterY - (marker.height / 2f)
        marker.x = x
        marker.y = y
    }

    private fun maybeTriggerStarMarkers(previousScore: Int, currentScore: Int) {
        val wasAtOrAbovePass = previousScore >= ChestTypeProgressHelper.PASS_SCORE
        val isAtOrAbovePass = currentScore >= ChestTypeProgressHelper.PASS_SCORE
        if (!star1Played && !wasAtOrAbovePass && isAtOrAbovePass) {
            playStarSoundForTier(1)
            playStarOnceAndHold(binding.starMarker1)
            star1Played = true
        }

        val wasAtOrAboveCup2 = previousScore >= cupPoint2Threshold
        val isAtOrAboveCup2 = currentScore >= cupPoint2Threshold
        if (!star2Played && !wasAtOrAboveCup2 && isAtOrAboveCup2) {
            playStarSoundForTier(2)
            playStarOnceAndHold(binding.starMarker2)
            star2Played = true
        }

        val wasAtOrAboveCup1 = previousScore >= scoreCap
        val isAtOrAboveCup1 = currentScore >= scoreCap
        if (!star3Played && !wasAtOrAboveCup1 && isAtOrAboveCup1) {
            playStarSoundForTier(3)
            playStarOnceAndHold(binding.starMarker3)
            star3Played = true
        }
    }

    private fun playStarOnceAndHold(marker: LottieAnimationView) {
        marker.visibility = View.VISIBLE
        marker.repeatCount = 0
        marker.progress = 0f
        marker.playAnimation()
        marker.addAnimatorListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                marker.progress = 1f
                marker.removeAnimatorListener(this)
            }
        })
    }

    private fun resetStarMarker(marker: LottieAnimationView) {
        marker.cancelAnimation()
        marker.progress = 0f
        marker.visibility = View.VISIBLE
    }

    private fun setupStarSound() {
        starSoundPool?.release()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        starSoundPool = SoundPool.Builder()
            .setAudioAttributes(attrs)
            .setMaxStreams(4)
            .build().also { pool ->
                isStarSoundLoaded = false
                starSoundId = pool.load(requireContext(), R.raw.star_sound_effect, 1)
                pool.setOnLoadCompleteListener { _, sampleId, status ->
                    if (status == 0 && sampleId == starSoundId) {
                        isStarSoundLoaded = true
                    }
                }
            }
    }

    private fun playStarSoundForTier(tier: Int) {
        if (!isStarSoundLoaded || starSoundId == 0) return
        // Ses efektleri ayarı kapalıysa çalmıyor (öteki efekt sesleri gibi; önce unutulmuştu).
        val prefs = requireContext().getSharedPreferences("AppPrefs", android.content.Context.MODE_PRIVATE)
        if (!prefs.getBoolean("sound_enabled", true)) return
        val rate = when (tier) {
            1 -> 0.9f  // daha kalin
            2 -> 1.0f  // normal
            3 -> 1.12f // daha ince
            else -> 1.0f
        }
        starSoundPool?.play(starSoundId, 0.1f, 0.1f, 1, 0, rate)
    }

    private fun parseTimeToSeconds(value: String): Int? {
        val parts = value.split(":").map { it.trim() }
        return when (parts.size) {
            2 -> {
                val minutes = parts[0].toIntOrNull() ?: return null
                val seconds = parts[1].toIntOrNull() ?: return null
                minutes * 60 + seconds
            }
            3 -> {
                val hours = parts[0].toIntOrNull() ?: return null
                val minutes = parts[1].toIntOrNull() ?: return null
                val seconds = parts[2].toIntOrNull() ?: return null
                hours * 3600 + minutes * 60 + seconds
            }
            else -> null
        }
    }

    private fun formatSeconds(seconds: Int): String {
        val safeSeconds = max(0, seconds)
        val minutes = safeSeconds / 60
        val remainingSeconds = safeSeconds % 60
        return String.format("%d:%02d", minutes, remainingSeconds)
    }

    private fun trackAndStart(animator: Animator) {
        if (isViewBeingDestroyed || !isAdded || view == null) return
        runningAnimators.add(animator)
        animator.start()
    }

    override fun onDestroyView() {
        isViewBeingDestroyed = true
        hasFinalizedScore = false
        starSoundPool?.release()
        starSoundPool = null
        starSoundId = 0
        isStarSoundLoaded = false
        val animatorsToCancel = runningAnimators.toList()
        runningAnimators.clear()
        animatorsToCancel.forEach { it.cancel() }
        MainActivityChromeBlocker.release(activity)
        super.onDestroyView()
        // View hiyerarşisini bırak (fragment geri yığınında beklerken bellekte kalıyordu).
        _binding = null
    }

    companion object {
        const val ARG_PENDING_CHEST_RECORD_BREAK_MISSION = "pending_chest_record_break_mission"
    }

}
