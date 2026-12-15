package com.example.app

import android.animation.AnimatorSet
import android.animation.Keyframe
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.os.Handler
import android.os.Looper
import androidx.activity.addCallback
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import com.example.app.databinding.FragmentNewChestBinding
import kotlin.random.Random

class NewChestFragment : Fragment() {


    private val hintHandler = Handler(Looper.getMainLooper())
    private val hintRunnable = Runnable {
        if (isAdded && _binding != null) {
            binding.chestHintText.visibility = View.VISIBLE
            binding.chestHintText.alpha = 0f
            binding.chestHintText.animate().alpha(1f).setDuration(300).start()
        }
    }

    private fun resetHintTimer() {
        hintHandler.removeCallbacks(hintRunnable)
        if (_binding != null) {
            binding.chestHintText.visibility = View.INVISIBLE
        }
        hintHandler.postDelayed(hintRunnable, 5000)
    }
    private var _binding: FragmentNewChestBinding? = null
    private val binding get() = _binding!!

    data class RarityTheme(
        val bgColor: Int,
        val platformColor: Int,
        val starColor: Int,
        val stepActiveColor: Int,
        val stepFutureColor: Int
    )

    // Sandık rarilik seviyeleri
    enum class ChestRarity(
        val drawableRes: Int, 
        val openDrawableRes: Int, 
        @StringRes val labelRes: Int,
        val labelColor: Int,
        val theme: RarityTheme
    ) {
        COMMON(R.drawable.new_chest_close_ic1, R.drawable.new_chest_open_ic1, R.string.ui_siradan, 0xFFFFB300.toInt(),
            RarityTheme(0xFF141F23.toInt(), 0xFF263238.toInt(), 0xFFFFD54F.toInt(), 0xFFFFB300.toInt(), 0xFF3A3010.toInt())
        ),
        RARE(R.drawable.new_chest_close_ic2, R.drawable.new_chest_open_ic2, R.string.ui_ender, 0xFFFFFFFF.toInt(),
            RarityTheme(0xFF4AC3F6.toInt(), 0xFF2A9FE5.toInt(), 0xFFBCE5FB.toInt(), 0xFFBCE5FB.toInt(), 0xFF2A9FE5.toInt())
        ),
        EPIC(R.drawable.new_chest_close_ic3, R.drawable.new_chest_open_ic3, R.string.ui_destansi, 0xFFFFFFFF.toInt(),
            RarityTheme(0xFFAB47BC.toInt(), 0xFF8E24AA.toInt(), 0xFFE1BEE7.toInt(), 0xFFE1BEE7.toInt(), 0xFF8E24AA.toInt())
        ),
        LEGENDARY(R.drawable.new_chest_close_ic4, R.drawable.new_chest_open_ic4, R.string.ui_efsanevi, 0xFFFFFFFF.toInt(),
            RarityTheme(0xFFFF9800.toInt(), 0xFFF57C00.toInt(), 0xFFFFE0B2.toInt(), 0xFFFFE0B2.toInt(), 0xFFF57C00.toInt())
        ),
    }

    companion object {
        private const val ARG_START_RARITY = "start_rarity"
        private const val ARG_AD_NONCE = "ad_nonce"
        private const val ARG_SOURCE = "chest_source"

        /**
         * Doluysa sandık kupa yolundan geliyor demektir ve `claimCupPathChest` ile açılır
         * (bkz. [CupPathRewardRepository]). Boşsa normal `openChest` yolu kullanılır.
         */
        private const val ARG_CUP_FIELD = "cup_field"

        /** Kupa yolu sandığının eşiği (300, 400, ...). Yalnızca [ARG_CUP_FIELD] ile anlamlı. */
        private const val ARG_CUP_MILESTONE = "cup_milestone"

        /**
         * true ise seri 2. gün "boncuklu sandık": `claimStreakReward` ile açılır (taşı, 7 günlük
         * beklemeyi ve boncuğu sunucu doğruluyor). Sonuç biçimi aynı, ekran değişmiyor.
         */
        private const val ARG_STREAK_BEAD_CHEST = "streak_bead_chest"

        /** Seri ekranından açılan boncuklu sandığın geri yığını adı; kapanışta yalnız kendini kaldırır. */
        const val BACK_STACK_STREAK_CHEST = "streak_chest"

        /**
         * Kupa yolu ekranından açılan sandığın geri yığını adı.
         *
         * Sandık bu adla yığına eklendiğinde kapanışta yığın bu ada kadar (dahil)
         * boşaltılıyor ve altındaki kupa yolu ekranı geri geliyor — görev ve mağaza
         * sandıklarındaki davranışın aynısı. Adı [CupPathRoadFragment] de kullanıyor.
         */
        const val BACK_STACK_CUP_PATH_ROAD = "cup_path_road"
        const val RESULT_EARNED_GOLD = "earned_gold"
        const val RESULT_EARNED_KEY = "earned_key"

        /**
         * @param adNonce Reklamla kazanilan sandiklar icin AdManager'in urettigi nonce.
         *   Sunucu bu nonce ile AdMob SSV dogrulamasindan gelen hakki bozdurur. Reklam disi
         *   sandiklarda (ders/gorev) null birakilir ve gunluk tavan uygulanir.
         * @param source Sandığın hangi akıştan açıldığı — [AnalyticsLogger] içindeki
         *   `CHEST_SOURCE_*` sabitlerinden biri. Varsayılanı YOKTUR: uygulamadaki bütün
         *   sandık akışları bu tek ekrandan geçtiği için, kaynağı bildirmek ölçümde onları
         *   ayırt edebilmenin tek yolu. Yeni bir çağrı yeri eklendiğinde derleyici burayı
         *   doldurmaya zorlar.
         */
        fun newInstance(
            startRarity: ChestRarity = ChestRarity.COMMON,
            adNonce: String? = null,
            source: String,
            cupField: String? = null,
            cupMilestone: Int = 0,
            streakBeadChest: Boolean = false,
        ): NewChestFragment {
            return NewChestFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_START_RARITY, startRarity.name)
                    if (adNonce != null) putString(ARG_AD_NONCE, adNonce)
                    putString(ARG_SOURCE, source)
                    if (cupField != null) {
                        putString(ARG_CUP_FIELD, cupField)
                        putInt(ARG_CUP_MILESTONE, cupMilestone)
                    }
                    if (streakBeadChest) putBoolean(ARG_STREAK_BEAD_CHEST, true)
                }
            }
        }
    }

    // Oyun durumu
    private var canClose = false
    /** Durum kaydedildiği için yapılamayan "map_chest" kapanışı; onStart'ta yeniden denenir. */
    private var pendingChestHandoffClose: (() -> Unit)? = null
    private var currentRarity = ChestRarity.COMMON
    private var earnedGoldAmount = 0
    private var earnedKeyAmount = 0

    // Sunucudan gelen sonuç. Zar istemcide atılmaz; bkz. [requestOutcomeFromServer]
    private var serverRarityPath: List<ChestRarity> = emptyList()
    private var serverRewardType: String = "GOLD"
    private var serverRewardAmount: Int = 0
    /** Ek ödül: sandıktan çıkan boncuk (BeadType adı) ya da boş; sunucu haveBead'e zaten yazdı. */
    private var serverRewardBead: String = ""
    private var serverRewardBeadCount: Int = 0
    /** Ek altın (boncuklu sandıkta bütün boncuklara sahipse); bakiyeye zaten yazıldı. */
    private var serverExtraGold: Int = 0
    private var outcomeReady = false
    // 0 = hiç tıklanmadı, 1..3 = adımlar, 4 = açılmaya hazır, 5 = açıldı
    private var tapCount = 0

    // ── Ölçüm (bkz. AnalyticsLogger) ────────────────────────────────────────
    // Sandık akışı kullanıcıdan 5 dokunuş ve birkaç saniye animasyon istiyor. Bu alanlar
    // "akış ne kadar sürüyor" ve "kaç kişi ödülü görmeden çıkıyor" sorularını ölçer.
    //
    // Süre iki parçaya ayrılıyor: ekran açılışından sunucu cevabına kadar geçen bekleme
    // ([outcomeReadyAtMs] set edilene kadar) ve ondan sonraki saf animasyon. İkisinin
    // çaresi farklı olduğu için ayrı ölçülmeleri gerekiyor — bkz. AnalyticsLogger.
    private var screenOpenedAtMs = 0L
    /** Sunucu sonucu geldiği an; 0 = henüz gelmedi. */
    private var outcomeReadyAtMs = 0L
    private var rewardShown = false
    private var outcomeLogged = false

    /** Hangi akıştan açıldığımız; [AnalyticsLogger] `CHEST_SOURCE_*` sabitlerinden biri. */
    private val chestSource: String
        get() = arguments?.getString(ARG_SOURCE) ?: AnalyticsLogger.CHEST_SOURCE_LESSON

    // Sallanma animasyonu
    private var idleAnim: ObjectAnimator? = null
    private var activeStepAnim: ObjectAnimator? = null

    // Yıldız animasyonları için
    private val starHandler = Handler(Looper.getMainLooper())
    private val starSpawner = object : Runnable {
        override fun run() {
            if (isAdded) {
                spawnStar()
                starHandler.postDelayed(this, Random.nextLong(200, 500))
            }
        }
    }

    private var originalStatusBarColor: Int? = null
    private var originalNavigationBarColor: Int? = null
    /** Android 15+'da çubukları sandık rengine boyayan şeritler; eski sürümlerde null. */
    private var barStrips: SystemBarStrips? = null

    override fun onAttach(context: android.content.Context) {
        super.onAttach(context)
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentNewChestBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        originalStatusBarColor = requireActivity().window.statusBarColor
        originalNavigationBarColor = requireActivity().window.navigationBarColor
        // Android 15+ window.statusBarColor/navigationBarColor'ı yok sayıyor: çubuklar sandığın
        // nadirlik renginden kopuk, uygulamanın zemin renginde kalıyordu. Orada renk çubukların
        // arkasına konan şeritlerle veriliyor. Eski sürümlerde pencere rengi zaten çalışıyor;
        // şerit eklenmiyor ki davranışları birebir aynı kalsın.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            barStrips = SystemBarStrips(requireActivity())
        }

        // Sunucu beklemesi de kullanıcının beklediği süreye dahil; sayaç burada başlar.
        screenOpenedAtMs = android.os.SystemClock.elapsedRealtime()

        val startRarityName = arguments?.getString(ARG_START_RARITY) ?: ChestRarity.COMMON.name
        currentRarity = try {
            ChestRarity.valueOf(startRarityName)
        } catch (e: Exception) {
            ChestRarity.COMMON
        }

        ChestSoundPlayer.preload(requireContext())

        // Başlangıç durumunu uygula
        applyRarity(currentRarity, animate = false)
        updateStepIndicators()
        startIdleAnimation()

        
        binding.chestHintText.visibility = View.INVISIBLE
        resetHintTimer()
        // Ekrana tıklama
        binding.newChestRoot.setOnClickListener {
            onScreenTapped()
        }

        // Sonucu sunucudan iste. Ödül bu çağrıda verilir; kullanıcı sandığı açmadan
        // ekranı kapatsa bile kaybolmaz. Yanıt gelene kadar tıklamalar yok sayılır.
        requestOutcomeFromServer()

        // Geri tuşu -> hicbir sey yapma
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Kullanıcı sadece ekrana dokunarak kapatabilir
            }
        })
        
        // Yıldızları başlat
        starHandler.post(starSpawner)
    }

    override fun onStart() {
        super.onStart()
        // MainActivity'deki when bloğu NewChestFragment'i görecek; insets yeniden hesaplansın.
        requireActivity().findViewById<View>(R.id.bottomNavigationID)?.requestApplyInsets()
        // Arka plandayken ertelenen sandık kapanışı (bkz. closeFragment/finishClose).
        pendingChestHandoffClose?.let { retry ->
            pendingChestHandoffClose = null
            view?.post { if (isAdded) retry() }
        }
    }

    override fun onStop() {
        super.onStop()
        requireActivity().findViewById<View>(R.id.bottomNavigationID)?.requestApplyInsets()
    }

    /**
     * Sandığın sonucunu sunucudan çeker.
     *
     * Zar sunucuda atılır: nadirlik yükseltme adımları [serverRarityPath]'te sırayla
     * oynatılır, ödül de sunucudan gelir. Çağrı başarısız olursa sandık açılamaz —
     * ödül verilmediği için kullanıcı bir şey kaybetmez, tekrar deneyebilir.
     */
    private fun requestOutcomeFromServer() {
        fun handleOutcome(outcome: ServerRewards.ChestOutcome) {
            if (!isAdded || _binding == null) return
            serverRarityPath = outcome.rarityPath.mapNotNull { name ->
                try { ChestRarity.valueOf(name) } catch (e: IllegalArgumentException) { null }
            }
            serverRewardType = outcome.rewardType
            serverRewardAmount = outcome.rewardAmount
            serverRewardBead = outcome.rewardBead
            serverRewardBeadCount = outcome.rewardBeadCount
            serverExtraGold = outcome.extraGold
            outcomeReady = true
            binding.chestLoadingSpinner.visibility = View.GONE
            // Bakiye göstergesini tazele; ödül zaten sunucuda yazıldı.
            (activity as? MainActivity)?.refreshWalletUi()

            outcomeReadyAtMs = android.os.SystemClock.elapsedRealtime()
            AnalyticsLogger.logChestOpenStart(
                startRarity = currentRarity.name,
                finalRarity = outcome.finalRarity,
                chestSource = chestSource,
            )
            // Boncuk sunucuda bu an haveBead'e yazıldı; çocuk sandığı açmadan çıksa da kazandı.
            if (outcome.rewardBead.isNotEmpty()) {
                AnalyticsLogger.logBeadWon(
                    beadType = outcome.rewardBead,
                    chestSource = chestSource,
                    finalRarity = outcome.finalRarity,
                    count = outcome.rewardBeadCount.coerceAtLeast(1),
                )
            }
        }

        fun handleFailure(message: String) {
            // Sunucu hatası "kullanıcı sıkılıp bıraktı" demek değil; sandık hiç açılabilir
            // hâle gelmedi. Bayrağı burada set ederek onDestroyView'ın bunu terk olarak
            // saymasını engelliyoruz — aksi halde chest_abandoned oranı şişerdi.
            outcomeLogged = true
            if (!isAdded || _binding == null) return
            binding.chestLoadingSpinner.visibility = View.GONE
            android.widget.Toast.makeText(
                requireContext(),
                message,
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            closeFragment()
        }

        // Kupa yolu sandığı ayrı bir çağrıdan geliyor: sunucu kupa puanını ve "en son hangi
        // eşik alındı" defterini kendisi doğruluyor, sonuç biçimi aynı olduğu için ekranın
        // geri kalanı hiç değişmiyor.
        if (arguments?.getBoolean(ARG_STREAK_BEAD_CHEST) == true) {
            ServerRewards.claimStreakBeadChest(
                requireContext(),
                onResult = { outcome -> handleOutcome(outcome) },
                // Sunucunun Türkçe açıklaması ("haftada bir kez" gibi) çocuğa anlamlı; başka dilde genel metin.
                onFailure = { e ->
                    val serverMessage = (e as? com.google.firebase.functions.FirebaseFunctionsException)
                        ?.takeIf { it.code == com.google.firebase.functions.FirebaseFunctionsException.Code.FAILED_PRECONDITION || it.code == com.google.firebase.functions.FirebaseFunctionsException.Code.ALREADY_EXISTS }
                        ?.message?.takeIf { it.isNotBlank() && AppLanguage.isTurkish() }
                    handleFailure(serverMessage ?: appString(R.string.ui_sandik_acilamadi_tekrar_deneyin))
                },
            )
            return
        }

        val cupField = arguments?.getString(ARG_CUP_FIELD)
        if (!cupField.isNullOrBlank()) {
            ServerRewards.claimCupPathChest(
                cupField = cupField,
                milestone = arguments?.getInt(ARG_CUP_MILESTONE) ?: 0,
                onResult = { outcome -> handleOutcome(outcome) },
                onFailure = { handleFailure(appString(R.string.ui_sandik_acilamadi_tekrar_deneyin)) },
            )
            return
        }

        ServerRewards.openChest(
            startRarity = currentRarity.name,
            adNonce = arguments?.getString(ARG_AD_NONCE),
            onResult = { outcome -> handleOutcome(outcome) },
            onFailure = { handleFailure(appString(R.string.ui_sandik_acilamadi_tekrar_deneyin)) },
        )
    }

    private fun onScreenTapped() {
        // Sunucu sonucu gelmeden sandık oynatılmaz.
        if (!outcomeReady) return
        resetHintTimer()
        when (tapCount) {
            0, 1, 2 -> {
                // Adım tıklaması: sunucunun çektiği nadirliği göster
                val newRarity = serverRarityPath.getOrNull(tapCount) ?: currentRarity
                tapCount++
                val rarityChanged = newRarity != currentRarity
                currentRarity = newRarity
                updateStepIndicators()
                ChestSoundPlayer.playForRarity(requireContext(), currentRarity.ordinal)
                if (rarityChanged) {
                    applyRarity(currentRarity, animate = true)
                } else {
                    playBounceAnimation()
                }
                // 3. adımdan sonra ipucu güncelle
                if (tapCount == 3) {
                    binding.chestHintText.text = appString(R.string.ui_sandigi_acmak_icin_dokun)
                }
            }
            3 -> {
                // Sandığı aç
                tapCount++
                stopIdleAnimation()
                ChestSoundPlayer.playForRarity(requireContext(), currentRarity.ordinal)
                openChest()
            }
            4 -> {
                // Açıldıktan sonra kapat. Ek ödül (boncuk / ek altın) varsa dokunuşla KAPANMIYOR:
                // telefonda çocuk ödülü görmeden ekrana dokunup kapatıyordu (sandık bitince ek
                // satır yarım saniye sonra geliyor). O durumda yalnız Tamam / Abaküsünü süsle.
                if (canClose && !bonusShown) {
                    tapCount++
                    closeFragment()
                }
            }
        }
    }

    /** Sandık görselini ve nadirlik etiketini günceller. */
    private fun applyRarity(rarity: ChestRarity, animate: Boolean) {
        binding.chestImage.setImageResource(rarity.drawableRes)
        if (!isAdded) return
        
        // Temayı uygula
        binding.newChestRoot.setBackgroundColor(rarity.theme.bgColor)
        binding.chestPlatform.backgroundTintList = android.content.res.ColorStateList.valueOf(rarity.theme.platformColor)
        
        activity?.window?.let { w ->
            w.statusBarColor = rarity.theme.bgColor
            w.navigationBarColor = rarity.theme.bgColor
        }
        barStrips?.color = rarity.theme.bgColor

        binding.chestRarityLabel.text = appString(rarity.labelRes)
        binding.chestRarityLabel.setTextColor(rarity.labelColor)

        // Eski yıldızların rengini yeni temanın rengine güncelle
        for (i in 0 until binding.starContainer.childCount) {
            val starView = binding.starContainer.getChildAt(i) as? ImageView
            starView?.imageTintList = android.content.res.ColorStateList.valueOf(rarity.theme.starColor)
        }

        if (animate) {
            playBounceAnimation()
        }
    }

    /** 3 adım göstergesini tapCount'a göre günceller. */
    private fun updateStepIndicators() {
        activeStepAnim?.cancel()
        activeStepAnim = null
        
        val stepBgs = listOf(binding.step1Bg, binding.step2Bg, binding.step3Bg)
        val stepContainers = listOf(binding.step1, binding.step2, binding.step3)
        
        for (i in stepBgs.indices) {
            val stepBg = stepBgs[i]
            val stepContainer = stepContainers[i]
            
            stepContainer.translationY = 0f
            
            when {
                i < tapCount -> {
                    stepBg.setBackgroundResource(R.drawable.step_circle_done)
                    stepBg.backgroundTintList = null
                }
                i == tapCount && tapCount < 3 -> {
                    stepBg.setBackgroundResource(R.drawable.step_circle_active)
                    stepBg.backgroundTintList = android.content.res.ColorStateList.valueOf(currentRarity.theme.stepActiveColor)
                    activeStepAnim = ObjectAnimator.ofFloat(stepContainer, "translationY", 0f, -15f).apply {
                        duration = 400
                        repeatCount = ObjectAnimator.INFINITE
                        repeatMode = ObjectAnimator.REVERSE
                        interpolator = AccelerateDecelerateInterpolator()
                        start()
                    }
                }
                else -> {
                    stepBg.setBackgroundResource(R.drawable.step_circle_future)
                    stepBg.backgroundTintList = android.content.res.ColorStateList.valueOf(currentRarity.theme.stepFutureColor)
                }
            }
        }
    }

    /** Sandığın sürekli hafif sallanma (idle) animasyonunu başlatır. */
    private fun startIdleAnimation() {
        stopIdleAnimation()
        if (tapCount >= 4) return
        
        val durationMs: Long
        val transY: PropertyValuesHolder
        val rot: PropertyValuesHolder

        when (currentRarity) {
            ChestRarity.COMMON -> {
                durationMs = 2000L
                val ty0 = Keyframe.ofFloat(0f, 0f)
                val ty1 = Keyframe.ofFloat(0.25f, 0f)
                val ty2 = Keyframe.ofFloat(0.30f, -35f)
                val ty3 = Keyframe.ofFloat(0.35f, 0f)
                val ty4 = Keyframe.ofFloat(0.38f, -10f)
                val ty5 = Keyframe.ofFloat(0.41f, 0f)
                val ty6 = Keyframe.ofFloat(1f, 0f)
                transY = PropertyValuesHolder.ofKeyframe("translationY", ty0, ty1, ty2, ty3, ty4, ty5, ty6)
                
                val ry0 = Keyframe.ofFloat(0f, 0f)
                val ry1 = Keyframe.ofFloat(1f, 0f)
                rot = PropertyValuesHolder.ofKeyframe("rotation", ry0, ry1)
            }
            ChestRarity.RARE -> {
                durationMs = 1750L
                val ty0 = Keyframe.ofFloat(0f, 0f)
                val ty1 = Keyframe.ofFloat(0.25f, 0f)   
                val ty2 = Keyframe.ofFloat(0.30f, -35f) 
                val ty3 = Keyframe.ofFloat(0.35f, 0f)   
                val ty4 = Keyframe.ofFloat(0.38f, -10f) 
                val ty5 = Keyframe.ofFloat(0.41f, 0f)   
                val ty6 = Keyframe.ofFloat(1f, 0f)      
                transY = PropertyValuesHolder.ofKeyframe("translationY", ty0, ty1, ty2, ty3, ty4, ty5, ty6)
                
                val ry0 = Keyframe.ofFloat(0f, 0f)
                val ry1 = Keyframe.ofFloat(1f, 0f)
                rot = PropertyValuesHolder.ofKeyframe("rotation", ry0, ry1)
            }
            ChestRarity.EPIC -> {
                durationMs = 2000L // Beklemeli (2 saniye döngü)
                val ty0 = Keyframe.ofFloat(0f, 0f)
                val ty1 = Keyframe.ofFloat(0.25f, 0f)
                val ty2 = Keyframe.ofFloat(0.30f, -70f) // Zıplama tepe
                val ty3 = Keyframe.ofFloat(0.35f, 0f)   
                val ty4 = Keyframe.ofFloat(0.38f, -20f) 
                val ty5 = Keyframe.ofFloat(0.41f, 0f)
                val ty6 = Keyframe.ofFloat(1f, 0f)
                transY = PropertyValuesHolder.ofKeyframe("translationY", ty0, ty1, ty2, ty3, ty4, ty5, ty6)
                
                val ry0 = Keyframe.ofFloat(0f, 0f)
                val ry1 = Keyframe.ofFloat(0.25f, 0f)
                val ry2 = Keyframe.ofFloat(0.28f, 5f)
                val ry3 = Keyframe.ofFloat(0.32f, -5f)
                val ry4 = Keyframe.ofFloat(0.35f, 0f)
                val ry5 = Keyframe.ofFloat(1f, 0f)
                rot = PropertyValuesHolder.ofKeyframe("rotation", ry0, ry1, ry2, ry3, ry4, ry5)
            }
            ChestRarity.LEGENDARY -> {
                durationMs = 2000L // Destansı ile tamamen aynı
                val ty0 = Keyframe.ofFloat(0f, 0f)
                val ty1 = Keyframe.ofFloat(0.25f, 0f)
                val ty2 = Keyframe.ofFloat(0.30f, -70f) // Zıplama tepe
                val ty3 = Keyframe.ofFloat(0.35f, 0f)   
                val ty4 = Keyframe.ofFloat(0.38f, -20f) 
                val ty5 = Keyframe.ofFloat(0.41f, 0f)
                val ty6 = Keyframe.ofFloat(1f, 0f)
                transY = PropertyValuesHolder.ofKeyframe("translationY", ty0, ty1, ty2, ty3, ty4, ty5, ty6)
                
                val ry0 = Keyframe.ofFloat(0f, 0f)
                val ry1 = Keyframe.ofFloat(0.25f, 0f)
                val ry2 = Keyframe.ofFloat(0.28f, 5f)
                val ry3 = Keyframe.ofFloat(0.32f, -5f)
                val ry4 = Keyframe.ofFloat(0.35f, 0f)
                val ry5 = Keyframe.ofFloat(1f, 0f)
                rot = PropertyValuesHolder.ofKeyframe("rotation", ry0, ry1, ry2, ry3, ry4, ry5)
            }
        }

        idleAnim = ObjectAnimator.ofPropertyValuesHolder(binding.chestImage, transY, rot).apply {
            duration = durationMs
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.RESTART
            start()
        }
    }

    private fun stopIdleAnimation() {
        idleAnim?.cancel()
        idleAnim = null
        binding.chestImage.rotation = 0f
        binding.chestImage.translationX = 0f
        binding.chestImage.translationY = 0f
        binding.chestImage.scaleX = 1f
        binding.chestImage.scaleY = 1f
    }

    /** Ekrana tıklandığında sandığa hafif zıplama animasyonu uygular. */
    private fun playBounceAnimation() {
        stopIdleAnimation()
        val scaleUpX = ObjectAnimator.ofFloat(binding.chestImage, "scaleX", 1f, 1.18f)
        val scaleUpY = ObjectAnimator.ofFloat(binding.chestImage, "scaleY", 1f, 1.18f)
        val scaleDownX = ObjectAnimator.ofFloat(binding.chestImage, "scaleX", 1.18f, 1f)
        val scaleDownY = ObjectAnimator.ofFloat(binding.chestImage, "scaleY", 1.18f, 1f)

        val platUpX = ObjectAnimator.ofFloat(binding.chestPlatform, "scaleX", 1f, 1.18f)
        val platUpY = ObjectAnimator.ofFloat(binding.chestPlatform, "scaleY", 1f, 1.18f)
        val platDownX = ObjectAnimator.ofFloat(binding.chestPlatform, "scaleX", 1.18f, 1f)
        val platDownY = ObjectAnimator.ofFloat(binding.chestPlatform, "scaleY", 1.18f, 1f)

        val up = AnimatorSet().apply {
            playTogether(scaleUpX, scaleUpY, platUpX, platUpY)
            duration = 130
            interpolator = AccelerateDecelerateInterpolator()
        }
        val down = AnimatorSet().apply {
            playTogether(scaleDownX, scaleDownY, platDownX, platDownY)
            duration = 200
            interpolator = OvershootInterpolator(2.5f)
        }
        AnimatorSet().apply {
            playSequentially(up, down)
            start()
        }
        // Zıplama bittikten sonra idle animasyonunu yeniden başlat
        binding.chestImage.postDelayed({ if (isAdded && tapCount < 4) startIdleAnimation() }, 350)
    }

    /** Sandığı açma animasyonu ve görsel değişimi. */
    private fun openChest() {
        hintHandler.removeCallbacks(hintRunnable)
        
        binding.chestImage.setImageResource(currentRarity.openDrawableRes)
        val viewsToHide = listOf(
            binding.chestImage, 
            binding.stepsContainer, 
            binding.chestRarityLabel, 
            binding.chestHintText, 
            binding.chestPlatform, 
            binding.starContainer
        )
        
        val hideAnims = mutableListOf<android.animation.Animator>()
        viewsToHide.forEach { view ->
            val ty = android.animation.ObjectAnimator.ofFloat(view, "translationY", view.translationY, view.translationY + 500f)
            val alpha = android.animation.ObjectAnimator.ofFloat(view, "alpha", view.alpha, 0f)
            hideAnims.add(ty)
            hideAnims.add(alpha)
        }

        binding.chestOverlay.visibility = android.view.View.VISIBLE
        binding.chestOverlay.alpha = 0f
        
        binding.chestOverlay.post {
            val overlayAlpha = android.animation.ObjectAnimator.ofFloat(binding.chestOverlay, "alpha", 0f, 1f)
            hideAnims.add(overlayAlpha)

            val bgColor = androidx.core.content.ContextCompat.getColor(requireContext(), R.color.background_color)
            activity?.window?.let { w ->
                // Şerit varsa geçiş onun renginden başlar: Android 15+ pencereye yazılan rengi yok
                // saydığı için w.statusBarColor ekrandaki rengi göstermiyor.
                val fromColor = barStrips?.color ?: w.statusBarColor
                val colorAnim = android.animation.ValueAnimator.ofArgb(fromColor, bgColor)
                colorAnim.addUpdateListener { animator ->
                    val color = animator.animatedValue as Int
                    w.statusBarColor = color
                    w.navigationBarColor = color
                    barStrips?.color = color
                }
                hideAnims.add(colorAnim)
            }
            
            val phase1 = android.animation.AnimatorSet().apply {
                playTogether(hideAnims)
                duration = 700
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            }
            
            phase1.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    showReward()
                }
            })
            
            phase1.start()
        }
    }

    private fun showReward() {
        ChestSoundPlayer.playReward(requireContext())

        rewardShown = true
        if (!outcomeLogged) {
            outcomeLogged = true
            val now = android.os.SystemClock.elapsedRealtime()
            // showReward yalnızca sunucu sonucu geldikten sonra çağrılabildiği için
            // outcomeReadyAtMs burada her zaman set edilmiştir.
            val serverWaitMs = (outcomeReadyAtMs - screenOpenedAtMs).coerceAtLeast(0L)
            AnalyticsLogger.logChestOpenComplete(
                finalRarity = currentRarity.name,
                rewardType = serverRewardType,
                rewardAmount = serverRewardAmount,
                durationMs = now - screenOpenedAtMs,
                serverWaitMs = serverWaitMs,
                animationMs = (now - outcomeReadyAtMs).coerceAtLeast(0L),
                chestSource = chestSource,
            )
        }

        // Ödül sunucudan geldi ve bakiyeye ZATEN yazıldı; burada yalnızca gösteriliyor.
        val isKeyReward = serverRewardType == "KEY"
        val earnedGold = if (isKeyReward) 0 else serverRewardAmount
        val earnedKey = if (isKeyReward) serverRewardAmount else 0

        val textValue = serverRewardAmount.toString()
        val textDrawable = if (isKeyReward) R.drawable.key else R.drawable.gold_ic
        val coinDrawable = when {
            isKeyReward -> R.drawable.key
            currentRarity == ChestRarity.LEGENDARY -> R.drawable.shop_coin_ic3
            currentRarity == ChestRarity.EPIC -> R.drawable.shop_coin_ic2
            else -> R.drawable.shop_coin_ic1
        }

        earnedGoldAmount = earnedGold
        earnedKeyAmount = earnedKey
        // Bakiye sunucuda güncellendi; üst paneli tazelemek yeterli.
        (activity as? MainActivity)?.refreshWalletUi()

        // Boncuk çıktıysa ekranın kahramanı boncuk; altın/anahtar küçük ikinci satıra iniyor.
        chestBeadType()?.let { bead ->
            showBeadHero(bead, textValue, textDrawable)
            return
        }

        binding.chestRewardText.text = textValue
        binding.chestRewardText.setCompoundDrawablesWithIntrinsicBounds(textDrawable, 0, 0, 0)
        binding.chestRewardCoin.setImageResource(coinDrawable)

        binding.chestRewardCoin.visibility = android.view.View.VISIBLE
        binding.chestRewardText.visibility = android.view.View.VISIBLE
        
        val coinScaleX = android.animation.ObjectAnimator.ofFloat(binding.chestRewardCoin, "scaleX", 0f, 1f)
        val coinScaleY = android.animation.ObjectAnimator.ofFloat(binding.chestRewardCoin, "scaleY", 0f, 1f)
        val coinAlpha = android.animation.ObjectAnimator.ofFloat(binding.chestRewardCoin, "alpha", 0f, 1f)
        val textAlpha = android.animation.ObjectAnimator.ofFloat(binding.chestRewardText, "alpha", 0f, 1f)
        
        val rewardAnim = android.animation.AnimatorSet().apply {
            playTogether(coinScaleX, coinScaleY, coinAlpha, textAlpha)
            duration = 500
            interpolator = android.view.animation.OvershootInterpolator(1.5f)
        }
        
        rewardAnim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                canClose = true
                showBonusReward()
            }
        })
        
        rewardAnim.start()
    }

    /**
     * Ek ödül gösterildi (boncuk kahramanı ya da boncuklu sandığın ek altını): ekran artık
     * yalnız düğmeyle kapanıyor; dokunuş yok sayılıyor (bkz. onScreenTapped).
     */
    private var bonusShown = false

    /** Sunucunun verdiği boncuk (BeadType); yoksa ya da bu sürüm tanımıyorsa null. */
    private fun chestBeadType(): com.example.app.abacus.AbacusPreferences.BeadType? =
        serverRewardBead.takeIf { it.isNotEmpty() }?.let { name ->
            runCatching { com.example.app.abacus.AbacusPreferences.BeadType.valueOf(name) }.getOrNull()
        }

    /**
     * Boncuk çıktı: ortada büyük boncuk, "Yeni boncuk kazandın!" + boncuğun adı, sandığın normal
     * ödülü küçük satırda, "Abaküsünü süsle" (asıl) ve "Tamam" düğmeleri. Boncuk sunucuda
     * haveBead'e zaten yazıldı.
     *
     * NEDEN AYRI EKRAN: eskiden boncuk, altın simgesinin altında küçük bir satırdı; çocuk asıl
     * hediyeyi fark etmiyordu ve düğmeler ekranın altından taşıyordu (07.12.2026 telefon testi).
     */
    private fun showBeadHero(
        bead: com.example.app.abacus.AbacusPreferences.BeadType,
        rewardText: String,
        rewardIconRes: Int,
    ) {
        val b = _binding ?: return
        // Ekran yalnız düğmeyle kapansın: hem animasyon sırasında hem sonrasında dokunuş yok.
        bonusShown = true
        b.chestRewardCoin.visibility = View.GONE
        b.chestRewardText.visibility = View.GONE

        b.chestBeadHeroTitle.text = appString(R.string.ui_yeni_boncuk_kazandin)
        b.chestBeadHeroName.text = appString(ChestBeadNames.nameRes(bead))
        b.chestBeadHeroImage.setImageDrawable(
            com.example.app.abacus.AbacusBeadRenderer.buildBeadForType(requireContext(), bead, false),
        )
        b.chestBeadHeroCount.text = appString(R.string.ui_yeni_boncuk_x, serverRewardBeadCount.coerceAtLeast(1))

        // Normal ödül: küçük simge + miktar ("+150").
        b.chestBeadHeroReward.text = "+$rewardText"
        val iconPx = (22 * resources.displayMetrics.density).toInt()
        androidx.core.content.ContextCompat.getDrawable(requireContext(), rewardIconRes)?.let { icon ->
            icon.setBounds(0, 0, iconPx, iconPx)
            b.chestBeadHeroReward.setCompoundDrawablesRelative(icon, null, null, null)
        }

        b.chestBeadHeroCustomize.text = appString(R.string.ui_abakusunu_susle)
        b.chestBeadHeroCustomize.setOnClickListener {
            if (!canClose) return@setOnClickListener
            canClose = false
            tapCount = 5
            AnalyticsLogger.logBeadWonClosed(bead.name, chestSource, AnalyticsLogger.BEAD_WON_CLOSE_CUSTOMIZE)
            val main = activity as? MainActivity
            closeFragment()
            // Sandık kapanıp alttaki akış (ders sonu kuyruğu vb.) bitince özelleştirme açılıyor.
            main?.requestAbacusCustomization()
        }
        b.chestBeadHeroOk.text = appString(R.string.ui_sandik_tamam)
        b.chestBeadHeroOk.setOnClickListener {
            if (!canClose) return@setOnClickListener
            canClose = false
            tapCount = 5
            AnalyticsLogger.logBeadWonClosed(bead.name, chestSource, AnalyticsLogger.BEAD_WON_CLOSE_OK)
            closeFragment()
        }

        b.chestBeadHero.visibility = View.VISIBLE
        b.chestBeadHeroImage.scaleX = 0f
        b.chestBeadHeroImage.scaleY = 0f
        val heroAlpha = ObjectAnimator.ofFloat(b.chestBeadHero, "alpha", 0f, 1f).apply { duration = 250 }
        val beadPop = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(b.chestBeadHeroImage, "scaleX", 0f, 1f),
                ObjectAnimator.ofFloat(b.chestBeadHeroImage, "scaleY", 0f, 1f),
            )
            duration = 550
            interpolator = OvershootInterpolator(1.6f)
        }
        AnimatorSet().apply {
            playTogether(heroAlpha, beadPop)
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    canClose = true
                }
            })
            start()
        }
    }

    /**
     * Normal ödülün altında ek satır: boncuklu sandıkta bütün boncuklara sahip olana verilen ek
     * altın. (Boncuk çıktıysa bu satır değil [showBeadHero].)
     */
    private fun showBonusReward() {
        val b = _binding ?: return
        when {
            serverExtraGold > 0 -> {
                b.chestBeadRewardImage.setImageResource(R.drawable.gold_ic)
                b.chestBeadRewardText.text = "+$serverExtraGold"
            }
            else -> return
        }
        bonusShown = true
        b.chestBonusOkButton.text = appString(R.string.ui_sandik_tamam)
        b.chestBonusOkButton.setOnClickListener {
            if (!canClose) return@setOnClickListener
            canClose = false
            tapCount = 5
            closeFragment()
        }
        b.chestBeadRewardRow.visibility = View.VISIBLE
        b.chestBeadRewardRow.animate().alpha(1f).setDuration(300).start()
    }

    private fun closeFragment() {
        val resultBundle = Bundle().apply {
            putInt(RESULT_EARNED_GOLD, earnedGoldAmount)
            putInt(RESULT_EARNED_KEY, earnedKeyAmount)
        }
        val fm = parentFragmentManager
        val topName = if (fm.backStackEntryCount > 0) fm.getBackStackEntryAt(fm.backStackEntryCount - 1).name else null

        if (topName == "map_chest") {
            // Haritaya dönüşte kullanıcının gördüğü tek ekran bu (ChestFragment kendi ekranını hiç
            // göstermiyor); bu yüzden kayma animasyonu burada, gerçek ödülü gösteren bu ekranın
            // üzerinde yapılıyor. Animasyon bitince (ya da bir aksilik olursa yedek süreyle) kapatılıyor.
            //
            // ChestFragment'i animasyon BAŞLAMADAN hemen önce görünmez yapıyoruz: aksi halde biz
            // sağa kayarken solda ChestFragment'in kendi (eşleşmeyen/boş görünen) ekranı ortaya
            // çıkıyordu — animasyon bitene kadar bekleseydik bu görünürdü. Şimdi kayma sırasında
            // solda direkt harita görünüyor.
            (fm.fragments.firstOrNull { it is ChestFragment } as? ChestFragment)?.hideOwnScreenForChestClose()
            // Kayma başlamadan ÖNCE zemini kaldır: aksi halde 300 ms boyunca solda harita
            // görünüyor ve rozet gelene kadar öyle kalıyordu. Artık harita, ne göstereceğimiz
            // belli olana kadar hiç açılmıyor; gösterilecek bir şey yoksa kuyruk zemini
            // indirip haritayı yumuşakça getiriyor.
            (activity as? MainActivity)?.raisePostLessonBackdropForHandoff("chestHandoff")
            var closeHandled = false
            // Play vitals: animasyon bitince popBackStackImmediate IllegalStateException atıyordu
            // (uygulama bu arada arka plana düşüp durum kaydedilmişti ya da fragment ayrılmıştı).
            fun finishClose() {
                if (closeHandled || fm.isDestroyed) return
                if (isAdded && fm.isStateSaved) {
                    // Durum kaydedildikten sonra pop yapılamaz; kullanıcı dönünce (onStart) yeniden dene.
                    pendingChestHandoffClose = { finishClose() }
                    return
                }
                closeHandled = true
                pendingChestHandoffClose = null
                if (isAdded) {
                    try {
                        fm.popBackStackImmediate(topName, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
                    } catch (e: IllegalStateException) {
                        // Örn. başka bir işlem yürütülürken çağrıldı: senkron yerine sıraya al.
                        android.util.Log.w("NewChestFragment", "finishClose: popBackStackImmediate olmadı, sıraya alınıyor", e)
                        fm.popBackStack(topName, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
                    }
                }
                fm.setFragmentResult("chest_closed", resultBundle)
            }
            val rootView = binding.root
            rootView.animate()
                // SOLA çıkıyor: zincirdeki her ekran sağdan girip sola çıkıyor ve böylece
                // sandık → rozet → yeni seri tek bir ileri hareket gibi okunuyor. Eskiden
                // sağa kayıyordu, yani bir sonraki ekranla aynı yönden çakışıyordu.
                .translationX(-rootView.width.toFloat() * RtlSupport.endSign(rootView))
                .setDuration(400L)
                .withEndAction { finishClose() }
                .start()
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ finishClose() }, 700L)
            return
        }

        // "chest_closed" sonucu, alttaki fragment'i (ör. ChestFragment) anında görünür/kaydırılabilir
        // hale getiriyor. Bu yüzden önce NewChestFragment'i senkron olarak (Immediate) kaldırıp,
        // altındaki ekran zaten "dinlenme" halindeyken sonucu gönderiyoruz — aksi halde alttaki
        // fragment daha NewChestFragment tam kalkmadan animasyona başlayıp tuhaf bir "dönüşme" görüntüsü oluşuyordu.
        if (topName == "mission_chest" || topName == "shop_chest" || topName == BACK_STACK_CUP_PATH_ROAD ||
            topName == BACK_STACK_STREAK_CHEST
        ) {
            fm.popBackStackImmediate(topName, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        } else {
            val main = activity as? MainActivity
            if (main != null) {
                main.finishTasksOverlayAnimated("NewChestFragment.close")
            } else {
                fm.popBackStackImmediate()
            }
        }
        fm.setFragmentResult("chest_closed", resultBundle)
    }

    override fun onDestroyView() {
        super.onDestroyView()

        // Ödül görülmeden çıkıldıysa kaydet. Tüm Activity'ler portrait kilitli olduğu için
        // burası ekran döndürmeyle tetiklenmez; gerçekten terk edilen akışları ölçer.
        if (!rewardShown && !outcomeLogged) {
            outcomeLogged = true
            AnalyticsLogger.logChestAbandoned(
                atTap = tapCount,
                durationMs = android.os.SystemClock.elapsedRealtime() - screenOpenedAtMs,
                // 0 = sunucu cevabı hiç gelmedi; kullanıcı beklerken çıktı.
                serverWaitMs = (outcomeReadyAtMs - screenOpenedAtMs).takeIf { outcomeReadyAtMs > 0L },
                chestSource = chestSource,
            )
        }

        activity?.window?.let { w ->
            originalStatusBarColor?.let { w.statusBarColor = it }
            originalNavigationBarColor?.let { w.navigationBarColor = it }
        }
        barStrips?.remove()
        barStrips = null
        hintHandler.removeCallbacks(hintRunnable)
        starHandler.removeCallbacks(starSpawner)
        stopIdleAnimation()
        activeStepAnim?.cancel()
        _binding = null
    }

    /** Sandığın etrafında yukarı süzülen yıldızlar oluşturur. */
    private fun spawnStar() {
        val container = binding.starContainer
        if (container.width == 0 || container.height == 0) return

        val starDrawables = listOf(R.drawable.ic_star_diamond, R.drawable.ic_star_four_point)
        val star = ImageView(requireContext()).apply {
            setImageResource(starDrawables.random())
            imageTintList = android.content.res.ColorStateList.valueOf(currentRarity.theme.starColor)
            alpha = 0f
        }

        val size = Random.nextInt(35, 75)
        val params = FrameLayout.LayoutParams(size, size)
        
        // X koordinatı: ekranın tamamından rastgele (full genişlik)
        val startX = Random.nextInt(0, container.width - size).toFloat()
        
        // Y koordinatı: stepsContainer top ve chestPlatform top arasında
        val topLimit = binding.chestPlatform.y
        val bottomLimit = binding.stepsContainer.y
        if (bottomLimit <= topLimit || topLimit == 0f) return 
        
        val startY = topLimit + Random.nextFloat() * (bottomLimit - topLimit)
        
        star.x = startX
        star.y = startY
        container.addView(star, params)

        val endY = startY - Random.nextInt(200, 400)
        val animDuration = Random.nextLong(2000, 3500)

        val moveAnim = ObjectAnimator.ofFloat(star, "y", startY, endY).apply {
            duration = animDuration
            interpolator = LinearInterpolator()
        }

        val fade0 = Keyframe.ofFloat(0f, 0f)
        val fade1 = Keyframe.ofFloat(0.3f, 1f)
        val fade2 = Keyframe.ofFloat(0.7f, 1f)
        val fade3 = Keyframe.ofFloat(1f, 0f)
        val alphaHolder = PropertyValuesHolder.ofKeyframe("alpha", fade0, fade1, fade2, fade3)
        
        val alphaAnim = ObjectAnimator.ofPropertyValuesHolder(star, alphaHolder).apply {
            duration = animDuration
        }

        AnimatorSet().apply {
            playTogether(moveAnim, alphaAnim)
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    container.removeView(star)
                }
            })
            start()
        }
    }
}
