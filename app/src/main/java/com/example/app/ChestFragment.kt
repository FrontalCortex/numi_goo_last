package com.example.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import com.example.app.databinding.FragmentChestBinding
import com.example.app.GlobalLessonData.globalPartId
import com.example.app.GlobalValues
import com.example.app.GlobalValues.mapFragmentStepIndex
import com.example.app.model.LessonItem
import com.google.firebase.auth.FirebaseAuth

class ChestFragment : Fragment() {
    private var isVideoFlowOpen = false
    private var _binding: FragmentChestBinding? = null
    private val binding get() = _binding!!
    private var icon: Int = 0
    private lateinit var lessonItem : LessonItem
    private var recordScore: Int = 0
    private var lessonSuccessRate: Float = 0f
    /** BlindingLessonFragment'ta soru ekranına giriş anından bu yana geçen süre — lessonSuccessRate finish-time bucket'ı için. */
    private var questionElapsedMs: Long? = null
    private var pendingChestRecordBreakMission: Boolean = false
    private var pendingChestStarGainAmount: Int = 0
    /** Aynı anda yalnızca bir ödül akışı (çift tıklama engeli) */
    private var claimRewardInProgress = false

    private lateinit var loginLauncher: ActivityResultLauncher<Intent>

    /**
     * Yerel (SharedPreferences) görsel durum anahtarı — [LessonAdapter] ile AYNI biçimde
     * üretilmeli, yoksa iki taraf farklı anahtara yazar. Eskiden hiç doldurulmayan `item.id`
     * ve liste sırası kullanılıyordu; artık [LessonItem.stableId].
     *
     * [fallbackIndex] korunmuş imza uyumu için duruyor, anahtara girmiyor.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun lessonProgressKey(item: LessonItem, fallbackIndex: Int): String =
        "${item.type}_${item.stableId}"


    /** [abacusFragmentContainer] üzerinde harita ([coordinator_layout]) dokunuşunu geçirmemek için. */
    private var chestHostView: View? = null
    private var chestHostSavedElevationPx = Float.NaN

    private fun elevateChestOverlayAboveMap() {
        val host = binding.root.parent as? View ?: return
        chestHostView = host
        val base = ViewCompat.getElevation(host).let { if (it.isNaN() || it < 0f) 0f else it }
        chestHostSavedElevationPx = base
        val bumpPx = 16f * resources.displayMetrics.density
        ViewCompat.setElevation(host, base + bumpPx)
    }

    private fun restoreChestOverlayElevation() {
        val h = chestHostView ?: return
        if (!chestHostSavedElevationPx.isNaN()) {
            ViewCompat.setElevation(h, chestHostSavedElevationPx)
        }
        chestHostView = null
        chestHostSavedElevationPx = Float.NaN
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loginLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { _ ->
            val lessonBeforeClaim = LessonManager.getLessonItem(mapFragmentStepIndex)
            val guideScheduled = MarathonGuideStore.scheduleIfEligible(
                requireContext(),
                globalPartId,
                mapFragmentStepIndex,
                lessonBeforeClaim,
                "ChestFragment.loginReturn",
            )
            updateMapProgress()
            val lessonAfterClaim = LessonManager.getLessonItem(mapFragmentStepIndex)
            Log.d(
                MarathonGuideStore.LOG_TAG,
                "ChestFragment.loginReturn | guideScheduled=$guideScheduled stepIsFinishAfter=${lessonAfterClaim?.stepIsFinish}",
            )
            (activity as? MainActivity)?.notifyMapVisibleAfterLessonClaim("ChestFragment.loginReturn")
            parentFragmentManager.beginTransaction()
                .setCustomAnimations(
                    R.anim.queue_screen_in,
                    R.anim.queue_screen_out,
                )
                .remove(this@ChestFragment)
                .commit()
            // Ödül NewChestFragment kapanırken zaten verildi (bkz. showCrystalBreakAtStart); burada tekrar verilmiyor.
            (activity as? MainActivity)?.tryShowPendingMarathonGuideOnMap("ChestFragment.loginReturn")
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentChestBinding.inflate(inflater, container, false)
        return binding.root
    }

    /**
     * İlk tutorial dersini bitiren, henüz hesap açmamış kullanıcıyı login ekranına gönderir.
     * [GlobalValues.currentTutorialNumber] sıfırlanır ki aynı açılışta tekrar tetiklenmesin;
     * `tutorial1_login_flow_pending` bayrağı, girişten dönüldüğünde ders sırasının doğru
     * devam etmesi için [GlobalLessonData] tarafından okunuyor.
     */
    private fun redirectToLoginForFirstTutorial(source: String) {
        // `first_tutorial_shown` artık yazılmıyor: tutorial'in gösterilme şartı bu bayrak
        // değil, cihazda hiç hesap açılıp açılmadığı (bkz. DeviceAccountStore). Eski
        // bayrak yalnızca `currentTutorialNumber == 1` iken yazıldığı için, ilk tutorial
        // başarısız geçildiğinde bir daha hiç yazılmıyor ve tutorial tekrar ediyordu.
        Log.d(MainActivity.FIRST_TUTORIAL_LOG_TAG, "ilk tutorial bitti, girişe yönlendiriliyor: $source")
        requireContext().getSharedPreferences("AppPrefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("tutorial1_login_flow_pending", true)
            .apply()
        GlobalValues.currentTutorialNumber = 0

        // Seri kurulumu artık burada değil, kayıt akışının içinde (bkz. UserInfoFragment):
        // burada sorulduğunda yalnızca temiz kurulumdan gelen kullanıcı yakalanıyordu.
        loginLauncher.launch(
            Intent(requireContext(), LoginStartActivity::class.java)
                .putExtra(LoginStartActivity.EXTRA_BLOCK_BACK, true),
        )
    }

    /** [NewChestFragment] kapanış kayma animasyonuna başlamadan hemen önce çağrılır: ChestFragment'in
     * kendi (boş/eşleşmeyen) ekranı, NewChestFragment kayarken solda ortaya çıkmasın diye görünmez yapılır. */
    fun hideOwnScreenForChestClose() {
        if (_binding != null) {
            binding.root.visibility = View.INVISIBLE
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        MainActivityChromeBlocker.acquire(requireActivity())

        // İlk tutorial dersini bitirip henüz hesap açmamış kullanıcı: sandığı hiç göstermeden
        // login ekranına yönlendir. openChest artık sunucuda ve girişsiz kullanıcıyı
        // "unauthenticated" ile reddediyor — bu kontrol NewChestFragment açılmadan ÖNCE
        // yapılmazsa kullanıcı önce bir "Sandık açılamadı" hatası görüp sonra login'e düşer.
        if (GlobalValues.currentTutorialNumber == 1 && FirebaseAuth.getInstance().currentUser == null) {
            redirectToLoginForFirstTutorial("ChestFragment.onViewCreated")
            return
        }

        // NewChestFragment açılmadan önce sunucu isteğini başlat: ilk açılıştaki Cloud
        // Functions soğuk başlangıç gecikmesi (1-3 sn), buradan NewChestFragment'e kadar
        // geçen animasyon/geçiş süresinin arkasında gizlenir.
        ServerRewards.prefetchChest(NewChestFragment.ChestRarity.COMMON.name)

        // Ders listesi bu an elde değilse (ör. süreç yeniden kurulduktan sonra) `!!` çöküyordu
        // (Crashlytics, sürüm 21: NullPointerException). Sandığı göstermeden haritaya dön; ödül
        // akışı başlamadığı için kaybolan bir şey yok. Dönüş bir sonraki karede: onViewCreated
        // bir fragment işleminin içinden çağrılıyor, burada senkron işlem yapılamaz.
        lessonItem = LessonManager.getLessonItem(mapFragmentStepIndex) ?: run {
            AnalyticsLogger.recordNonFatal(
                "ChestFragment: ders bulunamadı, haritaya dönülüyor",
                IllegalStateException("mapIdx=$mapFragmentStepIndex part=$globalPartId"),
            )
            view.post { returnToMapWithoutLessonItem() }
            return
        }
        recordScore = arguments?.getInt("toplamPuan", arguments?.getInt("dersPuani", 0) ?: 0) ?: 0
        lessonSuccessRate = arguments?.getFloat("successRate", 0f) ?: 0f
        questionElapsedMs = arguments?.getLong("questionElapsedMs", -1L)?.takeIf { it >= 0L }
        pendingChestRecordBreakMission =
            arguments?.getBoolean(ChestResult.ARG_PENDING_CHEST_RECORD_BREAK_MISSION, false) == true
        //record()
        changeCupIcon()
        // ChestFragment'in kendi ödül kutusu (chestImage/goldText/claimRewardButton) kullanıcıya hiç
        // gösterilmiyor; görünen tek ekran NewChestFragment (kristal/sandık mini oyunu). ChestFragment'in
        // KENDİ root'unu burada invisible yapmıyoruz: NewChestFragment bir "post" ile (yani asenkron)
        // eklendiği için araya bir çizim (frame) girip arkadaki haritayı bir an gösterebiliyordu.
        // fragment_chest.xml'in arka planı NewChestFragment'in ilk açılış temasıyla AYNI
        // (@color/background_color) olduğu için bu kısa yükleme anı hiç fark edilmiyor.
        prepareHiddenRewardUi()
        setupClaimRewardButton()
        showCrystalBreakAtStart()
        binding.root.post { elevateChestOverlayAboveMap() }
    }


    private fun setupClaimRewardButton() {
        binding.claimRewardButton.setOnClickListener {
            // Normalde bu dala artık girilmez: aynı kontrol onViewCreated'da NewChestFragment
            // açılmadan önce yapılıyor. Kullanıcı bu ekranın ömrü içinde çıkış yaparsa diye
            // (uzak ihtimal ama zararsız) burada da bırakıldı.
            if (GlobalValues.currentTutorialNumber == 1 && FirebaseAuth.getInstance().currentUser == null) {
                if (claimRewardInProgress) return@setOnClickListener
                claimRewardInProgress = true
                binding.claimRewardButton.isEnabled = false
                redirectToLoginForFirstTutorial("ChestFragment.claim")
                return@setOnClickListener
            }

            if (claimRewardInProgress) return@setOnClickListener
            claimRewardInProgress = true
            binding.claimRewardButton.isEnabled = false

            try {
                LessonProgressDiag.log(
                    "ChestFragment.claim",
                    "ENTER mapIdx=$mapFragmentStepIndex part=$globalPartId tutorial=${GlobalValues.currentTutorialNumber} " +
                        "successRate=$lessonSuccessRate recordScore=$recordScore",
                )
                val beforeSnap = MissionsProgressStore.getSnapshot(requireContext())
                MissionsProgressStore.applyPendingLearningMinutes(requireContext())
                if (pendingChestRecordBreakMission) {
                    MissionsProgressStore.recordChestRecordBreakProgress(requireContext())
                    pendingChestRecordBreakMission = false
                }
                if (pendingChestStarGainAmount > 0) {
                    MissionsProgressStore.recordChestStarGainProgress(requireContext(), pendingChestStarGainAmount)
                    pendingChestStarGainAmount = 0
                }
                val lessonBeforeClaim = LessonManager.getLessonItem(mapFragmentStepIndex)
                if (lessonBeforeClaim?.type == LessonItem.TYPE_CHEST && lessonBeforeClaim.stepIsFinish != true) {
                    (activity as? MainActivity)?.justFinishedChestForRating = true
                }
                LessonProgressDiag.logItem(
                    "ChestFragment.claim",
                    globalPartId,
                    mapFragmentStepIndex,
                    lessonBeforeClaim,
                    "BEFORE updateMapProgress",
                )
                val guideScheduled = MarathonGuideStore.scheduleIfEligible(
                    requireContext(),
                    globalPartId,
                    mapFragmentStepIndex,
                    lessonBeforeClaim,
                    "ChestFragment.claim",
                )
                LessonProgressDiag.log("ChestFragment.claim", "BEFORE updateMapProgress mapIdx=$mapFragmentStepIndex")
                val incrementRocketDailyLessons = updateMapProgress()
                // Ders görev sayaçları updateMapProgress içinde yazılır; afterSnap bundan sonra okunmalı.
                val afterSnap = MissionsProgressStore.getSnapshot(requireContext(), applyCloudHydrate = false)
                LessonProgressDiag.logItemDelta(
                    "ChestFragment.claim",
                    globalPartId,
                    mapFragmentStepIndex,
                    lessonBeforeClaim,
                    LessonManager.getLessonItem(mapFragmentStepIndex),
                )
                val lessonAfterClaim = LessonManager.getLessonItem(mapFragmentStepIndex)
                LessonProgressDiag.logItem(
                    "ChestFragment.claim",
                    globalPartId,
                    mapFragmentStepIndex,
                    lessonAfterClaim,
                    "AFTER updateMapProgress",
                )
                MarathonGuideStore.logLessonSnapshot(
                    "ChestFragment.claimAfterUpdate",
                    globalPartId,
                    mapFragmentStepIndex,
                    lessonAfterClaim,
                )
                Log.d(
                    MarathonGuideStore.LOG_TAG,
                    "ChestFragment.claim | guideScheduled=$guideScheduled stepIsFinishAfter=${lessonAfterClaim?.stepIsFinish}",
                )
                val isPerfectLesson = lessonSuccessRate >= 100f
                val shouldIncrementDartProgress = when (val item = lessonBeforeClaim) {
                    null -> false
                    else ->
                        item.type == LessonItem.TYPE_LESSON &&
                            !item.stepIsFinish &&
                            isPerfectLesson
                }
                val shouldIncrementKarate = when (val item = lessonBeforeClaim) {
                    null -> false
                    else -> ChestTypeProgressHelper.shouldIncrementKarateForFirstThreeStars(item, recordScore)
                }
                val completedMissionCount = countCompletedMissions(beforeSnap, afterSnap)

                // Kupa Yolu tetikleyici: part 1-6'daki son TYPE_CHEST tamamlandıysa bayrak set et.
                // proceedWithResult içindeki tüm akış (Görev / Rozet) bitmeden TasksFragment onResume tarafından tüketilmez.
                val isLastChestOfCupPathPart = lessonAfterClaim?.let { afterItem ->
                    if (afterItem.type == LessonItem.TYPE_CHEST && afterItem.stepIsFinish && globalPartId in 1..6) {
                        val allChestsInPart = GlobalLessonData.lessonItems.filter {
                            it.type == LessonItem.TYPE_CHEST
                        }
                        val lastChest = allChestsInPart.lastOrNull()
                        lastChest != null && lastChest.mapFragmentIndex != null && lastChest.mapFragmentIndex == afterItem.mapFragmentIndex
                    } else false
                } == true

                if (isLastChestOfCupPathPart) {
                    GlobalValues.pendingCupPathRevealPartId = globalPartId
                }

                val proceedWithResult: (List<BadgeLevelUpPayload>) -> Unit = { levelUpPayloads ->
                    val fm = parentFragmentManager
                    val hostContainerId = (requireView().parent as View).id
                    if (hostContainerId == View.NO_ID) {
                        Log.e("ChestFragment", "ChestFragment host container id yok")
                        claimRewardInProgress = false
                        if (isAdded && _binding != null) {
                            binding.claimRewardButton.isEnabled = true
                        }
                    } else {
                        val hasMissionProgress = MissionsProgressStore.hasVisibleMissionProgress(requireContext(), beforeSnap, afterSnap)
                        val missionCounterDelta = beforeSnap.dailyStepFinishCount != afterSnap.dailyStepFinishCount ||
                            beforeSnap.weeklyStepFinishCount != afterSnap.weeklyStepFinishCount ||
                            beforeSnap.dailyStepIncrementCount != afterSnap.dailyStepIncrementCount ||
                            beforeSnap.weeklyStepIncrementCount != afterSnap.weeklyStepIncrementCount ||
                            beforeSnap.dailyPerfectStepIncrementCount != afterSnap.dailyPerfectStepIncrementCount ||
                            beforeSnap.weeklyPerfectStepIncrementCount != afterSnap.weeklyPerfectStepIncrementCount ||
                            beforeSnap.dailyChestRecordBreakCount != afterSnap.dailyChestRecordBreakCount ||
                            beforeSnap.weeklyChestRecordBreakCount != afterSnap.weeklyChestRecordBreakCount ||
                            beforeSnap.dailyChestStarGainCount != afterSnap.dailyChestStarGainCount ||
                            beforeSnap.weeklyChestStarGainCount != afterSnap.weeklyChestStarGainCount ||
                            beforeSnap.dailyLearnMinutesCount != afterSnap.dailyLearnMinutesCount ||
                            beforeSnap.weeklyLearnMinutesCount != afterSnap.weeklyLearnMinutesCount
                        LessonProgressDiag.logMissionPanelDecision(
                            "ChestFragment.proceed",
                            requireContext(),
                            beforeSnap,
                            afterSnap,
                            hasMissionProgress,
                        )
                        Log.d(
                            MarathonGuideStore.LOG_TAG,
                            "ChestFragment.proceed | hasMissionProgress=$hasMissionProgress " +
                                "guideScheduled=$guideScheduled badgeQueue=${levelUpPayloads.size} " +
                                "missionSnapLocalOnly=true",
                        )
                        if (hasMissionProgress) {
                            BadgeDiagnostics.log("ChestFragment proceedWithResult routing to MissionChestRewardFragment with levelUpPayloads=${levelUpPayloads.size}")
                            LessonProgressDiag.recordClaim(
                                mapIdx = mapFragmentStepIndex,
                                partId = globalPartId,
                                itemAfter = lessonAfterClaim,
                                route = "MISSION_PANEL",
                                hasMissionProgress = true,
                                missionCounterDelta = missionCounterDelta,
                                incrementRocketDailyLessons = incrementRocketDailyLessons,
                                tutorialNumber = GlobalValues.currentTutorialNumber,
                            )
                            fm.beginTransaction()
                                // Görev ilerlemesi paneli de zincirin parçası: sağdan girer,
                                // sola çıkar. Eskiden SOLDAN giriyordu, yani sandık sola
                                // çıkarken bu da soldan geliyor ve ikisi çakışıyordu.
                                .setCustomAnimations(
                                    R.anim.queue_screen_in,
                                    R.anim.queue_screen_out,
                                )
                                .replace(
                                    hostContainerId,
                                    MissionChestRewardFragment.newInstance(
                                        before = beforeSnap,
                                        after = afterSnap,
                                        openBadgeAfterContinue = levelUpPayloads.isNotEmpty(),
                                        badgePayloadQueue = levelUpPayloads.map { BadgeProgressFirestore.payloadToQueueItem(it) },
                                        isLessonTypeReturn = lessonItem.type == LessonItem.TYPE_LESSON,
                                    ),
                                )
                                .commitNowAllowingStateLoss()
                        } else {
                            LessonProgressDiag.recordClaim(
                                mapIdx = mapFragmentStepIndex,
                                partId = globalPartId,
                                itemAfter = lessonAfterClaim,
                                route = "MAP_DIRECT",
                                hasMissionProgress = false,
                                missionCounterDelta = missionCounterDelta,
                                incrementRocketDailyLessons = incrementRocketDailyLessons,
                                tutorialNumber = GlobalValues.currentTutorialNumber,
                            )
                            val main = activity as? MainActivity
                            main?.logMapTouchDiag(
                                "ChestFragment.claim",
                                "CLAIM_MAP_RETURN",
                                "removeThenPrepare+finalize",
                            )
                            BadgeDiagnostics.log("ChestFragment proceedWithResult routing directly to map return with levelUpPayloads=${levelUpPayloads.size}")
                            // ChestFragment'in kendi ekranı zaten görünmez (bkz. chest_closed dinleyicisi);
                            // burada gösterilecek/kaydırılacak bir şey yok, harita dönüşü hemen yapılıyor.
                            if (isAdded) {
                                fm.beginTransaction()
                                    .remove(this@ChestFragment)
                                    .commitNowAllowingStateLoss()
                            }
                            main?.prepareMapReturnAfterLessonClaim()
                            main?.finalizeMapReturnAfterLessonClaim(
                                caller = "ChestFragment.claimAfterRemove",
                                badgePayloads = levelUpPayloads,
                                // Ders başarıyla bitince LessonResult buraya (ders ödül sandığı) yönlendiriyor;
                                // türü LESSON olan item'lar için haritaya dönüş asıl olarak burada oluyor.
                                isLessonTypeReturn = lessonItem.type == LessonItem.TYPE_LESSON,
                            )
                        }
                        // Ödül NewChestFragment kapanırken zaten verildi (bkz. showCrystalBreakAtStart); burada tekrar verilmiyor.
                    }
                }
                val safeFm = parentFragmentManager
                val safeHostContainerId = (requireView().parent as View).id
                val safeActivityFm = activity?.supportFragmentManager

                // Arayüzü anında ilerlet (0ms gecikme)
                proceedWithResult(emptyList())

                val shouldIncrementTornado = globalPartId == 7
                val shouldIncrementVolcano = globalPartId == 8
                if (shouldIncrementDartProgress || completedMissionCount > 0 || shouldIncrementKarate || incrementRocketDailyLessons || shouldIncrementTornado || shouldIncrementVolcano) {
                    GlobalValues.pendingBadgeFirestoreOperation = true
                    // Rozet kontrolü asenkron (Firestore round-trip) — sonucu netleşene kadar
                    // haritayı erkenden kilitle; yoksa görev ilerlemesi animasyonu yoksa harita
                    // rozet/rehber gösterilene kadar birkaç saniye tıklanabilir kalıyordu.
                    fun findMain(): MainActivity? =
                        (activity ?: safeActivityFm?.findFragmentById(R.id.fragmentContainerID)?.activity) as? MainActivity
                    fun findMap(main: MainActivity?): MapFragment? =
                        main?.supportFragmentManager?.findFragmentById(R.id.fragmentContainerID) as? MapFragment
                    findMap(findMain())?.lockTouchForPendingOverlay()
                    // Zemini de şimdi kaldır: sandığın ekranı birazdan görünmez olacak ve
                    // rozet gelene kadar arada harita açığa çıkıyor. Kuyruğun kendi zamanı
                    // (finalizeMapReturn) bunun için çok geç kalıyor.
                    findMain()?.raisePostLessonQueueOverlayEarly()
                    BadgeProgressFirestore.incrementBadgeProgressAndDetectLevelUp(
                        incrementDart = shouldIncrementDartProgress,
                        incrementBowlingBy = completedMissionCount,
                        incrementKarate = shouldIncrementKarate,
                        incrementRocketDailyLessons = incrementRocketDailyLessons,
                        incrementGolf = false,
                        incrementTornado = shouldIncrementTornado,
                        incrementVolcano = shouldIncrementVolcano,
                        onDone = { payloads ->
                            GlobalValues.pendingBadgeFirestoreOperation = false
                            BadgeDiagnostics.log("ChestFragment onDone finished with payloads=${payloads.size}")
                            val main = findMain()
                            findMap(main)?.enableMapTouchRouting()
                            if (payloads.isNotEmpty()) {
                                val stringPayloads = payloads.map { BadgeProgressFirestore.payloadToQueueItem(it) }
                                val missionFragment = safeFm.findFragmentById(safeHostContainerId) as? MissionChestRewardFragment
                                if (missionFragment != null && missionFragment.isAdded) {
                                    BadgeDiagnostics.log("ChestFragment forwarding badge payloads to active MissionChestRewardFragment")
                                    missionFragment.setBadgePayloads(stringPayloads)
                                } else if (main != null) {
                                    BadgeDiagnostics.log("ChestFragment routing badge payloads directly to MainActivity queue")
                                    main.enqueuePendingBadgePayloads(payloads, stringPayloads)
                                }
                            } else {
                                // Rozet yok: kupa yolu / maraton rehberi bu işlem yüzünden bekletilmiş olabilir, tekrar dene.
                                main?.tryShowPendingMarathonGuideOnMap("ChestFragment.badgeFirestoreOnDone.noPayloads")
                            }
                        },
                    )
                }
            } catch (e: IllegalStateException) {
                Log.e("ChestFragment", "Ödül fragment işlemi başarısız", e)
                LessonProgressDiag.log(
                    "ChestFragment.claim",
                    "HATA ${e.javaClass.simpleName}: ${e.message} | ${Log.getStackTraceString(e).take(1500)}",
                )
                claimRewardInProgress = false
                // Eskiden yalnızca düğme tekrar açılıyordu. Ama düğme hiç görünmüyor ve
                // ChestFragment'in kendi ekranı chest_closed'da görünmez yapılmış oluyor:
                // kabı haritanın üstünde tıklanabilir kalıyor, kuyruk da "üstte ChestFragment
                // var" diye Kupa Yolu'nu açmıyordu. Kullanıcı tıklanamayan bir haritada
                // kalmasın diye haritaya dönüş yine de yapılıyor.
                if (isAdded) {
                    val main = activity as? MainActivity
                    try {
                        parentFragmentManager.beginTransaction()
                            .remove(this@ChestFragment)
                            .commitNowAllowingStateLoss()
                    } catch (removeError: IllegalStateException) {
                        Log.e("ChestFragment", "Hata sonrası kaldırma da başarısız", removeError)
                        parentFragmentManager.beginTransaction()
                            .remove(this@ChestFragment)
                            .commitAllowingStateLoss()
                    }
                    main?.prepareMapReturnAfterLessonClaim()
                    main?.finalizeMapReturnAfterLessonClaim(
                        caller = "ChestFragment.claimFailed",
                        badgePayloads = emptyList(),
                        isLessonTypeReturn = lessonItem.type == LessonItem.TYPE_LESSON,
                    )
                }
            }
        }
    }

    private fun countCompletedMissions(
        before: MissionsProgressStore.Snapshot,
        after: MissionsProgressStore.Snapshot,
    ): Int {
        val ctx = requireContext()
        val dailyCompleted = MissionsProgressStore.selectedMissionsForDaily(ctx).count { mission ->
            val beforeCount = MissionsProgressStore.missionProgress(before, MissionWindow.DAILY, mission)
            val afterCount = MissionsProgressStore.missionProgress(after, MissionWindow.DAILY, mission)
            beforeCount < mission.target && afterCount >= mission.target
        }
        val weeklyCompleted = MissionsProgressStore.selectedMissionsForWeekly(ctx).count { mission ->
            val beforeCount = MissionsProgressStore.missionProgress(before, MissionWindow.WEEKLY, mission)
            val afterCount = MissionsProgressStore.missionProgress(after, MissionWindow.WEEKLY, mission)
            beforeCount < mission.target && afterCount >= mission.target
        }
        return dailyCompleted + weeklyCompleted
    }

    private fun prepareHiddenRewardUi() {
        binding.chestImage.visibility = View.INVISIBLE
        binding.goldText.visibility = View.GONE
        binding.claimRewardButton.visibility = View.GONE
    }

    private fun showCrystalBreakAtStart() {
        if (isVideoFlowOpen || !isAdded) return

        isVideoFlowOpen = true
        
        parentFragmentManager.setFragmentResultListener("chest_closed", viewLifecycleOwner) { _, _ ->
            parentFragmentManager.clearFragmentResultListener("chest_closed")
            isVideoFlowOpen = false
            if (!isAdded || _binding == null) return@setFragmentResultListener
            // ChestFragment zaten NewChestFragment'in kayma animasyonu BAŞLARKEN görünmez yapıldı
            // (bkz. hideOwnScreenForChestClose / NewChestFragment.closeFragment); burada tekrar
            // gizlemeye gerek yok, sadece harita dönüşü/görev/rozet mantığı tetikleniyor.
            binding.claimRewardButton.performClick()
        }

        val containerId = (requireView().parent as View).id
        parentFragmentManager.beginTransaction()
            // Ders sonrası zincirindeki her ekran gibi: sağdan girer, sola çıkar.
            // Tek yönlü akış, art arda gelen ekranları tek bir ilerleme gibi okutuyor.
            .setCustomAnimations(R.anim.queue_screen_in, 0)
            .add(
                containerId,
                NewChestFragment.newInstance(
                    NewChestFragment.ChestRarity.COMMON,
                    source = AnalyticsLogger.CHEST_SOURCE_LESSON,
                ),
            )
            .addToBackStack("map_chest")
            .commit()
    }

    private fun changeCupIcon() {
        if (lessonItem.type != LessonItem.TYPE_CHEST) return
        val record = lessonItem.record ?: 0
        val p1 = lessonItem.cupPoint1
        val p2 = lessonItem.cupPoint2
        var resolvedIcon = when {
            p1 != null && record >= p1 -> R.drawable.chest_stars_tier3
            p2 != null && record >= p2 -> R.drawable.chest_stars_tier2
            record >= ChestTypeProgressHelper.PASS_SCORE -> R.drawable.chest_stars_tier1
            else -> R.drawable.chest_stars_tier0
        }
        if(lessonItem.isBlinding == true && globalPartId != 6){
            resolvedIcon = R.drawable.star_on_ic
        }
        val currentIcon = lessonItem.stepCupIcon
        val iconChanged = currentIcon != resolvedIcon
        val currentStars = starCountForChestIcon(currentIcon)
        val resolvedStars = starCountForChestIcon(resolvedIcon)
        val gainedStars = (resolvedStars - currentStars).coerceAtLeast(0)
        icon = if (iconChanged) resolvedIcon else currentIcon
        pendingChestStarGainAmount = if (iconChanged) gainedStars else 0
    }

    private fun starCountForChestIcon(iconResId: Int): Int = when (iconResId) {
        R.drawable.chest_stars_tier3 -> 3
        R.drawable.chest_stars_tier2 -> 2
        R.drawable.chest_stars_tier1 -> 1
        R.drawable.chest_stars_tier0 -> 0
        R.drawable.star_on_ic -> 0 // default tek yıldız görseli, görev hesabında 0 sayılıyor
        else -> 0

    }

    /**
     * @return `userRocketDailyLessons` (+1) için: [MissionsProgressStore.recordStepIncrementProgress] ile aynı bayrak
     * (`shouldIncrementStepCountMission` — günlük/haftalık STEP_INCREMENT görevleri). Firestore alanı görev prefs’ten bağımsızdır.
     */
    private fun updateMapProgress(): Boolean {
        val lessonItem = LessonManager.getLessonItem(mapFragmentStepIndex) //Global verilerden tıklanan indeksteki adım öğesini alıyor
        LessonProgressDiag.log(
            "ChestFragment.updateMapProgress",
            "ENTER mapIdx=$mapFragmentStepIndex part=$globalPartId recordScore=$recordScore",
        )
        LessonProgressDiag.logItem(
            "ChestFragment.updateMapProgress",
            globalPartId,
            mapFragmentStepIndex,
            lessonItem,
            "BEFORE",
        )
        // Açılacak item bir sonraki; başlıksa atlanır (sandıktan sonra hep başlık geliyor).
        // Eskiden "sandık mı" sorusu cupPoint1 ile soruluyordu; 4. ve 5. bölüm sandıklarında
        // cupPoint1 olmadığı için kilidi sonraki ders yerine başlık alıyordu ve ders ancak
        // harita yeniden yüklenince (withDerivedUnlocks) açılıyordu.
        var index: Int = mapFragmentStepIndex + 1
        if (LessonManager.getLessonItem(index)?.type == LessonItem.TYPE_HEADER) {
            index += 1
        }
        val lessonItem2 = LessonManager.getLessonItem(index)
        var shouldIncrementStepFinishMission = false
        var shouldIncrementStepCountMission = false
        var shouldIncrementPerfectStepCountMission = false
        lessonItem?.let { item ->
            // İlk adım true, diğerleri false olacak şekilde stepCompletionStatus oluştur
            val newStepCompletionStatus = List(item.stepCount) { index -> index < item.currentStep }

            when (item.raceBusyLevel) {
                1 -> {
                    LessonProgressDiag.log(
                        "ChestFragment.updateMapProgress",
                        "BRANCH raceBusyLevel==1 (race update; finish uses snapshot raceBusy=${item.raceBusyLevel})",
                    )
                    val updatedItem = item.copy(raceBusyLevel = 0)
                    if (item.type == LessonItem.TYPE_LESSON || item.type == LessonItem.TYPE_CHEST) {
                        LessonSuccessRateRepository.recordPass(globalPartId, mapFragmentStepIndex, item.currentStep, questionElapsedMs)
                        LessonSuccessRateRepository.recordItemFirstFinish(globalPartId, mapFragmentStepIndex, null)
                    }
                    LessonManager.updateRaceItem(requireContext(), mapFragmentStepIndex, updatedItem)
                    unlockNextRaceItemSkippingCompleted(mapFragmentStepIndex)
                }
                2 -> {
                    LessonProgressDiag.log(
                        "ChestFragment.updateMapProgress",
                        "BRANCH raceBusyLevel==2 (fast-forward; only self → TAMAMLANDI, next unchanged)",
                    )
                    val updatedItem = item.copy(raceBusyLevel = 0)
                    if (item.type == LessonItem.TYPE_LESSON || item.type == LessonItem.TYPE_CHEST) {
                        LessonSuccessRateRepository.recordPass(globalPartId, mapFragmentStepIndex, item.currentStep, questionElapsedMs)
                        LessonSuccessRateRepository.recordItemFirstFinish(globalPartId, mapFragmentStepIndex, null)
                    }
                    LessonManager.updateRaceItem(requireContext(), mapFragmentStepIndex, updatedItem)
                }
            }

            when {
                item.raceBusyLevel == 2 -> {
                    LessonProgressDiag.log(
                        "ChestFragment.updateMapProgress",
                        "SKIP finish block | raceBusyLevel==2 handled in fast-forward branch",
                    )
                }
                item.raceBusyLevel != null && item.raceBusyLevel != 1 -> {
                    LessonProgressDiag.log(
                        "ChestFragment.updateMapProgress",
                        "SKIP finish block | raceBusyLevel=${item.raceBusyLevel} (not null, not 1) → stepIsFinish NOT set here",
                    )
                }
                item.raceBusyLevel == 1 -> {
                    LessonProgressDiag.log(
                        "ChestFragment.updateMapProgress",
                        "SKIP finish block | raceBusy still 1 in snapshot after race branch (stale closure?) → stepIsFinish NOT set",
                    )
                }
            }
            if(item.raceBusyLevel == null){
                if(item.stepCount == item.currentStep){
                    LessonProgressDiag.log(
                        "ChestFragment.updateMapProgress",
                        "BRANCH FINISH stepCount==currentStep (${item.stepCount})",
                    )
                    val baseForChest = if (item.type == LessonItem.TYPE_CHEST) {
                        LessonItem.mergeChestRun(item, recordScore, SeasonClock.currentSeason())
                    } else {
                        item
                    }
                    val updatedItem = if (baseForChest.type == LessonItem.TYPE_CHEST) {
                        baseForChest.copy(
                            stepCompletionStatus = newStepCompletionStatus,
                            stepIsFinish = true,
                            stepCupIcon = icon,
                        )
                    } else {
                        baseForChest.copy(
                            stepCompletionStatus = newStepCompletionStatus,
                            stepIsFinish = true,
                        )
                    }
                    if (item.type == LessonItem.TYPE_LESSON && !item.stepIsFinish && updatedItem.stepIsFinish) {
                        shouldIncrementStepFinishMission = true
                        shouldIncrementStepCountMission = true
                        if (lessonSuccessRate >= 100f) {
                            shouldIncrementPerfectStepCountMission = true
                        }
                    }
                    if (!item.stepIsFinish && updatedItem.stepIsFinish &&
                        (item.type == LessonItem.TYPE_LESSON || item.type == LessonItem.TYPE_CHEST)
                    ) {
                        LessonSuccessRateRepository.recordPass(globalPartId, mapFragmentStepIndex, item.currentStep, questionElapsedMs)
                        val chestStars = if (updatedItem.type == LessonItem.TYPE_CHEST) {
                            ChestTypeProgressHelper.starCountForChestIcon(updatedItem.stepCupIcon)
                        } else {
                            null
                        }
                        LessonSuccessRateRepository.recordItemFirstFinish(globalPartId, mapFragmentStepIndex, chestStars)
                        // Maraton ilk kez geçildi: yarından itibaren yıldız/rekor görevleri açılır.
                        if (updatedItem.type == LessonItem.TYPE_CHEST) {
                            MissionsProgressStore.markMarathonPassed(requireContext())
                        }
                    }
                    val beforeFilled = item.stepCompletionStatus.count { it }
                    val afterFilled = updatedItem.stepCompletionStatus.count { it }
                    if (afterFilled > beforeFilled) {
                        val key = lessonProgressKey(item, mapFragmentStepIndex)
                        GlobalValues.pendingLessonProgressAnimations[key] =
                            GlobalValues.PendingLessonProgressAnimation(
                                fromFilledSegments = beforeFilled,
                                toFilledSegments = afterFilled,
                            )
                        GlobalValues.canConsumePendingLessonProgressAnimations = false
                        LessonProgressDiag.log(
                            "ChestFragment.updateMapProgress",
                            "PENDING_PROGRESS key=$key $beforeFilled->$afterFilled",
                        )
                    }
                    LessonManager.updateLessonItem(requireContext(),mapFragmentStepIndex, updatedItem)
                    LessonProgressDiag.logItem(
                        "ChestFragment.updateMapProgress",
                        globalPartId,
                        mapFragmentStepIndex,
                        LessonManager.getLessonItem(mapFragmentStepIndex),
                        "AFTER_FINISH_BRANCH",
                    )

                    lessonItem2?.let { item2 ->
                        val updatedItem2 = item2.copy(
                            isCompleted = true
                        )
                        LessonManager.updateLessonItem(requireContext(),index, updatedItem2)
                    }
                }
                else{
                    LessonProgressDiag.log(
                        "ChestFragment.updateMapProgress",
                        "BRANCH INTERMEDIATE currentStep ${item.currentStep}→${item.currentStep + 1} (stepIsFinish stays false)",
                    )
                    if (item.type == LessonItem.TYPE_LESSON || item.type == LessonItem.TYPE_CHEST) {
                        LessonSuccessRateRepository.recordPass(globalPartId, mapFragmentStepIndex, item.currentStep, questionElapsedMs)
                    }
                    val updatedItem = item.copy(
                        stepCompletionStatus = newStepCompletionStatus,
                        currentStep = item.currentStep + 1,
                        startStepNumber = item.startStepNumber?.plus(1)
                    )
                    if (item.type == LessonItem.TYPE_LESSON && updatedItem.currentStep == item.currentStep + 1) {
                        shouldIncrementStepCountMission = true
                        if (lessonSuccessRate >= 100f) {
                            shouldIncrementPerfectStepCountMission = true
                        }
                    }
                    val beforeFilled = item.stepCompletionStatus.count { it }
                    val afterFilled = updatedItem.stepCompletionStatus.count { it }
                    if (afterFilled > beforeFilled) {
                        val key = lessonProgressKey(item, mapFragmentStepIndex)
                        GlobalValues.pendingLessonProgressAnimations[key] =
                            GlobalValues.PendingLessonProgressAnimation(
                                fromFilledSegments = beforeFilled,
                                toFilledSegments = afterFilled,
                            )
                        GlobalValues.canConsumePendingLessonProgressAnimations = false
                        LessonProgressDiag.log(
                            "ChestFragment.updateMapProgress",
                            "PENDING_PROGRESS key=$key $beforeFilled->$afterFilled",
                        )
                    }
                    LessonManager.updateLessonItem(requireContext(),mapFragmentStepIndex, updatedItem)
                    LessonProgressDiag.logItem(
                        "ChestFragment.updateMapProgress",
                        globalPartId,
                        mapFragmentStepIndex,
                        LessonManager.getLessonItem(mapFragmentStepIndex),
                        "AFTER_INTERMEDIATE_BRANCH",
                    )
                }
            } else {
                LessonProgressDiag.log(
                    "ChestFragment.updateMapProgress",
                    "SKIP all progress | raceBusyLevel=${item.raceBusyLevel} (finish block guard failed)",
                )
            }
        } ?: LessonProgressDiag.log(
            "ChestFragment.updateMapProgress",
            "SKIP lessonItem null at mapIdx=$mapFragmentStepIndex",
        )

        if (shouldIncrementStepFinishMission) {
            MissionsProgressStore.recordStepFinishProgress(requireContext())
        }
        if (shouldIncrementStepCountMission) {
            MissionsProgressStore.recordStepIncrementProgress(requireContext())
        }
        if (shouldIncrementPerfectStepCountMission) {
            MissionsProgressStore.recordPerfectStepIncrementProgress(requireContext())
        }
        LessonProgressDiag.log(
            "ChestFragment.updateMapProgress",
            "EXIT missionFlags finish=$shouldIncrementStepFinishMission incr=$shouldIncrementStepCountMission " +
                "perfect=$shouldIncrementPerfectStepCountMission rocketIncr=$shouldIncrementStepCountMission",
        )
        return shouldIncrementStepCountMission
    }
    
    /**
     * Sıradaki yarış dersini açar. İleri sar ile tamamlanmış (0) item'leri atlar;
     * ilk kilitli (2) item'i BAŞLA (1) yapar. Zaten 1 olan item görülürse durur.
     */
    private fun unlockNextRaceItemSkippingCompleted(completedIndex: Int) {
        val items = GlobalLessonData.lessonItems
        for (j in (completedIndex + 1) until items.size) {
            val next = items[j]
            when (next.raceBusyLevel) {
                0 -> continue
                2 -> {
                    LessonManager.updateRaceItem(requireContext(), j, next.copy(raceBusyLevel = 1))
                    LessonProgressDiag.log(
                        "ChestFragment.updateMapProgress",
                        "unlockNextRace: idx=$j KİLİTLİ→BAŞLA (skipped completed after idx=$completedIndex)",
                    )
                    return
                }
                1 -> {
                    LessonProgressDiag.log(
                        "ChestFragment.updateMapProgress",
                        "unlockNextRace: stop at idx=$j already BAŞLA",
                    )
                    return
                }
                else -> continue
            }
        }
        LessonProgressDiag.log(
            "ChestFragment.updateMapProgress",
            "unlockNextRace: no locked item found after idx=$completedIndex",
        )
    }

    private fun isRacePanelOpen(): Boolean {
        // Race panel açık mı kontrol et
        val activity = requireActivity()
        if (activity is MainActivity) {
            val coordinatorLayout = activity.findViewById<androidx.coordinatorlayout.widget.CoordinatorLayout>(R.id.coordinator_layout)
            return coordinatorLayout?.findViewWithTag<View>("race_panel") != null
        }
        return false
    }
    
    private fun notifyRaceAdapterRefresh() {
        // MainActivity'deki LessonAdapter'ı bul ve race panelini yenile
        val activity = requireActivity()
        if (activity is MainActivity) {
            //activity.refreshRacePanel()
        }
    }

    /** Ders bulunamadığında (bkz. onViewCreated) sandığı hiç açmadan haritaya dönüş. */
    private fun returnToMapWithoutLessonItem() {
        if (!isAdded) return
        val main = activity as? MainActivity
        parentFragmentManager.beginTransaction()
            .remove(this@ChestFragment)
            .commitAllowingStateLoss()
        main?.prepareMapReturnAfterLessonClaim()
        main?.finalizeMapReturnAfterLessonClaim(
            caller = "ChestFragment.noLessonItem",
            badgePayloads = emptyList(),
            isLessonTypeReturn = false,
        )
    }

    override fun onDestroyView() {
        restoreChestOverlayElevation()
        MainActivityChromeBlocker.release(activity)
        isVideoFlowOpen = false
        _binding = null
        super.onDestroyView()
    }
}