package com.example.app

import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.app.abacus.AbacusBeadController
import com.example.app.abacus.AbacusBeadRenderer
import com.example.app.abacus.AbacusFrameRenderer
import com.example.app.abacus.AbacusPreferences
import com.example.app.auth.AuthManager
import com.example.app.databinding.FragmentProfileBinding
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieProperty
import com.airbnb.lottie.model.KeyPath
import com.airbnb.lottie.value.LottieValueCallback
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.text.SimpleDateFormat
import java.util.Locale

class ProfileFragment : Fragment() {

    companion object {
        private const val ARG_TARGET_UID = "target_uid"

        /** imgProfilePhoto'nun boyutu (fragment_profile.xml); avatar bu boyutta bitmap'e çiziliyor. */
        private const val AVATAR_SIZE_DP = 240

        /** Açık avatar zemininde ad ve ayarlar ikonu bu renkte. */
        private const val HEADER_DARK_TEXT = 0xFF3C3C3C.toInt()

        /** Kendi profiliniz için: ProfileFragment() */
        /** Başkasının profili için: ProfileFragment.newInstance(uid) */
        fun newInstance(targetUid: String): ProfileFragment {
            return ProfileFragment().apply {
                arguments = android.os.Bundle().apply {
                    putString(ARG_TARGET_UID, targetUid)
                }
            }
        }
    }

    private var _binding: FragmentProfileBinding? = null
    private val binding get() = _binding!!
    private lateinit var authManager: AuthManager
    private val auth = FirebaseAuth.getInstance()
    private val firestore = FirebaseFirestore.getInstance()
    private var isDataLoaded = false
    private var isUserDataLoading = false

    /** Başkasının profilini gösterirken set edilir. Null = kendi profili */
    private var targetUid: String? = null
    private val isOtherUser get() = targetUid != null && targetUid != auth.currentUser?.uid

    /**
     * Profil kartının gösterdiği rozet verisi; kart yalnızca buradan okur.
     * [BadgeProgressRepository] giriş yapan kullanıcıya ait ortak depo: sezon ödül kapısı
     * bekleyen sezonu oradan okuyor. Eskiden başkasının profili de oraya yazılıyordu ve
     * o kişinin toplanmamış sezon ödülü bizim hesapta "Ödülleri topla" ekranı açıyordu.
     */
    private var shownBadgeProgress = UserBadgeProgress()
    private var shownBadgeStates: List<BadgeState> = BadgeProgressEngine.calculate(shownBadgeProgress)

    /**
     * [shareWithRepo]: yalnızca Firestore'dan gerçekten okunan veri ortak depoya geçer.
     * Okuma hatasında boş veriyle depoyu ezmiyoruz (bekleyen ödül vb. silinirdi).
     */
    private fun showBadgeProgress(progress: UserBadgeProgress, shareWithRepo: Boolean) {
        shownBadgeProgress = progress
        shownBadgeStates = BadgeProgressEngine.calculate(progress)
        if (shareWithRepo && !isOtherUser) BadgeProgressRepository.update(progress)
    }
    private val lockedBaseColor: Int
        get() = ContextCompat.getColor(requireContext(), R.color.badge_locked_base)
    private val lockedTopColor: Int
        get() = ContextCompat.getColor(requireContext(), R.color.badge_locked_top)
    private val unlockedValueStrokeColor = 0xFFFF8F00.toInt()
    private val bronzeToneColor: Int
        get() = ContextCompat.getColor(requireContext(), R.color.badge_tone_bronze_filter)
    private val silverToneColor: Int
        get() = ContextCompat.getColor(requireContext(), R.color.badge_tone_silver_filter)
    private val redToneColor: Int
        get() = ContextCompat.getColor(requireContext(), R.color.badge_tone_red_filter)
    private val purpleToneColor: Int
        get() = ContextCompat.getColor(requireContext(), R.color.badge_tone_purple_filter)
    private val badgeProgressCollection = "badgeProgress"
    private val badgeProgressStateDoc = "state"

    private data class ProfileBadgeSlot(
        val container: View,
        val base: LottieAnimationView,
        val top: LottieAnimationView,
        val valueText: TextView,
    )

    private data class ProfileBadgeRenderConfig(
        val baseAsset: String?,
        val topAsset: String,
        val topHoldFrame: Float,
        val topScale: Float,
        val topBackgroundRes: Int?,
    )


    // unlocked=false rozetler, unlocked slotları dolduktan sonra bu sırayla eklenir.
    private val lockedPriorityOrder = listOf(
        BadgeKind.ROCKET,
        BadgeKind.GOLF,
        BadgeKind.FISHING,
        BadgeKind.DART,
        BadgeKind.BOWLING,
        BadgeKind.VOLCANO,
        BadgeKind.TORNADO,
        BadgeKind.DINO,
        BadgeKind.CROCODILE,
        BadgeKind.GOAT,
        BadgeKind.EAGLE,
        BadgeKind.FLY,
        BadgeKind.KARATE,
        BadgeKind.BRONZE,
        BadgeKind.SILVER,
        BadgeKind.GOLD,
        BadgeKind.CUP,
    )


    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentProfileBinding.inflate(inflater, container, false)
        return binding.root
    }

    private val googleReauthLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(ApiException::class.java)
            if (account != null) {
                // Google hesabı ile yeniden kimlik doğrulama yap
                reauthenticateWithGoogleAccount(account)
            }
        } catch (e: ApiException) {
            Toast.makeText(context, appString(R.string.ui_google_ile_kimlik_dogrulama_basarisiz_x, e.message), Toast.LENGTH_SHORT).show()
        }
    }
    


    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Argümandan hedef UID oku
        targetUid = arguments?.getString(ARG_TARGET_UID)?.takeIf { it.isNotEmpty() }

        authManager = AuthManager()
        authManager.initialize(requireContext())
        
        // Önce widget'ları gizle (veriler yüklenene kadar)
        showLoadingState()
        binding.profileBadgesCard.visibility = View.GONE

        setupClickListeners()

        // Sabit üst panelin altındaki çizgi yalnızca içerik aşağı kaydırılmışken görünür; en üstte
        // panel avatar alanıyla tek parça duruyor.
        binding.profileScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            val a = if (scrollY > 0) 1f else 0f
            binding.profileTopDivider.alpha = a
            binding.otherUserTopDivider.alpha = a
        }

        // Verileri yükle
        loadUserData()
    }
    
    override fun onResume() {
        super.onResume()
        (activity as? MainActivity)?.setStatusBarTint(headerColor)
        resumeCupAnimations()
        bindMasteryLeague()
        if (!isDataLoaded && !isUserDataLoading) {
            reloadUserData()
        }
    }

    private fun resumeCupAnimations() {
        if (_binding == null) return
        val cupIds = listOf(R.id.cupCard1, R.id.cupCard2, R.id.cupCard3, R.id.cupCard4, R.id.cupCard5, R.id.cupCard6)
        cupIds.forEach { id ->
            val lottie = binding.root.findViewById<View>(id)?.findViewById<com.airbnb.lottie.LottieAnimationView>(R.id.cardLottie)
            lottie?.resumeAnimation()
        }
    }
    
    /**
     * Ustalık göstergesi (yalnız kendi profilimizde): ünitelerin en yüksek liginin kupası ve toplam
     * ustalık kupası. Hiç ustalık oynanmadıysa gizli (diğer satırlar gibi boşken görünmüyor).
     * Cihaz kaydından okunur; bulut kayıtları arka planda birleşir, sonraki açılışta görünür.
     * Dokununca ünite → lig listesi. Tasarım: docs/UNITE_SONU_DONGUSU_TASARIM.md 19.
     */
    private fun bindMasteryLeague() {
        if (_binding == null) return
        val row = binding.masteryLeagueRow
        if (isOtherUser) {
            row.visibility = View.GONE
            return
        }
        val ctx = requireContext().applicationContext
        // 26 ünitenin eşitlemesi ve cihaz kayıtlarının okunması arka planda; gösterge hazır olunca.
        com.example.app.mastery.MasteryWork.load({
            com.example.app.mastery.MasteryLeagueRepository.syncAll(ctx)
            com.example.app.mastery.MasteryProgressRepository.syncOnce(ctx, com.example.app.mastery.MasteryUnit.ADDITION_DIRECT)
            com.example.app.mastery.MasteryLeagueRepository.allLocal(ctx).values to
                com.example.app.mastery.MasteryProgressRepository.totalCups(ctx)
        }) { (leagues, cups) ->
            if (_binding != null && isAdded) showMasteryLeague(leagues, cups)
        }
    }

    private fun showMasteryLeague(leagues: Collection<com.example.app.mastery.LeagueState>, cups: Int) {
        val row = binding.masteryLeagueRow
        // Eski tek ligden gelen hesapta kupa var ama bütün üniteler Bronz ve oynanmamış olabilir:
        // gösterge Bronz + kupa, liste boş olduğundan dokunma kapalı.
        val anyLeague = leagues.any { !com.example.app.mastery.MasteryLeague.isUntouched(it) }
        val played = cups > 0 || anyLeague
        if (!played) {
            row.visibility = View.GONE
            return
        }
        val tier = com.example.app.mastery.MasteryLeague.highestTier(leagues)
        binding.masteryLeagueIcon.setImageResource(com.example.app.mastery.MasteryLeagueDialogs.badgeRes(tier))
        binding.tvMasteryCups.text = cups.toString()
        row.contentDescription = appString(com.example.app.mastery.MasteryLeagueDialogs.nameRes(tier)) + ", " +
            appString(R.string.ui_ustalik_kupasi_x, cups)
        row.visibility = View.VISIBLE
        if (anyLeague) {
            row.setOnClickListener { com.example.app.mastery.MasteryLeagueDialogs.showUnitLeagues(requireContext()) }
        } else {
            row.setOnClickListener(null)
            row.isClickable = false
        }
    }

    private fun showLoadingState() {
        binding.tvCompletedLessons.visibility = View.GONE
        binding.tvTotalTime.visibility = View.GONE
        binding.tvLongestStreak.visibility = View.GONE
    }
    
    private fun hideLoadingState() {
        binding.tvCompletedLessons.visibility = View.VISIBLE
        binding.tvTotalTime.visibility = View.VISIBLE
        binding.tvLongestStreak.visibility = View.VISIBLE
    }

    /**
     * Profildeki büyük avatarı çizer. [config] null ise (başkasının avatarı yoksa) non_user.
     * Kendi profilimizde ağı beklemeden yerel kopya gösteriliyor; bkz. [AvatarStore].
     *
     * Avatar dairesiz çiziliyor; arka plan rengi bütün avatar alanını, kendi profilimizde sabit üst
     * paneli ve telefonun durum çubuğunu kaplıyor (Duolingo gibi).
     */
    private fun showAvatar(config: AvatarConfig?) {
        if (!isAdded || view == null) return
        if (config == null) {
            binding.imgProfilePhoto.setImageResource(R.drawable.non_user)
            applyHeaderColor(null)
            return
        }
        val sizePx = (AVATAR_SIZE_DP * resources.displayMetrics.density).toInt()
        binding.imgProfilePhoto.setImageBitmap(
            AvatarView.toBitmap(requireContext(), config, sizePx, withBackground = false),
        )
        val bg = config.values["backgroundColor"]
            ?.let { runCatching { Color.parseColor("#$it") }.getOrNull() }
        applyHeaderColor(bg)
    }

    /** Avatar alanının ve (kendi profilimizde) üst panel ile durum çubuğunun rengi. */
    private var headerColor: Int? = null

    private fun applyHeaderColor(color: Int?) {
        headerColor = color
        val bg = color ?: ContextCompat.getColor(requireContext(), R.color.background_color)
        binding.avatarHeader.setBackgroundColor(bg)
        // Açık zeminde (pastel arka planların çoğu) yazı ve ikon koyu, koyu zeminde beyaz.
        val light = androidx.core.graphics.ColorUtils.calculateLuminance(bg) > 0.5
        val fg = if (light) HEADER_DARK_TEXT else Color.WHITE
        if (isResumed) (activity as? MainActivity)?.setStatusBarTint(color)
        if (isOtherUser) {
            // Başkasının profilinde üstte geri düğmeli bar var; o da avatarın rengini alıyor.
            binding.otherUserProfileTopBar.setBackgroundColor(bg)
            binding.tvOtherUserProfileName.setTextColor(fg)
            binding.btnOtherUserProfileBack.setColorFilter(fg)
            binding.btnStudentProgress.setColorFilter(fg)
            binding.otherUserTopDivider.setBackgroundColor(
                androidx.core.graphics.ColorUtils.blendARGB(bg, Color.BLACK, 0.15f),
            )
            return
        }
        binding.profileTopPanel.setBackgroundColor(bg)
        binding.tvTopLeftName.setTextColor(fg)
        binding.btnAccountSettings.setColorFilter(fg)
        binding.profileTopDivider.setBackgroundColor(
            androidx.core.graphics.ColorUtils.blendARGB(bg, Color.BLACK, 0.15f),
        )
    }
    
    private fun reloadUserData() {
        val currentUser = auth.currentUser
        if (currentUser != null) {
            // Firebase Auth'da kullanıcı bilgilerini yeniden yükle
            currentUser.reload()
                .addOnSuccessListener {
                    // Fragment hala ekliyse reload başarılı - kullanıcı bilgilerini tekrar yükle
                    if (!isAdded || view == null) return@addOnSuccessListener
                    loadUserData()
                }
                .addOnFailureListener { e ->
                    Log.e("ProfileFragment", "Kullanıcı bilgileri yeniden yüklenemedi", e)
                }
        }
    }
    
    private fun loadUserData() {
        if (isUserDataLoading) return
        isUserDataLoading = true

        if (!isAdded || view == null) {
            isUserDataLoading = false
            return
        }

        val uid = targetUid ?: auth.currentUser?.uid
        if (uid == null) {
            isUserDataLoading = false
            return
        }

        // Kendi profilimizde yerel avatar hemen; başkasınınki Firestore'dan gelene kadar non_user.
        showAvatar(if (isOtherUser) null else AvatarStore.loadActive(requireContext()))

        // Başkasının profilinde `users` dokümanı okunamaz (yalnızca sahibi ve onaylı
        // öğretmenler okuyabilir — bkz. firestore.rules). Görüntülenecek alanlar
        // `publicProfiles` aynasından geliyor.
        val profileCollection = if (isOtherUser) "publicProfiles" else "users"
        firestore.collection(profileCollection).document(uid)
            .get()
            .addOnSuccessListener { doc ->
                if (!isAdded) {
                    isUserDataLoading = false
                    return@addOnSuccessListener
                }
                if (doc.exists()) {
                    loadBadgeProgressFromFirestore(uid)
                    loadAbacusPreview(uid)
                    if (!isOtherUser) loadCupPathScores() else loadCupPathScoresForUser(uid)

                    val remoteAvatar = doc.getString(AvatarStore.FIRESTORE_FIELD)
                    if (isOtherUser) {
                        showAvatar(AvatarConfig.decode(remoteAvatar))
                    } else {
                        // Yeni cihaz / yeniden kurulum: Firestore'daki avatar yerele alınır.
                        if (AvatarStore.applyRemote(requireContext(), remoteAvatar)) {
                            (activity as? MainActivity)?.refreshProfileNavIcon()
                        }
                        showAvatar(AvatarStore.loadActive(requireContext()))
                    }

                    // Kullanıcı Adı (Sol üstte büyük)
                    val docName = doc.getString("name")
                    val displayName = if (!docName.isNullOrBlank()) {
                        docName
                    } else if (!isOtherUser && !auth.currentUser?.displayName.isNullOrBlank()) {
                        auth.currentUser?.displayName
                    } else {
                        appString(R.string.ui_kullanici)
                    }
                    binding.tvTopLeftName.text = displayName
                    if (isOtherUser) binding.tvOtherUserProfileName.text = displayName

                    // Kullanıcı ID ve Katılım Yılı
                    // Katılım yılı: kendi profilimizde auth metadata, başkasında Firestore'daki createdAt
                    val year = if (!isOtherUser) {
                        val ts = auth.currentUser?.metadata?.creationTimestamp ?: System.currentTimeMillis()
                        java.util.Calendar.getInstance().apply { timeInMillis = ts }.get(java.util.Calendar.YEAR)
                    } else {
                        val ts = doc.getTimestamp("createdAt")?.toDate()?.time ?: System.currentTimeMillis()
                        java.util.Calendar.getInstance().apply { timeInMillis = ts }.get(java.util.Calendar.YEAR)
                    }
                    val userId = doc.getString("userId") ?: ""
                    if (userId.isNotEmpty()) {
                        binding.tvUsernameAndDate.text = appString(R.string.ui_x_x_yilinda_katildi, userId, year)
                    } else {
                        binding.tvUsernameAndDate.text = appString(R.string.ui_x_yilinda_katildi, year)
                    }

                    // Tamamlanan ders yüzdesi
                    binding.tvCompletedLessons.text = appString(R.string.ui_hesaplaniyor)
                    GlobalLessonData.calculateGlobalCompletionPercentage(uid) { percentage ->
                        if (isAdded) binding.tvCompletedLessons.text = appString(R.string.ui_x_tamamlandi, percentage)
                    }

                    // Toplam geçirilen süre
                    if (!isOtherUser) {
                        val firestoreTimeSpent = doc.getLong("totalTimeSpent") ?: 0L
                        viewLifecycleOwner.lifecycleScope.launch {
                            TimeTracker.unsyncedTimeFlow.collect { unsynced ->
                                if (isAdded) updateTotalTimeDisplay(firestoreTimeSpent + unsynced)
                            }
                        }
                    } else {
                        val totalTime = doc.getLong("totalTimeSpent") ?: 0L
                        updateTotalTimeDisplay(totalTime)
                    }

                    // En uzun günlük seri.
                    //
                    // Dokümandan okunuyor, yerel [StreakRepository]'den değil: bu kart
                    // başkasının profilinde de açılıyor ve oradaki kaynak `publicProfiles`
                    // aynası. Tek bir okuma yolu olması için kendi profilimizde de aynı
                    // alan okunuyor — zaten toplam süre ve ders yüzdesi de oradan geliyor.
                    val longestStreak = doc.getLong("longestStreak") ?: 0L
                    binding.tvLongestStreak.text = appPlural(R.plurals.ui_en_uzun_seri_x_gun, longestStreak, longestStreak)

                    // Takipçi / Takip edilen sayaçları
                    val followersCount = doc.getLong("followersCount") ?: 0L
                    val followingCount = doc.getLong("followingCount") ?: 0L
                    binding.tvFollowersCount.text = followersCount.toString()
                    binding.tvFollowingCount.text = followingCount.toString()

                    // Takip Et butonu durumu (diğer kullanıcı modunda)
                    if (isOtherUser) {
                        updateFollowButtonState(uid)
                    }

                    hideLoadingState()
                    isDataLoaded = true
                    isUserDataLoading = false
                } else {
                    showBadgeProgress(UserBadgeProgress(), shareWithRepo = true)
                    bindRandomProfileBadges()
                    showAvatar(if (isOtherUser) null else AvatarStore.loadActive(requireContext()))
                    binding.tvLongestStreak.text = appString(R.string.ui_en_uzun_seri_0_gun)
                    hideLoadingState()
                    isDataLoaded = true
                    isUserDataLoading = false
                }
            }
            .addOnFailureListener { e ->
                if (!isAdded) {
                    isUserDataLoading = false
                    return@addOnFailureListener
                }
                showBadgeProgress(UserBadgeProgress(), shareWithRepo = false)
                bindRandomProfileBadges()
                Log.e("ProfileFragment", "Firestore'dan kullanıcı bilgileri yüklenemedi", e)
                hideLoadingState()
                isDataLoaded = true
                isUserDataLoading = false
            }
    }

    /** Hedef kullanıcıyı takip edip etmediğimizi okuyup butonu günceller. */
    private fun updateFollowButtonState(targetUid: String) {
        val myUid = auth.currentUser?.uid ?: return
        firestore.collection("users").document(targetUid)
            .collection("followers").document(myUid)
            .get()
            .addOnSuccessListener { doc ->
                if (!isAdded) return@addOnSuccessListener
                applyFollowButtonState(targetUid, following = doc.exists())
            }
    }

    /**
     * Takip butonunun hem GÖRÜNÜMÜNÜ hem DAVRANIŞINI tek yerden kurar.
     *
     * İkisi ayrı yerlerde kurulsaydı "TAKİP EDİLİYOR" yazarken takip eden bir butona
     * düşmek mümkün olurdu; metin ve tıklama her zaman birlikte değişmeli.
     *
     * Takip edilirken buton artık KAPALI değil: ikinci dokunuş takibi bırakıyor. Bu yüzden
     * yarı saydamlık da kaldırıldı — o, dokunulamayan bir buton demekti.
     */
    private fun applyFollowButtonState(targetUid: String, following: Boolean) {
        binding.btnAddFriend.isEnabled = true
        binding.btnAddFriend.alpha = 1f
        if (following) {
            binding.btnAddFriend.text = appString(R.string.ui_takip_ediliyor)
            binding.btnAddFriend.setOnClickListener { confirmUnfollow(targetUid) }
        } else {
            binding.btnAddFriend.text = appString(R.string.ui_takip_et)
            binding.btnAddFriend.setOnClickListener { followTargetUser(targetUid) }
        }
    }

    /**
     * Takibi bırakmadan önce sorar.
     *
     * Buton aynı yerde, aynı büyüklükte ve az önce takip etmek için kullanılmıştı; onay
     * sorulmasaydı yanlışlıkla bırakmak çok kolay olurdu. Geri alınabilir bir işlem ama
     * hedef kitle çocuk ve "arkadaşımı kaybettim" hissi ucuz değil.
     */
    private fun confirmUnfollow(targetUid: String) {
        val targetName = binding.tvTopLeftName.text.toString()
        AlertDialog.Builder(requireContext())
            .setMessage(appString(R.string.ui_x_adli_kullaniciyi_takip_etmeyi_birakmak, targetName))
            .setNegativeButton(appString(R.string.ui_takibi_birak)) { dialog, _ ->
                dialog.dismiss()
                unfollowTargetUser(targetUid)
            }
            .setPositiveButton(appString(R.string.ui_iptal_2)) { dialog, _ -> dialog.dismiss() }
            .show()
    }

    /**
     * Takibi bırakır: iki takip kaydını da siler.
     *
     * Sunucuda yapılacak bir şey YOK. firestore.rules zaten kendi takip satırını silmeye
     * izin veriyor ve onFollowerDeleted / onFollowingDeleted trigger'ları sayaçları
     * düşürüyor — ikisi de hesap silme akışı için zaten yazılmıştı.
     */
    private fun unfollowTargetUser(targetUid: String) {
        val myUid = auth.currentUser?.uid ?: return

        val batch = firestore.batch()
        batch.delete(
            firestore.collection("users").document(targetUid)
                .collection("followers").document(myUid)
        )
        batch.delete(
            firestore.collection("users").document(myUid)
                .collection("following").document(targetUid)
        )

        binding.btnAddFriend.isEnabled = false
        batch.commit()
            .addOnSuccessListener {
                // Ölçüm isAdded kontrolünden ÖNCE: ekran kapanmış olsa bile takip bırakıldı.
                AnalyticsLogger.logFriendRemoved()
                if (!isAdded) return@addOnSuccessListener
                applyFollowButtonState(targetUid, following = false)
                nudgeFollowersCount(-1)
                Toast.makeText(requireContext(), appString(R.string.ui_takip_birakildi), Toast.LENGTH_SHORT).show()
            }
            .addOnFailureListener { e ->
                if (!isAdded) return@addOnFailureListener
                binding.btnAddFriend.isEnabled = true
                Toast.makeText(requireContext(), appString(R.string.ui_hata_x, e.localizedMessage), Toast.LENGTH_SHORT).show()
            }
    }

    /**
     * Ekrandaki takipçi sayısını hemen düzeltir.
     *
     * Gerçek sayaç sunucudaki takip trigger'larıyla güncelleniyor ve bu birkaç saniye
     * sürebiliyor. O aralıkta kullanıcı bastığı butonun karşılığını göremezse işlem
     * olmamış gibi görünür.
     */
    private fun nudgeFollowersCount(delta: Int) {
        val shown = binding.tvFollowersCount.text.toString().toIntOrNull() ?: return
        binding.tvFollowersCount.text = (shown + delta).coerceAtLeast(0).toString()
    }

    /** Başkasını takip etme işlemi */
    private fun followTargetUser(targetUid: String) {
        val myUid = auth.currentUser?.uid ?: return
        val myUserId = authManager.getCurrentUserId()
        val myName = authManager.getCurrentUserName()

        val batch = firestore.batch()
        val followerRef = firestore.collection("users").document(targetUid)
            .collection("followers").document(myUid)
        val followingRef = firestore.collection("users").document(myUid)
            .collection("following").document(targetUid)

        // Hedefin adını ve userId'sini zaten doc'tan biliriz (tvTopLeftName / tvUsernameAndDate)
        val targetName = binding.tvTopLeftName.text.toString()
        val targetUserIdRaw = binding.tvUsernameAndDate.text.toString()
            .removePrefix("@").substringBefore(" •")

        // Sayaçlar sunucudaki takip trigger'ları tarafından güncelleniyor; istemci artık
        // followersCount / followingCount yazmıyor.
        batch.set(followerRef, mapOf(
            "userId" to myUserId,
            "name" to myName,
            "followedAt" to com.google.firebase.Timestamp.now()
        ))
        batch.set(followingRef, mapOf(
            "userId" to targetUserIdRaw,
            "name" to targetName,
            "followedAt" to com.google.firebase.Timestamp.now()
        ))

        binding.btnAddFriend.isEnabled = false
        batch.commit()
            .addOnSuccessListener {
                // Ölçüm isAdded kontrolünden ÖNCE: ekran kapanmış olsa bile takip gerçekleşti.
                AnalyticsLogger.logFriendAddedFromProfile()
                if (!isAdded) return@addOnSuccessListener
                applyFollowButtonState(targetUid, following = true)
                nudgeFollowersCount(+1)
                Toast.makeText(requireContext(), appString(R.string.ui_takip_edildi), Toast.LENGTH_SHORT).show()
            }
            .addOnFailureListener { e ->
                if (!isAdded) return@addOnFailureListener
                binding.btnAddFriend.isEnabled = true
                Toast.makeText(requireContext(), appString(R.string.ui_hata_x, e.localizedMessage), Toast.LENGTH_SHORT).show()
            }
    }

    /**
     * Bakan kişi bu öğrencinin kurs öğretmeniyse üst çubuktaki ilerleme düğmesini açar.
     *
     * Karar öğrencinin `users` dokümanındaki `classTeacherUids`'ten (yalnızca sunucu yazıyor);
     * aynı liste kurallarda raporun okunmasına izin veren tek şey (`isTeacherOfStudent`).
     * `users` dokümanını yalnızca onaylı öğretmen okuyabildiği için öğrencide okuma hiç
     * denenmiyor — reddedilecek bir okuma için ağa gitmeye gerek yok.
     */
    private fun showStudentProgressButtonIfMyStudent(studentUid: String) {
        val myUid = auth.currentUser?.uid ?: return
        if ((activity as? MainActivity)?.isApprovedTeacher() != true) return
        firestore.collection("users").document(studentUid).get()
            .addOnSuccessListener { doc ->
                if (_binding == null || !isAdded) return@addOnSuccessListener
                @Suppress("UNCHECKED_CAST")
                val teachers = doc.get("classTeacherUids") as? List<String> ?: return@addOnSuccessListener
                if (myUid !in teachers) return@addOnSuccessListener
                binding.btnStudentProgress.visibility = View.VISIBLE
                binding.btnStudentProgress.setOnClickListener {
                    val name = binding.tvOtherUserProfileName.text?.toString().orEmpty()
                        .ifBlank { doc.getString("name").orEmpty() }
                    requireActivity().supportFragmentManager.beginTransaction()
                        .setCustomAnimations(R.anim.slide_in_right, R.anim.slide_out_left, R.anim.slide_in_left, R.anim.slide_out_right)
                        .replace(R.id.fragmentContainerID, ProgressHubFragment.newForStudent(studentUid, name))
                        .addToBackStack(null)
                        .commit()
                }
            }
            .addOnFailureListener { e -> Log.w("ProfileFragment", "öğrenci dokümanı okunamadı", e) }
    }

    private fun openFollowScreen(startTab: Int) {
        requireActivity().supportFragmentManager.beginTransaction()
            .setCustomAnimations(
                R.anim.slide_in_right,
                R.anim.slide_out_left,
                R.anim.slide_in_left,
                R.anim.slide_out_right
            )
            .replace(R.id.fragmentContainerID, FollowersFollowingFragment.newInstance(startTab))
            .addToBackStack(null)
            .commit()
    }

    private fun badgeProgressDoc(uid: String) = firestore.collection("users")
        .document(uid)
        .collection(badgeProgressCollection)
        .document(badgeProgressStateDoc)

    /**
     * Profildeki "Kullanıcı Abaküsü" kartına [uid]'nin seçtiği boncuğu (kendi rengiyle) koyar —
     * [AbacusCustomizationSnapshot.previewBeadType] henüz seçilmediyse (eski/yeni kullanıcı),
     * kullanılan tiplerden rastgele biri gösterilir. Tıklanınca gerçek boyutlu, sürüklenebilir bir
     * panel açılır — kendi profilimizde [showOwnAbacusPanel] (+ boncuk seçici), başkasının
     * profilinde [showOtherUserAbacusPanel] (ikisi de sürüklenebilir; sadece boncuk skin verisinin
     * kaynağı farklı).
     */
    /**
     * [loadAbacusPreview]'de yüklenen, [setupPreviewBeadSelector]'da kullanıcı her seçim
     * değiştirdiğinde güncellenen "şu anki" önizleme boncuğu. Tıklama dinleyicisi bunu her
     * tıklamada okuyarak paneli açar — sabit bir `val` yerine bu alan kullanılmasının sebebi:
     * panel açıp seçim değiştirip kapatınca, ProfileFragment'ten hiç çıkmadan tekrar panel
     * açıldığında da GÜNCEL değeri görmek (eskiden ilk yüklemede yakalanan eski değer kalıyordu).
     */
    private var currentPreviewBeadType: AbacusPreferences.BeadType? = null

    private fun loadAbacusPreview(uid: String) {
        AbacusCustomizationFirestore.loadCustomization(uid, onResult = { snapshot ->
            if (!isAdded) return@loadCustomization
            val usedTypes = (snapshot.slots.values + snapshot.beadType).toList()
            val previewType = snapshot.previewBeadType ?: usedTypes.random()
            currentPreviewBeadType = previewType
            binding.abacusPreviewCardImage.setImageDrawable(
                AbacusBeadRenderer.buildBeadForType(requireContext(), previewType, false, snapshot.colorsFor(previewType, false))
            )

            binding.abacusPreviewCard.isClickable = true
            binding.abacusPreviewCard.setOnClickListener {
                if (isOtherUser) showOtherUserAbacusPanel(snapshot) else showOwnAbacusPanel(uid, currentPreviewBeadType ?: previewType)
            }
        })
    }

    /**
     * Gerçek boyutlu, sürüklenebilir abaküs paneli (kendi profilimiz) — [AbacusCustomizationFragment]'in
     * önizlemesiyle (inflatePreviewAbacus) aynı mekanizma: [layout_customization_preview] + [AbacusBeadController],
     * boncuk skin'i cihazın LOKAL [AbacusPreferences]'ından okunur (varsayılan davranış).
     * Boncuk çizimleri (ANIMAL, BOWLING, BALL gibi bazı tipler) pahalı piksel-bazlı bitmap işlemi
     * gerektirebildiğinden, panel her açıldığında önce arka planda ısıtılır (bkz.
     * [AbacusBeadRenderer.prewarmAllSlotDrawables]) — aksi halde ana thread donabilir.
     * Altında ayrıca [setupPreviewBeadSelector] ile profil kartındaki boncuğu seçme UI'ı kurulur.
     */
    private fun showOwnAbacusPanel(uid: String, initialPreviewType: AbacusPreferences.BeadType) {
        val ctx = requireContext()
        val dialog = openAbacusPanelDialog(ctx)
        val preview = inflateAbacusPanelPreview(ctx, dialog)
        preview.findViewById<View>(R.id.abacusContainer)?.background = AbacusFrameRenderer.buildFrameDrawable(ctx)

        val controller = AbacusBeadController(ctx, preview, 300L)
        controller.setup()
        preview.post { controller.computeMovementDistancesFromLayout(ratio = 1.0f, force = true) }

        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.Default) {
                AbacusBeadRenderer.prewarmAllSlotDrawables(ctx.applicationContext)
            }
            if (isAdded && dialog.isShowing) controller.refreshAll()
        }

        dialog.findViewById<View>(R.id.previewBeadSelectorRow).visibility = View.VISIBLE
        setupPreviewBeadSelector(dialog, uid, initialPreviewType)

        dialog.show()
    }

    /**
     * Panelin altındaki < [previewBeadCard] > seçicisi: kullanıcının SAHİP OLDUĞU (satın aldığı +
     * her zaman ücretsiz SOROBAN) boncuk tipleri arasında gezinip profil kartında ([abacusPreviewCardImage])
     * gösterilecek boncuğu seçmesini sağlar. Renkler her zaman cihazın güncel lokal tercihinden
     * okunur (sahip olunan ama hiç slota takılmamış bir tip için Firestore'da renk kaydı olmayabilir).
     * Seçim, aralıksız ok tıklamalarında Firestore'u yormamak için debounce'lu kaydedilir
     * ([AbacusCustomizationFirestore.setPreviewBeadType]).
     */
    private fun setupPreviewBeadSelector(dialog: Dialog, uid: String, initialType: AbacusPreferences.BeadType) {
        val ctx = requireContext()
        val cardImage = dialog.findViewById<ImageView>(R.id.previewBeadCardImage)
        val prevBtn = dialog.findViewById<View>(R.id.previewBeadPrev)
        val nextBtn = dialog.findViewById<View>(R.id.previewBeadNext)

        // Sahip olunan tipler listesi ağdan gelene kadar (ve o gelince de en doğrusu) kartta
        // her zaman profildeki abacusPreviewCardImage'te gösterilen boncuk olsun — hiçbir
        // durumda ara/varsayılan bir tip (ör. soroban) yanıp sönmesin.
        cardImage.setImageDrawable(AbacusBeadRenderer.buildBeadForType(ctx, initialType, false))

        BeadPurchaseFirestore.loadOwnedBeads(uid, onResult = { owned ->
            if (!isAdded || !dialog.isShowing) return@loadOwnedBeads
            val ownedTypes = AbacusPreferences.BeadType.values().filter { type ->
                type == AbacusPreferences.BeadType.SOROBAN || (owned[type.name]?.count ?: 0) > 0
            }.toMutableList()
            // initialType her zaman listede olmalı — aksi halde indexOf altta -1 döner ve
            // seçici "0. sıra" (=SOROBAN) ile başlamış gibi davranır, halbuki kartta hâlâ
            // initialType görünüyor olurdu; bu tutarsızlığı önlüyoruz.
            if (!ownedTypes.contains(initialType)) ownedTypes.add(0, initialType)

            var index = ownedTypes.indexOf(initialType)

            fun display(type: AbacusPreferences.BeadType) {
                cardImage.setImageDrawable(AbacusBeadRenderer.buildBeadForType(ctx, type, false))
            }
            display(ownedTypes[index])

            fun select(newIndex: Int) {
                index = newIndex
                val type = ownedTypes[index]
                display(type)
                currentPreviewBeadType = type
                binding.abacusPreviewCardImage.setImageDrawable(AbacusBeadRenderer.buildBeadForType(ctx, type, false))
                schedulePreviewBeadTypeSync(uid, type)
            }

            fun goPrev() {
                if (ownedTypes.size == 1) {
                    Toast.makeText(ctx, appString(R.string.ui_sadece_1_adet_boncugun_var), Toast.LENGTH_SHORT).show()
                    return
                }
                select((index - 1 + ownedTypes.size) % ownedTypes.size)
            }
            fun goNext() {
                if (ownedTypes.size == 1) {
                    Toast.makeText(ctx, appString(R.string.ui_sadece_1_adet_boncugun_var), Toast.LENGTH_SHORT).show()
                    return
                }
                select((index + 1) % ownedTypes.size)
            }

            prevBtn.setOnClickListener { goPrev() }
            nextBtn.setOnClickListener { goNext() }
        })
    }

    private var previewBeadSyncJob: Job? = null

    private fun schedulePreviewBeadTypeSync(uid: String, type: AbacusPreferences.BeadType) {
        previewBeadSyncJob?.cancel()
        previewBeadSyncJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(500)
            AbacusCustomizationFirestore.setPreviewBeadType(uid, type)
        }
    }

    /**
     * Aynı sürüklenebilir panel, ama başka bir kullanıcının profili için: boncuk skin'i cihazın lokal
     * verisinden değil, [snapshot]'tan (o kullanıcının Firestore'a kayıtlı özelleştirmesi) okunur.
     * [AbacusBeadController] normalde her zaman lokal [AbacusPreferences]'ı okuduğundan, burada
     * `beadDrawableProvider` ile skin kaynağı override ediliyor — sürükleme/animasyon davranışı
     * (kontrolcünün geri kalanı) değişmiyor, sadece "hangi görsel çizilecek" [snapshot]'tan geliyor.
     * Sürükleme hiçbir yere kaydedilmez, sadece bu oturumda görsel/geçici.
     */
    private fun showOtherUserAbacusPanel(snapshot: AbacusCustomizationSnapshot) {
        val ctx = requireContext()
        val dialog = openAbacusPanelDialog(ctx)
        // Boncuk seçici sadece kendi profilimizde (bkz. showOwnAbacusPanel) — burada XML
        // varsayılanına güvenmek yerine açıkça gizliyoruz, ileride yanlışlıkla tekrar
        // görünür kalmasın diye.
        dialog.findViewById<View>(R.id.previewBeadSelectorRow).visibility = View.GONE
        val preview = inflateAbacusPanelPreview(ctx, dialog)
        preview.findViewById<View>(R.id.abacusContainer)?.background =
            AbacusFrameRenderer.buildFrameDrawable(ctx, snapshot.frameType, snapshot.frameColorArray())

        val controller = AbacusBeadController(ctx, preview, 300L) { rod, isTop, beadIndex, isSelected ->
            val type = snapshot.beadTypeForSlot(rod, isTop, beadIndex)
            AbacusBeadRenderer.buildBeadForType(ctx, type, isSelected, snapshot.colorsFor(type, isSelected))
        }
        controller.setup()
        preview.post { controller.computeMovementDistancesFromLayout(ratio = 1.0f, force = true) }

        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.Default) {
                val usedTypes = (snapshot.slots.values + snapshot.beadType).toSet()
                for (type in usedTypes) {
                    AbacusBeadRenderer.buildBeadForType(ctx.applicationContext, type, false, snapshot.colorsFor(type, false))
                    AbacusBeadRenderer.buildBeadForType(ctx.applicationContext, type, true, snapshot.colorsFor(type, true))
                }
            }
            if (isAdded && dialog.isShowing) controller.refreshAll()
        }

        dialog.show()
    }

    /** Ortak panel Dialog kurulumu: [panel_profile_abacus], X kapatma, %92 genişlik. */
    private fun openAbacusPanelDialog(ctx: android.content.Context): Dialog {
        val dialog = Dialog(ctx)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.panel_profile_abacus)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val width = (ctx.resources.displayMetrics.widthPixels * 0.92f).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.setCanceledOnTouchOutside(true)
        dialog.findViewById<View>(R.id.profileAbacusPanelClose).setOnClickListener { dialog.dismiss() }
        return dialog
    }

    /** [layout_customization_preview]'i panelin konteynerine inflate eder. */
    private fun inflateAbacusPanelPreview(ctx: android.content.Context, dialog: Dialog): View {
        val container = dialog.findViewById<ViewGroup>(R.id.profileAbacusPanelContainer)
        val preview = LayoutInflater.from(ctx).inflate(R.layout.layout_customization_preview, container, false)
        container.addView(preview)
        return preview
    }

    private fun loadBadgeProgressFromFirestore(uid: String) {
        binding.profileBadgesCard.visibility = View.GONE
        val defaults = mapOf(
            "userDartProgress" to 0L,
            "userKarateProgress" to 0L,
            "userGolfProgress" to 0L,
            "userBowlingProgress" to 0L,
            "userFishingProgress" to 0L,
            "userFishingStreak" to 0L,
            "userFishingStreakPeriodKey" to "",
            "userRocketProgress" to 0L,
            "userRocketDailyLessons" to 0L,
            "userRocketDailyDayId" to "",
        )
        badgeProgressDoc(uid).get()
            .addOnSuccessListener { badgeDoc ->
                if (!isAdded) return@addOnSuccessListener
                // Eksik alanları sadece kendi profilimizde yazıyoruz.
                // Başkasının profilinde yazma yetkimiz yok.
                if (!isOtherUser) {
                    val missing = defaults.filterKeys { key -> !badgeDoc.contains(key) }
                    if (missing.isNotEmpty()) {
                        badgeProgressDoc(uid).set(missing, SetOptions.merge())
                    }
                }
                showBadgeProgress(
                    BadgeProgressFirestore.userBadgeProgressFromStateSnapshot(badgeDoc),
                    shareWithRepo = true,
                )
                bindRandomProfileBadges()
                binding.profileBadgesCard.visibility = View.VISIBLE
                if (!isOtherUser) {
                    (activity as? MainActivity)?.requestSeasonLeaderboardRewardGateIfPending()
                }
            }
            .addOnFailureListener {
                if (!isAdded) return@addOnFailureListener
                showBadgeProgress(UserBadgeProgress(), shareWithRepo = false)
                bindRandomProfileBadges()
                binding.profileBadgesCard.visibility = View.VISIBLE
            }
    }
    
    private fun updateTotalTimeDisplay(totalSeconds: Long) {
        val days = totalSeconds / 86400
        val hours = (totalSeconds % 86400) / 3600
        val minutes = (totalSeconds % 3600) / 60
        
        val timeText = when {
            days > 0 -> appString(R.string.ui_x_gun_x_saat_x_dakika, days, hours, minutes)
            hours > 0 -> appString(R.string.ui_x_saat_x_dakika, hours, minutes)
            else -> appPlural(R.plurals.ui_x_dakika, minutes, minutes)
        }
        binding.tvTotalTime.text = timeText
    }

    private fun getBadgeLevel(kind: BadgeKind): Int {
        val progress = shownBadgeProgress
        val raw = when (kind) {
            BadgeKind.DART -> progress.userDartProgress
            BadgeKind.FISHING -> progress.userFishingProgress
            BadgeKind.GOLF -> progress.userGolfProgress
            BadgeKind.TORNADO -> progress.userTornadoProgress
            BadgeKind.VOLCANO -> progress.userVolcanoProgress
            BadgeKind.DINO -> progress.userDinoProgress
            BadgeKind.CROCODILE -> progress.userCrocodileProgress
            BadgeKind.GOAT -> progress.userGoatProgress
            BadgeKind.EAGLE -> progress.userEagleProgress
            BadgeKind.FLY -> progress.userFlyProgress
            BadgeKind.TURTLE -> progress.userTurtleProgress
            BadgeKind.ROCKET -> progress.userRocketProgress
            BadgeKind.BOWLING -> progress.userBowlingProgress
            else -> 0
        }
        // Eşikler tek kaynaktan: [BadgeProgressEngine.levelSpec]. Burası eskiden kendi
        // kopyasını tutuyordu ve roket rozetinde rozet ızgarasından FARKLI bir tablo
        // kullanıyordu. Kademesi olmayan rozetlerde (kupa, madalya, siyah kuşak) null gelir.
        val spec = BadgeProgressEngine.levelSpec(kind) ?: return 0
        val (levels, step) = spec
        val rawCapped = raw.coerceAtLeast(0)
        val first = levels.first()
        if (rawCapped < first) return 0
        val last = levels.last()
        if (rawCapped <= last) {
            return levels.count { it <= rawCapped }
        }
        val extra = (rawCapped - last) / step
        return levels.size + extra
    }

    private fun getBadgeSortingWeight(kind: BadgeKind): Double {
        val progress = shownBadgeProgress
        val raw = when (kind) {
            BadgeKind.DART -> progress.userDartProgress
            BadgeKind.FISHING -> progress.userFishingProgress
            BadgeKind.GOLF -> progress.userGolfProgress
            BadgeKind.TORNADO -> progress.userTornadoProgress
            BadgeKind.VOLCANO -> progress.userVolcanoProgress
            BadgeKind.DINO -> progress.userDinoProgress
            BadgeKind.CROCODILE -> progress.userCrocodileProgress
            BadgeKind.GOAT -> progress.userGoatProgress
            BadgeKind.EAGLE -> progress.userEagleProgress
            BadgeKind.FLY -> progress.userFlyProgress
            BadgeKind.TURTLE -> progress.userTurtleProgress
            BadgeKind.ROCKET -> progress.userRocketProgress
            BadgeKind.BOWLING -> progress.userBowlingProgress
            else -> 0
        }
        // Eşikler tek kaynaktan: [BadgeProgressEngine.levelSpec]. Burası eskiden kendi
        // kopyasını tutuyordu ve roket rozetinde rozet ızgarasından FARKLI bir tablo
        // kullanıyordu. Kademesi olmayan rozetlerde (kupa, madalya, siyah kuşak) null gelir.
        val spec = BadgeProgressEngine.levelSpec(kind) ?: return 0.0
        val (levels, step) = spec
        val rawCapped = raw.coerceAtLeast(0)
        val first = levels.first()
        if (rawCapped < first) return 0.0
        val last = levels.last()
        if (rawCapped <= last) {
            return levels.count { it <= rawCapped }.toDouble()
        }
        // 5. seviyeden sonra: (Mevcut İlerleme - Son Eleman) / levelUp
        val extra = (rawCapped - last).toDouble() / step.toDouble()
        return levels.size.toDouble() + extra
    }

    private fun bindRandomProfileBadges() {
        val slots = listOf(
            ProfileBadgeSlot(binding.badgeItemDart, binding.badgeDartBase, binding.badgeDartTop, binding.badgeDartValue),
            ProfileBadgeSlot(binding.badgeItemRocket, binding.badgeRocketBase, binding.badgeRocketTop, binding.badgeRocketValue),
            ProfileBadgeSlot(binding.badgeItemBowling, binding.badgeBowlingBase, binding.badgeBowlingTop, binding.badgeBowlingValue),
            ProfileBadgeSlot(binding.badgeItemGolf, binding.badgeGolfBase, binding.badgeGolfTop, binding.badgeGolfValue),
        )

        val badgesByType = shownBadgeStates.associateBy { it.kind }

        // İlk grup (sabit öncelikli): GOLD, SILVER, BRONZE, CUP, KARATE
        val firstGroupOrder = listOf(
            BadgeKind.GOLD,
            BadgeKind.SILVER,
            BadgeKind.BRONZE,
            BadgeKind.CUP,
            BadgeKind.KARATE
        )
        val firstGroupPart = firstGroupOrder.mapNotNull { type ->
            badgesByType[type]?.takeIf { it.unlocked }
        }

        // İkinci grup (seviyeye göre azalan sıralı): DINO, CROCODILE, GOAT, EAGLE, FLY, TORNADO, VOLCANO, BOWLING, DART, FISHING, GOLF, ROCKET
        val secondGroupDefaultOrder = listOf(
            BadgeKind.DINO,
            BadgeKind.CROCODILE,
            BadgeKind.GOAT,
            BadgeKind.EAGLE,
            BadgeKind.FLY,
            BadgeKind.TORNADO,
            BadgeKind.VOLCANO,
            BadgeKind.BOWLING,
            BadgeKind.DART,
            BadgeKind.FISHING,
            BadgeKind.GOLF,
            BadgeKind.ROCKET
        )
        val secondGroupPart = secondGroupDefaultOrder.mapNotNull { type ->
            badgesByType[type]?.takeIf { it.unlocked }
        }.sortedWith(
            compareByDescending<BadgeState> { getBadgeSortingWeight(it.kind) }
                .thenBy { secondGroupDefaultOrder.indexOf(it.kind) }
        )

        val orderedUnlocked = firstGroupPart + secondGroupPart

        val orderedLocked = lockedPriorityOrder.mapNotNull { type ->
            badgesByType[type]?.takeIf { !it.unlocked }
        }
        val pickedBadges = (orderedUnlocked + orderedLocked).take(slots.size)

        // Önce tüm slotları kapat; sonra soldan sağa 4 slotu sıralı doldur.
        slots.forEach { slot ->
            slot.container.visibility = View.GONE
        }

        pickedBadges.zip(slots).forEach { (badge, slot) ->
            slot.container.visibility = View.VISIBLE
            val config = getProfileBadgeRenderConfig(badge.kind)
            bindSingleProfileBadge(
                container = slot.container,
                base = slot.base,
                top = slot.top,
                valueText = slot.valueText,
                state = badge,
                baseAsset = config.baseAsset,
                topAsset = config.topAsset,
                topHoldFrame = config.topHoldFrame,
                topScale = config.topScale,
                topBackgroundRes = config.topBackgroundRes,
            )
        }
    }

    private fun getProfileBadgeRenderConfig(type: BadgeKind): ProfileBadgeRenderConfig {
        return when (type) {
            BadgeKind.CUP -> ProfileBadgeRenderConfig(
                baseAsset = null,
                topAsset = "cup_google_anim.json",
                topHoldFrame = 0f,
                topScale = 1f,
                topBackgroundRes = null,
            )

            BadgeKind.KARATE -> ProfileBadgeRenderConfig(
                baseAsset = null,
                topAsset = "karate_anim.json",
                topHoldFrame = 0f,
                topScale = 1f,
                topBackgroundRes = null,
            )

            BadgeKind.GOLD -> ProfileBadgeRenderConfig(
                baseAsset = null,
                topAsset = "gold_medal_anim.json",
                topHoldFrame = 0f,
                topScale = 1f,
                topBackgroundRes = null,
            )

            BadgeKind.SILVER -> ProfileBadgeRenderConfig(
                baseAsset = null,
                topAsset = "silver_medal_anim.json.json",
                topHoldFrame = 0f,
                topScale = 1f,
                topBackgroundRes = null,
            )

            BadgeKind.BRONZE -> ProfileBadgeRenderConfig(
                baseAsset = null,
                topAsset = "bronze_medal_anim.json.json",
                topHoldFrame = 0f,
                topScale = 1f,
                topBackgroundRes = null,
            )

            BadgeKind.DART -> ProfileBadgeRenderConfig(
                baseAsset = "daily_tasks_complite_badge2.json",
                topAsset = "dart_anim.json",
                topHoldFrame = 60f,
                topScale = 0.65f,
                topBackgroundRes = null,
            )

            BadgeKind.ROCKET -> ProfileBadgeRenderConfig(
                baseAsset = "daily_tasks_complite_badge2.json",
                topAsset = "rocket_badge_anim2.json",
                topHoldFrame = 60f,
                topScale = 1f,
                topBackgroundRes = null,
            )

            BadgeKind.BOWLING -> ProfileBadgeRenderConfig(
                baseAsset = "daily_tasks_complite_badge2.json",
                topAsset = "bowling_anim.json",
                topHoldFrame = 47f,
                topScale = 0.68f,
                topBackgroundRes = R.drawable.bg_badge_circle_frame,
            )

            BadgeKind.FISHING -> ProfileBadgeRenderConfig(
                baseAsset = "daily_tasks_complite_badge2.json",
                topAsset = "fishing_pole_anim.json",
                topHoldFrame = 24f,
                topScale = 0.65f,
                topBackgroundRes = null,
            )

            BadgeKind.GOLF -> ProfileBadgeRenderConfig(
                baseAsset = "daily_tasks_complite_badge2.json",
                topAsset = "golf_anim.json",
                topHoldFrame = 30f,
                topScale = 0.60f,
                topBackgroundRes = null,
            )

            BadgeKind.TORNADO -> ProfileBadgeRenderConfig(
                baseAsset = "daily_tasks_complite_badge2.json",
                topAsset = "tornado_anim.json",
                topHoldFrame = 9999f,
                topScale = 0.65f,
                topBackgroundRes = R.drawable.bg_badge_circle_frame,
            )

            BadgeKind.VOLCANO -> ProfileBadgeRenderConfig(
                baseAsset = "daily_tasks_complite_badge2.json",
                topAsset = "volcano_anim.json",
                topHoldFrame = 9999f,
                topScale = 0.65f,
                topBackgroundRes = R.drawable.bg_badge_circle_frame,
            )
            
            BadgeKind.DINO -> ProfileBadgeRenderConfig(
                baseAsset = "daily_tasks_complite_badge2.json",
                topAsset = "dinosaur_anim.json",
                topHoldFrame = 9999f,
                topScale = 0.5f,
                topBackgroundRes = R.drawable.bg_badge_circle_frame,
            )
            BadgeKind.CROCODILE -> ProfileBadgeRenderConfig(
                baseAsset = "daily_tasks_complite_badge2.json",
                topAsset = "crocodile_anim.json",
                topHoldFrame = 9999f,
                topScale = 0.50f,
                topBackgroundRes = R.drawable.bg_badge_circle_frame,
            )
            BadgeKind.GOAT -> ProfileBadgeRenderConfig(
                baseAsset = "daily_tasks_complite_badge2.json",
                topAsset = "goat_anim.json",
                topHoldFrame = 9999f,
                topScale = 0.50f,
                topBackgroundRes = R.drawable.bg_badge_circle_frame,
            )
            BadgeKind.EAGLE -> ProfileBadgeRenderConfig(
                baseAsset = "daily_tasks_complite_badge2.json",
                topAsset = "eagle_anim.json",
                topHoldFrame = 9999f,
                topScale = 0.50f,
                topBackgroundRes = R.drawable.bg_badge_circle_frame,
            )
            BadgeKind.FLY -> ProfileBadgeRenderConfig(
                baseAsset = "daily_tasks_complite_badge2.json",
                topAsset = "fly_anim.json",
                topHoldFrame = 9999f,
                topScale = 0.50f,
                topBackgroundRes = R.drawable.bg_badge_circle_frame,
            )
            BadgeKind.TURTLE -> ProfileBadgeRenderConfig(
                baseAsset = "daily_tasks_complite_badge2.json",
                topAsset = "turtle_anim.json",
                topHoldFrame = 9999f,
                topScale = 0.50f,
                topBackgroundRes = R.drawable.bg_badge_circle_frame,
            )
        }
    }

    private fun bindSingleProfileBadge(
        container: View,
        base: LottieAnimationView,
        top: LottieAnimationView,
        valueText: TextView,
        state: BadgeState,
        baseAsset: String?,
        topAsset: String,
        topHoldFrame: Float,
        topScale: Float,
        topBackgroundRes: Int?,
    ) {
        if (baseAsset == null) {
            base.cancelAnimation()
            base.visibility = View.INVISIBLE
        } else {
            base.visibility = View.VISIBLE
            base.setAnimation(baseAsset)
            base.repeatCount = 0
            base.speed = 1f
            base.addLottieOnCompositionLoadedListener {
                base.progress = 1f
                base.pauseAnimation()
            }
        }

        top.setAnimation(topAsset)
        top.repeatCount = 0
        top.speed = 1f
        top.scaleX = topScale
        top.scaleY = topScale
        top.translationY = -1f * resources.displayMetrics.density
        if (topBackgroundRes != null) {
            top.setBackgroundResource(topBackgroundRes)
        } else {
            top.background = null
        }
        top.addLottieOnCompositionLoadedListener { composition ->
            val progress = frameToProgress(topHoldFrame, composition.startFrame, composition.endFrame)
            top.progress = progress
            top.pauseAnimation()
        }

        if (state.unlocked) {
            container.alpha = 1f
            clearLottieFlatGrayFilter(base)
            clearLottieFlatGrayFilter(top)
            applyUnlockedLevelToneToBase(base, state.levelTone)
            (valueText as? BadgeRewardTextView)?.setStrokeColorInt(unlockedValueStrokeColor)
            valueText.setTextColor(Color.WHITE)
            if (state.showValue) {
                valueText.visibility = View.VISIBLE
                valueText.text = (state.value ?: 0).toString()
            } else {
                valueText.visibility = View.GONE
            }
        } else {
            container.alpha = 1f
            if (base.visibility == View.VISIBLE) {
                // Çift katmanlı rozetlerde base koyu, top açık gri.
                applyLottieFlatGrayFilter(base, lockedBaseColor)
                applyLottieFlatGrayFilter(top, lockedTopColor)
            } else {
                applyLottieFlatGrayFilter(top, lockedTopColor)
            }
            if (state.showValue) {
                valueText.visibility = View.VISIBLE
                valueText.text = (state.value ?: 0).toString()
                (valueText as? BadgeRewardTextView)?.setStrokeColorInt(lockedTopColor)
                valueText.setTextColor(lockedBaseColor)
            } else {
                valueText.visibility = View.GONE
            }
        }
    }

    private fun applyUnlockedLevelToneToBase(base: LottieAnimationView, tone: BadgeLevelTone?) {
        if (base.visibility != View.VISIBLE) return
        when (tone) {
            BadgeLevelTone.BRONZE -> applyLottieToneFilter(base, bronzeToneColor)
            BadgeLevelTone.SILVER -> applyLottieToneFilter(base, silverToneColor)
            BadgeLevelTone.RED -> applyLottieToneFilter(base, redToneColor)
            BadgeLevelTone.PURPLE -> applyLottieToneFilterStrong(base, purpleToneColor)
            BadgeLevelTone.ORIGINAL, null -> clearLottieFlatGrayFilter(base)
        }
    }

    private fun applyLottieToneFilter(view: LottieAnimationView, color: Int) {
        view.addValueCallback(
            KeyPath("**"),
            LottieProperty.COLOR_FILTER,
            LottieValueCallback<ColorFilter>(PorterDuffColorFilter(color, PorterDuff.Mode.MULTIPLY)),
        )
        view.invalidate()
    }

    private fun applyLottieToneFilterStrong(view: LottieAnimationView, color: Int) {
        view.addValueCallback(
            KeyPath("**"),
            LottieProperty.COLOR_FILTER,
            LottieValueCallback<ColorFilter>(PorterDuffColorFilter(color, PorterDuff.Mode.OVERLAY)),
        )
        view.invalidate()
    }

    private fun applyLottieFlatGrayFilter(view: LottieAnimationView, color: Int) {
        view.addValueCallback(
            KeyPath("**"),
            LottieProperty.COLOR_FILTER,
            LottieValueCallback<ColorFilter>(PorterDuffColorFilter(color, PorterDuff.Mode.SRC_ATOP)),
        )
        view.invalidate()
    }

    private fun clearLottieFlatGrayFilter(view: LottieAnimationView) {
        view.clearValueCallback(
            KeyPath("**"),
            LottieProperty.COLOR_FILTER,
        )
        view.invalidate()
    }

    private fun frameToProgress(frame: Float, startFrame: Float, endFrame: Float): Float {
        if (endFrame <= startFrame) return 0f
        return ((frame - startFrame) / (endFrame - startFrame)).coerceIn(0f, 1f)
    }

    private fun setupClickListeners() {
        if (isOtherUser) {
            // Bu fonksiyon onViewCreated'dan bir kez çağrılıyor, yani görüntüleme başına tek olay.
            // `screen_view` kendi profili ile başkasınınkini ayırt edemiyor; ikisi de ProfileFragment.
            AnalyticsLogger.logOtherProfileViewed()

            // --- Başkasının profili ---
            // Ayarlar gizli
            binding.btnAccountSettings.visibility = View.GONE
            // Ad ve ayarların sabit paneli yalnızca kendi profilimizde; burada geri düğmeli
            // otherUserProfileTopBar onun yerini alıyor.
            binding.profileTopPanel.visibility = View.GONE

            // Üst panel: geri butonu + bakılan kullanıcının adı (fragment_followers_following'teki toolbar ile aynı görünüm)
            binding.otherUserProfileTopBar.visibility = View.VISIBLE
            binding.btnOtherUserProfileBack.setOnClickListener {
                requireActivity().onBackPressedDispatcher.onBackPressed()
            }
            targetUid?.let { showStudentProgressButtonIfMyStudent(it) }

            // Avatar tıklanamaz (dinleyici yalnızca kendi profilimizde kuruluyor)
            binding.avatarHeader.isClickable = false

            // Arkadaş Ekle butonu → TAKİP ET. Metin ve tıklama davranışı tek yerden kuruluyor
            // (bkz. applyFollowButtonState); asıl durum loadUserData -> updateFollowButtonState
            // ile geliyor, burası yalnızca ilk render.
            targetUid?.let { applyFollowButtonState(it, following = false) }

            // Takipçi / Takip edilen sayaçlara basmak bu modda bir şey açmayacak
            binding.followingCount.setOnClickListener(null)
            binding.followersCount.setOnClickListener(null)

        } else {
            // --- Kendi profili ---
            binding.btnAccountSettings.visibility = View.VISIBLE

            binding.btnAddFriend.setOnClickListener {
                requireActivity().supportFragmentManager.beginTransaction()
                    .setCustomAnimations(
                        R.anim.slide_in_right,
                        R.anim.slide_out_left,
                        R.anim.slide_in_left,
                        R.anim.slide_out_right
                    )
                    .replace(R.id.fragmentContainerID, AddFriendFragment())
                    .addToBackStack(null)
                    .commit()
            }

            binding.followingCount.setOnClickListener {
                openFollowScreen(FollowersFollowingFragment.TAB_FOLLOWING)
            }

            binding.followersCount.setOnClickListener {
                openFollowScreen(FollowersFollowingFragment.TAB_FOLLOWERS)
            }

            binding.btnAccountSettings.setOnClickListener {
                requireActivity().supportFragmentManager.beginTransaction()
                    .setCustomAnimations(
                        R.anim.slide_in_right,
                        R.anim.slide_out_left,
                        R.anim.slide_in_left,
                        R.anim.slide_out_right,
                    )
                    .replace(R.id.fragmentContainerID, AccountSettingsFragment())
                    .addToBackStack(null)
                    .commit()
            }

            // Avatara ya da etrafındaki renkli alana dokununca avatar düzenleme ekranı.
            binding.avatarHeader.setOnClickListener {
                requireActivity().supportFragmentManager.beginTransaction()
                    .setCustomAnimations(
                        R.anim.slide_in_right,
                        R.anim.slide_out_left,
                        R.anim.slide_in_left,
                        R.anim.slide_out_right,
                    )
                    .replace(R.id.fragmentContainerID, AvatarCustomFragment())
                    .addToBackStack(null)
                    .commit()
            }
        }

        binding.profileBadgesCard.setOnClickListener {
            openBadgeDetailFragment()
        }

        binding.btnProfileBadgesArrow.setOnClickListener {
            openBadgeDetailFragment()
        }
    }

    private fun openBadgeDetailFragment() {
        requireActivity().supportFragmentManager.beginTransaction()
            .setCustomAnimations(
                R.anim.slide_in_right,
                R.anim.slide_out_left,
                R.anim.slide_in_left,
                R.anim.slide_out_right,
            )
            .replace(R.id.fragmentContainerID, BadgeDetailFragment())
            .addToBackStack(null)
            .commit()
    }
    
    private fun verifyEmail() {
        val currentUser = auth.currentUser
        if (currentUser == null) {
            Toast.makeText(context, appString(R.string.ui_kullanici_bulunamadi), Toast.LENGTH_SHORT).show()
            return
        }
        
        // E-posta doğrulama linki gönder
        currentUser.sendEmailVerification()
            .addOnSuccessListener {
                Toast.makeText(context, appString(R.string.ui_dogrulama_e_postasi_gonderildi_e_postanizi), Toast.LENGTH_LONG).show()
                
                // E-posta gönderildikten sonra, kullanıcı bilgilerini periyodik olarak kontrol et
                // (Kullanıcı e-postayı doğruladıktan sonra uygulamaya geri döndüğünde otomatik güncellenir)
                startEmailVerificationCheck()
            }
            .addOnFailureListener { e ->
                Toast.makeText(context, appString(R.string.ui_e_posta_gonderilemedi_x, e.localizedMessage), Toast.LENGTH_SHORT).show()
            }
    }
    
    private fun startEmailVerificationCheck() {
        // Her 3 saniyede bir kullanıcı bilgilerini kontrol et (e-posta doğrulandı mı?)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var checkCount = 0
        val maxChecks = 20 // 20 kez kontrol et (toplam 60 saniye)
        
        val checkRunnable = object : Runnable {
            override fun run() {
                if (checkCount >= maxChecks) {
                    // 60 saniye sonra kontrolü durdur
                    return
                }
                
                val currentUser = auth.currentUser
                if (currentUser != null) {
                    // Kullanıcı bilgilerini yeniden yükle
                    currentUser.reload()
                        .addOnSuccessListener {
                            // E-posta doğrulandı mı kontrol et
                            if (currentUser.isEmailVerified) {
                                // E-posta doğrulanmış - Firestore'u güncelle ve UI'ı yenile
                                firestore.collection("users").document(currentUser.uid)
                                    .update("verified", true)
                                    .addOnSuccessListener {
                                        Toast.makeText(context, appString(R.string.ui_e_posta_basariyla_dogrulandi), Toast.LENGTH_SHORT).show()
                                        loadUserData() // UI'ı yenile
                                    }
                                // Kontrolü durdur
                                return@addOnSuccessListener
                            }
                            
                            // Henüz doğrulanmamış - tekrar kontrol et
                            checkCount++
                            handler.postDelayed(this, 3000) // 3 saniye sonra tekrar kontrol et
                        }
                        .addOnFailureListener {
                            // Hata oluştu - kontrolü durdur
                        }
                }
            }
        }
        
        // İlk kontrolü 3 saniye sonra yap
        handler.postDelayed(checkRunnable, 3000)
    }
    
    private fun showEditProfileDialog() {
        val currentUser = auth.currentUser
        val currentName = currentUser?.displayName ?: ""
        
        val input = android.widget.EditText(requireContext())
        input.setText(currentName)
        input.hint = appString(R.string.ui_kullanici_adi)
        
        AlertDialog.Builder(requireContext())
            .setTitle(appString(R.string.ui_profili_duzenle))
            .setView(input)
            .setPositiveButton(appString(R.string.ui_kaydet)) { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isNotEmpty()) {
                    updateUserName(newName)
                } else {
                    Toast.makeText(context, appString(R.string.ui_kullanici_adi_bos_olamaz), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(appString(R.string.ui_iptal_2), null)
            .show()
    }
    
    private fun updateUserName(newName: String) {
        val currentUser = auth.currentUser
        if (currentUser == null) return
        
        val profileUpdates = com.google.firebase.auth.UserProfileChangeRequest.Builder()
            .setDisplayName(newName)
            .build()
        
        currentUser.updateProfile(profileUpdates)
            .addOnSuccessListener {
                // Kullanıcı adı Firebase Auth'da güncellendi
                
                // Firestore'da da güncelle
                firestore.collection("users").document(currentUser.uid)
                    .update("name", newName)
                    .addOnSuccessListener {
                        Toast.makeText(context, appString(R.string.ui_kullanici_adi_guncellendi), Toast.LENGTH_SHORT).show()
                    }
            }
            .addOnFailureListener { e ->
                Toast.makeText(context, appString(R.string.ui_kullanici_adi_guncellenemedi_x, e.message), Toast.LENGTH_SHORT).show()
            }
    }
    
    private fun showChangePasswordDialog() {
        val input = android.widget.EditText(requireContext())
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        input.hint = appString(R.string.ui_yeni_sifre)
        
        AlertDialog.Builder(requireContext())
            .setTitle(appString(R.string.ui_sifre_degistir))
            .setMessage(appString(R.string.ui_yeni_sifrenizi_girin_en_az_6))
            .setView(input)
            .setPositiveButton(appString(R.string.ui_degistir)) { _, _ ->
                val newPassword = input.text.toString().trim()
                if (newPassword.length >= 6) {
                    changePassword(newPassword)
                } else {
                    Toast.makeText(context, appString(R.string.ui_sifre_en_az_6_karakter_olmali), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(appString(R.string.ui_iptal_2), null)
            .show()
    }
    
    private fun changePassword(newPassword: String) {
        val currentUser = auth.currentUser
        if (currentUser == null) {
            Toast.makeText(context, appString(R.string.ui_kullanici_bulunamadi), Toast.LENGTH_SHORT).show()
            return
        }
        
        // Google Sign-In ile giriş yapıldıysa şifre değiştirilemez
        val providers = currentUser.providerData
        val isGoogleUser = providers.any { it.providerId == "google.com" }
        
        if (isGoogleUser) {
            Toast.makeText(context, appString(R.string.ui_google_hesabi_ile_giris_yaptiniz_sifre), Toast.LENGTH_LONG).show()
            return
        }
        
        currentUser.updatePassword(newPassword)
            .addOnSuccessListener {
                Toast.makeText(context, appString(R.string.ui_sifre_basariyla_degistirildi), Toast.LENGTH_SHORT).show()
            }
            .addOnFailureListener { e ->
                Toast.makeText(context, appString(R.string.ui_sifre_degistirilemedi_x, e.message), Toast.LENGTH_SHORT).show()
            }
    }
    
    private fun showLogoutConfirmation() {
        AlertDialog.Builder(requireContext())
            .setTitle(appString(R.string.ui_cikis_yap))
            .setMessage(appString(R.string.ui_cikis_yapmak_istediginize_emin_misiniz))
            .setPositiveButton(appString(R.string.ui_evet)) { _, _ ->
                logout()
            }
            .setNegativeButton(appString(R.string.ui_hayir), null)
            .show()
    }
    
    private fun logout() {
        // Önce bu cihazdaki FCM token'ını temizle
        MyFirebaseMessagingService.clearCurrentTokenFromFirestore()
        authManager.logout()
        // Çıkış yapıldıktan sonra LoginStartActivity'den (öğrenci/öğretmen seçim ekranı) başlat
        val intent = Intent(requireContext(), LoginStartActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        requireActivity().finish()
    }
    
    private fun showDeleteAccountConfirmation() {
        AlertDialog.Builder(requireContext())
            .setTitle(appString(R.string.ui_hesabi_sil))
            .setMessage(appString(R.string.ui_hesabinizi_silmek_istediginize_emin_misiniz))
            .setPositiveButton(appString(R.string.ui_evet_sil)) { _, _ ->
                deleteAccount()
            }
            .setNegativeButton(appString(R.string.ui_iptal_2), null)
            .show()
    }
    
    private fun deleteAccount() {
        val currentUser = auth.currentUser
        if (currentUser == null) {
            Toast.makeText(context, appString(R.string.ui_kullanici_bulunamadi), Toast.LENGTH_SHORT).show()
            return
        }
        
        // Kullanıcının hangi provider ile giriş yaptığını kontrol et
        val providers = currentUser.providerData
        val isGoogleUser = providers.any { it.providerId == "google.com" }
        
        if (isGoogleUser) {
            // Google Sign-In ile giriş yapıldıysa Google ile yeniden kimlik doğrulama yap
            reauthenticateWithGoogle()
            } else {
            // Email/Password ile giriş yapıldıysa şifre ile yeniden kimlik doğrulama yap
            showPasswordReauthDialog()
        }
    }
    
    private fun reauthenticateWithGoogle() {
        // Google Sign-In ile yeniden kimlik doğrulama
        val webClientId = requireContext().getString(R.string.default_web_client_id)
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(webClientId)
            .requestEmail()
            .build()
        
        val googleSignInClient = GoogleSignIn.getClient(requireContext(), gso)
        
        // Önce mevcut oturumu kapat
        googleSignInClient.signOut().addOnCompleteListener {
            // Google Sign-In intent'ini başlat
            val signInIntent = googleSignInClient.signInIntent
            googleReauthLauncher.launch(signInIntent)
        }
    }
    
    private fun showPasswordReauthDialog() {
        val input = EditText(requireContext())
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        input.hint = appString(R.string.ui_sifrenizi_girin)
        
        AlertDialog.Builder(requireContext())
            .setTitle(appString(R.string.ui_hesabi_sil))
            .setMessage(appString(R.string.ui_hesabinizi_silmek_icin_sifrenizi_girin))
            .setView(input)
            .setPositiveButton(appString(R.string.ui_onayla)) { _, _ ->
                val password = input.text.toString().trim()
                if (password.isNotEmpty()) {
                    reauthenticateWithPassword(password)
                } else {
                    Toast.makeText(context, appString(R.string.ui_sifre_bos_olamaz), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(appString(R.string.ui_iptal_2), null)
            .show()
    }
    
    private fun reauthenticateWithPassword(password: String) {
        val currentUser = auth.currentUser
        if (currentUser == null || currentUser.email == null) {
            Toast.makeText(context, appString(R.string.ui_kullanici_bulunamadi), Toast.LENGTH_SHORT).show()
            return
        }
        
        // Email/Password ile yeniden kimlik doğrulama
        val credential = EmailAuthProvider.getCredential(currentUser.email!!, password)
        
        currentUser.reauthenticate(credential)
            .addOnSuccessListener {
                // Yeniden kimlik doğrulama başarılı - hesabı sil
                performAccountDeletion()
            }
            .addOnFailureListener { e ->
                Toast.makeText(context, appString(R.string.ui_kimlik_dogrulama_basarisiz_x, e.message), Toast.LENGTH_SHORT).show()
            }
    }
    
    private fun reauthenticateWithGoogleAccount(account: GoogleSignInAccount) {
        val currentUser = auth.currentUser
        if (currentUser == null) {
            Toast.makeText(context, appString(R.string.ui_kullanici_bulunamadi), Toast.LENGTH_SHORT).show()
            return
        }
        
        val credential = com.google.firebase.auth.GoogleAuthProvider.getCredential(account.idToken, null)
        
        currentUser.reauthenticate(credential)
            .addOnSuccessListener {
                // Yeniden kimlik doğrulama başarılı - hesabı sil
                performAccountDeletion()
            }
            .addOnFailureListener { e ->
                Toast.makeText(context, appString(R.string.ui_kimlik_dogrulama_basarisiz_x, e.message), Toast.LENGTH_SHORT).show()
            }
    }
    
    private fun performAccountDeletion() {
        val progressDialog = android.app.ProgressDialog(requireContext()).apply {
            setMessage(appString(R.string.ui_hesabiniz_ve_iliskili_verileriniz_siliniyor))
            setCancelable(false)
            show()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            AccountDeletionHelper.performCompleteAccountDeletion(
                auth = auth,
                firestore = firestore,
                onSuccess = {
                    progressDialog.dismiss()
                    Toast.makeText(context, appString(R.string.ui_hesap_basariyla_silindi), Toast.LENGTH_SHORT).show()
                    val intent = Intent(requireContext(), LoginActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    startActivity(intent)
                    requireActivity().finish()
                },
                onRequiresRecentLogin = {
                    progressDialog.dismiss()
                    Toast.makeText(context, appString(R.string.ui_guvenlik_nedeniyle_hesabi_silmek_icin_lutfen), Toast.LENGTH_LONG).show()
                    val intent = Intent(requireContext(), LoginActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    startActivity(intent)
                    requireActivity().finish()
                },
                onFailure = { e ->
                    progressDialog.dismiss()
                    Toast.makeText(context, appString(R.string.ui_hata_x, e.message), Toast.LENGTH_LONG).show()
                }
            )
        }
    }

    private fun loadCupPathScores() {
        val uid = auth.currentUser?.uid ?: return
        setupCupCard(R.id.cupCard1, appString(R.string.ui_toplama), "dinosaur_anim.json", false, uid, "addition_abacus_cup", AbacusCupRepository::fetchCupScore)
        setupCupCard(R.id.cupCard2, appString(R.string.ui_cikarma), "crocodile_anim.json", false, uid, "extraction_abacus_cup", ExtractionCupRepository::fetchCupScore)
        setupCupCard(R.id.cupCard3, appString(R.string.ui_carpma), "goat_anim.json", false, uid, "impact_abacus_cup", ImpactCupRepository::fetchCupScore)
        setupCupCard(R.id.cupCard4, appString(R.string.ui_toplama), "eagle_anim.json", true, uid, "blinding_addition_abacus_cup", BlindingAdditionCupRepository::fetchCupScore)
        setupCupCard(R.id.cupCard5, appString(R.string.ui_cikarma), "fly_anim.json", true, uid, "blinding_extraction_abacus_cup", BlindingExtractionCupRepository::fetchCupScore)
        setupCupCard(R.id.cupCard6, appString(R.string.ui_carpma), "turtle_anim.json", true, uid, "blinding_impact_abacus_cup", BlindingImpactCupRepository::fetchCupScore)
    }

    /**
     * Başkasının profili için kupa skorlarını doğrudan Firestore'dan okur.
     * Repository'ler her zaman currentUser UID'ini kullandığından, burada ayrı bir fonksiyon kullanıyoruz.
     */
    private fun loadCupPathScoresForUser(uid: String) {
        val fields = listOf(
            Triple(R.id.cupCard1, "addition_abacus_cup", false),
            Triple(R.id.cupCard2, "extraction_abacus_cup", false),
            Triple(R.id.cupCard3, "impact_abacus_cup", false),
            Triple(R.id.cupCard4, "blinding_addition_abacus_cup", true),
            Triple(R.id.cupCard5, "blinding_extraction_abacus_cup", true),
            Triple(R.id.cupCard6, "blinding_impact_abacus_cup", true),
        )
        val titles = listOf(appString(R.string.ui_toplama), appString(R.string.ui_cikarma), appString(R.string.ui_carpma), appString(R.string.ui_toplama), appString(R.string.ui_cikarma), appString(R.string.ui_carpma))
        val anims = listOf("dinosaur_anim.json", "crocodile_anim.json", "goat_anim.json", "eagle_anim.json", "fly_anim.json", "turtle_anim.json")

        firestore.collection("users").document(uid)
            .collection("cupWayProgress").document("progress")
            .get()
            .addOnSuccessListener { doc ->
                if (!isAdded) return@addOnSuccessListener
                fields.forEachIndexed { index, (cardId, fieldName, showForbidden) ->
                    setupCupCard(cardId, titles[index], anims[index], showForbidden, uid, fieldName) { onResult ->
                        val score = (doc?.get(fieldName) as? Number)?.toInt() ?: 200
                        onResult(score)
                    }
                }
            }
            .addOnFailureListener {
                if (!isAdded) return@addOnFailureListener
                // Hata durumunda varsayılan 200 göster
                fields.forEachIndexed { index, (cardId, fieldName, showForbidden) ->
                    setupCupCard(cardId, titles[index], anims[index], showForbidden, uid, fieldName) { onResult ->
                        onResult(200)
                    }
                }
            }
    }

    private fun setupCupCard(
        cardId: Int,
        title: String,
        animFile: String,
        showForbiddenIcon: Boolean,
        uid: String,
        field: String,
        scoreProvider: ((Int) -> Unit) -> Unit
    ) {
        val cardView = binding.root.findViewById<View>(cardId)
        val titleView = cardView.findViewById<TextView>(R.id.cardTitle)
        val iconView = cardView.findViewById<android.widget.ImageView>(R.id.cardIcon)
        val lottieView = cardView.findViewById<com.airbnb.lottie.LottieAnimationView>(R.id.cardLottie)
        val scoreView = cardView.findViewById<TextView>(R.id.cardScore)

        titleView.text = title
        iconView.visibility = if (showForbiddenIcon) View.VISIBLE else View.GONE
        lottieView.setAnimation(animFile)
        lottieView.playAnimation()

        cardView.setOnClickListener {
            openCupHistoryFragment(uid, field, title, animFile)
        }

        scoreProvider { score ->
            if (isAdded) {
                scoreView.text = score.toString()
            }
        }
    }

    private fun openCupHistoryFragment(uid: String, field: String, title: String, animFile: String) {
        requireActivity().supportFragmentManager.beginTransaction()
            .setCustomAnimations(
                R.anim.slide_in_right,
                R.anim.slide_out_left,
                R.anim.slide_in_left,
                R.anim.slide_out_right,
            )
            .replace(R.id.fragmentContainerID, CupHistoryFragment.newInstance(uid, field, title, animFile))
            .addToBackStack(null)
            .commit()
    }

    override fun onPause() {
        super.onPause()
        // Başka bir ekrana geçerken durum çubuğu uygulamanın kendi rengine dönsün.
        (activity as? MainActivity)?.setStatusBarTint(null)
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        (activity as? MainActivity)?.setStatusBarTint(if (hidden) null else headerColor)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        // View hiyerarşisini bırak (fragment geri yığınında beklerken bellekte kalıyordu).
        _binding = null
    }
}
