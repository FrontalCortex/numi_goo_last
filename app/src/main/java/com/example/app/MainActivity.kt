package com.example.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.content.IntentFilter
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import com.google.firebase.functions.FirebaseFunctions
import com.google.android.gms.ads.MobileAds
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.example.app.auth.AuthManager
import com.example.app.databinding.ActivityMainBinding
import com.example.app.model.LessonItem
import com.example.app.model.QuestionMessage
import com.example.app.model.StudentQuestion
import java.io.File
import java.io.FileOutputStream
import android.content.SharedPreferences

class MainActivity : AppCompatActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(FontScaleLimiter.wrap(newBase))
    }

    /**
     * @param ignoreReturnFlag true: [GlobalValues.shouldShowAdOnReturn] beklenmez ve tüketilmez (ustalıkta
     *   turlar arası reklam, "mastery_between_rounds"); diğer kapılar (giriş, Pro / öğretmen, 5 dk aralığı,
     *   başlangıç kapısı) aynen.
     * @param showAdSkipAfter false: reklamdan sonra Pro satış paneli (AdSkip) açılmaz.
     * @param adType GA4 `ad_type` değeri (ustalık turlar arası: [AnalyticsLogger.AD_TYPE_INTERSTITIAL_MASTERY]).
     */
    fun checkAndShowInterstitialAdIfAllowed(
        logContext: String,
        ignoreReturnFlag: Boolean = false,
        showAdSkipAfter: Boolean = true,
        adType: String = AnalyticsLogger.AD_TYPE_INTERSTITIAL,
        onDone: () -> Unit = {},
    ) {
        if (FirebaseAuth.getInstance().currentUser == null) {
            Log.d("AdDiag", "Skipping Ad on $logContext: User is not logged in")
            onDone()
            return
        }

        Log.d("AdDiag", "$logContext called. shouldShowAdOnReturn=${GlobalValues.shouldShowAdOnReturn}")
        if (ignoreReturnFlag || GlobalValues.shouldShowAdOnReturn) {
            if (!ignoreReturnFlag) GlobalValues.shouldShowAdOnReturn = false
            if (!isInfiniteEnergy() && !GlobalValues.isTeacherApproved) {
                val now = System.currentTimeMillis()
                // Reklam gösterim aralığı: 5 dakika (5 * 60 * 1000 ms)
                if (now - GlobalValues.lastInterstitialAdShownTime >= 5 * 60 * 1000L) {
                    isPastInterstitialLessonGate { pastGate ->
                        if (pastGate && !adManager.isInterstitialReady()) {
                            // Reklam yüklü değil: gösterilemeyecek. Aralığı BAŞLATMA (eskiden başlıyordu ve
                            // sonraki 5 dakikanın dersleri reklamsız geçiyordu); yüklemeyi başlat, bir sonraki
                            // ders sonunda gösterilsin.
                            Log.d("AdDiag", "Skipping Ad on $logContext: interstitial not loaded yet (aralık başlatılmadı)")
                            AnalyticsLogger.logAdNotReady(adType)
                            adManager.ensureInterstitialLoading()
                            onDone()
                        } else if (pastGate) {
                            GlobalValues.lastInterstitialAdShownTime = System.currentTimeMillis()
                            Log.d("AdDiag", "Showing Interstitial Ad on $logContext")
                            val shouldShowSkip = showAdSkipAfter && GlobalValues.pendingCupPathRevealPartId == null
                            adManager.showInterstitialAd(this, shouldShowSkip, adType) {
                                onDone()
                            }
                        } else {
                            Log.d("AdDiag", "Skipping Ad on $logContext: 2nd chest in part 1 not finished and active lesson time below gate")
                            onDone()
                        }
                    }
                    return
                } else {
                    Log.d("AdDiag", "Skipping Interstitial Ad on $logContext due to 5 min cooldown")
                }
            } else {
                Log.d("AdDiag", "Skipping Interstitial Ad on $logContext because user is Premium/Pro or Teacher Approved")
            }
        }
        onDone()
    }

    /**
     * Geçiş reklamı kapısı: 1. bölümün 2. sandığı bitti YA DA toplam aktif ders süresi
     * [ActiveLessonTime.GATE_MS]'ye ulaştı. İkinci kol, anahtarla ileri atlayıp o sandığı
     * hiç bitirmeyen çocuğun sonsuza dek reklamsız kalmasını önlüyor.
     */
    private fun isPastInterstitialLessonGate(onResult: (Boolean) -> Unit) {
        GlobalLessonData.loadLessonItemsForPart(this, 1) { items ->
            val chests = items.filter { it.type == com.example.app.model.LessonItem.TYPE_CHEST }
            if (chests.size >= 2 && chests[1].stepIsFinish) {
                onResult(true)
            } else {
                ActiveLessonTime.isPastGate(this) { pastTime ->
                    Log.d("AdDiag", "lesson gate: chest2 not finished, activeLessonTime gate=$pastTime")
                    onResult(pastTime)
                }
            }
        }
    }

    /** AdMob rıza akışı bitip başlatıldı mı; öncesinde reklam isteği atılmamalı. */
    private var adsInitialized = false

    /**
     * Geçiş reklamını yalnızca gösterilebilecek kullanıcıya önceden yükler.
     *
     * ## Neden açılışta herkese yüklenmiyor
     * Eskiden her açılışta koşulsuz yükleniyordu: Pro, onaylı öğretmen ve 2. sandığa
     * gelmemiş yeni kullanıcılar da istek atıyor, reklamı hiç görmeyecekleri hâlde AdMob'un
     * dolgu veremediği her istek `ad_load_failed` olarak sayılıyordu. Hata oranı şişiyor,
     * gerçek sorun (reklam istendiğinde hazır olmaması, `ad_not_ready`) gözden kaçıyordu.
     *
     * Kapı [checkAndShowInterstitialAdIfAllowed] ile aynı; 5 dakikalık aralık hariç, çünkü
     * ders bitene kadar o süre dolabilir. Ders başlarken ([GlobalValues.shouldShowAdOnReturn])
     * ve AdMob başlatılınca çağrılıyor. Pro durumu Firestore'dan geç gelebilir; o arada
     * yüklenen tek reklam zararsız, gösterim kapısı yine Pro'yu ayırıyor.
     */
    private fun preloadInterstitialIfEligible() {
        if (!adsInitialized || isFinishing || isDestroyed) return
        if (FirebaseAuth.getInstance().currentUser == null) return
        if (isInfiniteEnergy() || GlobalValues.isTeacherApproved) return
        isPastInterstitialLessonGate { pastGate ->
            if (pastGate && !isFinishing && !isDestroyed) adManager.preloadInterstitialAd()
        }
    }

    private val adReturnArmedHook: () -> Unit = { preloadInterstitialIfEligible() }


    companion object {
        /**
         * Hedef kutlaması şeridinin ekranda kalma süresi.
         *
         * Okunacak kadar uzun, yolu kapatacak kadar değil; dokunulduğunda zaten seri
         * ekranına gidiyor.
         */
        private const val STREAK_CELEBRATION_MS = 4000L

        /** Kapı kapalıyken iki deneme arası. */
        private const val STREAK_CELEBRATION_RETRY_MS = 400L
        private const val TAG_QUEUE = "PostLessonQueue"

        /** Kuyruk tıkalıyken ne sıklıkta yeniden denenecek. */
        private const val QUEUE_WATCHDOG_INTERVAL_MS = 1_000L

        /** Harita dışı dönüşlerdeki yeni seri sorusu: kapı kapalıyken iki deneme arası. */
        private const val OFF_MAP_NEW_STREAK_RETRY_MS = 400L

        /**
         * Harita dışı dönüşlerdeki (kupa testi, günlük soru, yarış dersi) yeni seri
         * sorusunun en fazla ne kadar bekleyeceği.
         *
         * Beklenen şeyler uzun sürebiliyor: geçiş reklamı, ardından Pro paneli, ardından
         * çocuğun okuduğu bir rozet kutlaması. Üç dakika hepsini kapsıyor; daha uzun
         * bekleyen bir soru artık "testten yeni çıktım" anına ait değil ve düşürülüyor —
         * koşullar sürdükçe bir sonraki test ya da ders dönüşünde yeniden sorulur.
         */
        private const val OFF_MAP_NEW_STREAK_BUDGET_MS = 180_000L

        /**
         * Yarış dersi kapandıktan sonra sorunun en erken açılacağı an.
         *
         * Reklam kontrolü dönüşten bir kare sonra başlıyor; soru ondan önce davranırsa
         * reklam sorunun üstüne açılır. Bu süre kontrolün başlamasına yetiyor, sonrasını
         * kapı ([offMapNewStreakBlockReason]) bekliyor.
         */
        private const val RACE_NEW_STREAK_DELAY_MS = 250L

        /**
         * Yarış dönüşünde ekranın dokunmaya en fazla ne kadar kapalı kalacağı.
         *
         * Engel normalde soru açılınca ya da düşürülünce kalkıyor. Bu sınır, reklam kararı
         * hiç gelmezse çocuğun ölü bir ekranda kalmaması için: süre dolunca ilk dokunuş
         * engeli kaldırıyor (bkz. [returnTouchBlockStillOwned]).
         */
        private const val RACE_TOUCH_HOLD_MAX_MS = 4_000L

        /** Zeminin sönüm süresi; harita "pat" diye belirmesin. */
        private const val POST_LESSON_BACKDROP_FADE_MS = 200L

        /**
         * Bekleme göstergesi bu kadar gecikmeyle geliyor. Bir anlık spinner parlaması,
         * beklemenin kendisinden daha rahatsız.
         */
        private const val POST_LESSON_SPINNER_DELAY_MS = 500L

        /**
         * Devir teslim penceresinin en uzun süresi.
         *
         * Normalde çok daha kısa: pencere `finalizeMapReturnAfterLessonClaim` çalışınca
         * kapanıyor (ölçümde ~460 ms). Bu sınır yalnızca o hiç gelmezse zeminin asılı
         * kalmaması için — sandığın kayma animasyonunu (300 ms) rahatça kapsıyor.
         */
        private const val POST_LESSON_HANDOFF_GRACE_MS = 1_500L

        /**
         * Açılan bir adımın ekrana YERLEŞMESİ için tanınan süre.
         *
         * Adımların çoğu ekranını `post` + `commit` ile açıyor, yani "gösterdim" dediği an
         * ile fragment'in FragmentManager'da görünür olduğu an aynı değil. Arada kuyruğun
         * bir turu daha çalışırsa kapı o ekranı HENÜZ göremiyor ve sıradakini de açıyor —
         * ikisi üst üste biniyor (görev ödülünden sonra yeni seri ekranının rozetin
         * üstünde açılması tam olarak buydu).
         *
         * Normalde bir kare yetiyor; pencere yalnızca üst sınır ve dolmasını beklemeye de
         * gerek yok: adım yerleşince kapı gerçek sebebi ([postLessonQueueBlockReason])
         * söylemeye başlıyor.
         */
        private const val POST_LESSON_STEP_SETTLE_MS = 400L

        /**
         * Bekçinin toplam süresi. Cömert: kullanıcı rating dialog'unu ya da rozet
         * kutlamasını bir dakika açık bırakabilir ve bu bir tıkanma değil.
         */
        private const val QUEUE_WATCHDOG_BUDGET_MS = 120_000L

        /**
         * Yeniden denemelerin toplam süresi.
         *
         * Ders dönüşünde katmanların kapanması saniyeler sürebiliyor (reklam, sandık
         * animasyonu, rozet kutlaması). Bu süre dolduğunda vazgeçiliyor: kutlama diskte
         * duruyor ve bir sonraki doğal tetiklemede (ekran dönüşü, uygulama öne gelmesi)
         * yine denenecek.
         */
        private const val STREAK_CELEBRATION_RETRY_BUDGET_MS = 20_000L

        const val EXTRA_FROM_LOGIN = "from_login"
        const val EXTRA_START_DESTINATION = "start_destination"
        const val START_DESTINATION_MAP = "map"
        const val START_DESTINATION_TUTORIAL = "tutorial"
        /** Set by FCM notification tap; open this question chat when activity is ready. */
        const val EXTRA_OPEN_QUESTION_ID = "open_question_id"
        const val EXTRA_NOTIFICATION_RECIPIENT_UID = "notification_recipient_uid"

        /**
         * Dokunulan bildirimin konu etiketi (sunucudaki defterle aynı anahtar). Hangi
         * bildirimin gerçekten açıldığını ölçmek için; bkz. [recordNotificationOpenIfAny].
         */
        const val EXTRA_NOTIFICATION_TOPIC = "notification_topic"

        /** Seri hatırlatmasının metin varyantı (v1..v5); notification_opened'a `source` olarak gider. */
        const val EXTRA_NOTIFICATION_VARIANT = "notification_variant"

        /**
         * Ustalık "seni geçti" bildiriminden gelindi; değer ünite kimliği ([com.example.app.mastery.MasteryUnit.id]).
         * Harita yatışınca o ünitenin Ustalık paneli açılır ([openMasteryFromNotification]).
         */
        const val EXTRA_OPEN_MASTERY = "open_mastery"

        /** Havuz bildiriminden gelindi: öğretmene doğrudan Havuz sekmesi açılır. */
        const val EXTRA_OPEN_TEACHER_POOL = "open_teacher_pool"

        /** Sınıf daveti bildiriminden gelindi: öğrenciye Kurs ekranı (StudentClassFragment) açılır. */
        const val EXTRA_OPEN_STUDENT_CLASS = "open_student_class"

        /** Yeni ödev bildiriminden gelindi: öğrenciye Sorularım → Ödevlerim açılır. */
        const val EXTRA_OPEN_HOMEWORKS = "open_homeworks"

        /**
         * Öğrenci ödevi bitirdi bildiriminden gelindi (öğretmen): o ödevin ayrıntısı açılır.
         * Değer ödev kimliği; sınıf kimliği [EXTRA_OPEN_TEACHER_HOMEWORK_CLASS]'ta.
         */
        const val EXTRA_OPEN_TEACHER_HOMEWORK = "open_teacher_homework"
        const val EXTRA_OPEN_TEACHER_HOMEWORK_CLASS = "open_teacher_homework_class"

        /** [finishHomeworkOverlay]: slide_out_right süresinden biraz uzun. */
        private const val HOMEWORK_OVERLAY_CLOSE_MS = 320L

        @Volatile
        var currentActivity: MainActivity? = null
        private const val PREFS_APP = "AppPrefs"
        /** Haftalık kartın otomatik açılışı: ilk deneme, engel varken yoklama aralığı, en uzun bekleme. */
        private const val WEEKLY_CARD_FIRST_DELAY_MS = 2_500L
        private const val WEEKLY_CARD_RETRY_MS = 800L
        private const val WEEKLY_CARD_WAIT_MS = 60_000L
        /** Davet ödülü bildirimi en çok bu aralıkla okunur (bkz. maybeShowReferralReward). */
        private const val REFERRAL_NOTICE_CHECK_MS = 30 * 60_000L
        /** Hediye Pro uyarısının ilk denemesi; diğer harita açılış panellerinden (2,5 sn) önce. */
        private const val GIFT_PRO_NOTICE_FIRST_DELAY_MS = 2_000L
        /** `adb logcat -s GiftProNotice` */
        private const val TAG_GIFT_PRO = "GiftProNotice"
        /** Başarı anı paneli ders sonu zincirini en çok bu kadar bekler; sonra bir sonraki öne gelişte. */
        private const val SHARE_MOMENT_WAIT_MS = 3 * 60_000L
        /** 2. ders bitince ödül bildiriminin yeniden okunduğu anlar (bkz. requestReferralRewardCheck). */
        private const val REFERRAL_NOTICE_RECHECK_1_MS = 8_000L
        private const val REFERRAL_NOTICE_RECHECK_2_MS = 30_000L
        /** users/{uid}: kullanıcının gördüğü son davet ödülü bildiriminin atMs değeri. */
        private const val FIELD_REFERRAL_SEEN = "referralRewardSeenAtMs"
        private const val KEY_NOTIF_PERMISSION_PROMPTED = "notif_permission_prompted"
        /** Sistem izin penceresinin kaç kez reddedildiği (2 = kalıcı red). */
        private const val KEY_NOTIF_PERMISSION_DENIALS = "notif_permission_denials"
        /** 2. gün bildirim izni sorusu bir kez gösterildi; bir daha gösterilmez. */
        private const val KEY_DAY2_NOTIF_ASK_SHOWN = "day2_notif_ask_shown"

        /**
         * Bildirim izni kayıttaki hatırlatma sorusunda bağlamıyla soruldu (ya da çocuk "Şimdi
         * değil" dedi): ana ekran ilk açılışta aynı izni bağlamsız bir daha sormasın.
         */
        fun markNotificationPermissionPrompted(context: android.content.Context) {
            context.getSharedPreferences(PREFS_APP, MODE_PRIVATE).edit()
                .putBoolean(KEY_NOTIF_PERMISSION_PROMPTED, true)
                .apply()
        }

        /**
         * Sistem bildirim izni penceresinin sonucunu kaydeder (reddedilen sayısı).
         *
         * Android 13+'da pencere iki kez reddedilince bir daha gösterilmiyor ve sonuç hemen
         * "reddedildi" dönüyor; bunu doğrudan sorgulayamadığımız için sayıyoruz. 2. gün
         * sorusu bu sayıya bakıp kalıcı reddedilmiş hesaba hiç sormuyor.
         */
        fun recordNotificationPermissionResult(context: android.content.Context, granted: Boolean) {
            val prefs = context.getSharedPreferences(PREFS_APP, MODE_PRIVATE)
            val editor = prefs.edit().putBoolean(KEY_NOTIF_PERMISSION_PROMPTED, true)
            if (!granted) editor.putInt(KEY_NOTIF_PERMISSION_DENIALS, prefs.getInt(KEY_NOTIF_PERMISSION_DENIALS, 0) + 1)
            editor.apply()
        }
        const val PRACTICE_TOUCH_BLOCKER_TAG = "practice_touch_blocker"
        /** Durum çubuğunu boyayan şeridin etiketi; bkz. [setStatusBarTint]. */
        private const val STATUS_BAR_TINT_TAG = "status_bar_tint"
        const val LESSON_ACTION_TOUCH_BLOCKER_TAG = "lesson_action_touch_blocker"
        const val FIRST_TUTORIAL_LOG_TAG = "FirstTutorialDbg"
        /** Harita dokunma kilidi teşhisi — `adb logcat -s MapTouchDbg` */
        const val MAP_TOUCH_DIAG_LOG_TAG = MapTouchDiagnostics.LOG_TAG
        /** Görevler pratik / günlük soru overlay kapanışı — [finishOverlayReturnToTasks] ile temizlenir. */
        const val ABACUS_OVERLAY_BACK_STACK = "abacus_overlay"
        /** Kaçıncı LESSON dönüşünde AskQuestionOpen promosu gösterilir. */
        private const val ASK_QUESTION_PROMO_LESSON_RETURN_THRESHOLD = 3
        /** Harita temizlenene kadar promo denemesi bu aralıkla tekrarlanır. */
        private const val ASK_QUESTION_PROMO_RETRY_INTERVAL_MS = 100L
        private const val ASK_QUESTION_PROMO_MAX_ATTEMPTS = 40
        /** Promo hiç gösterilemezse harita kalıcı kilitli kalmasın diye son güvenlik ağı. */
        private const val ASK_QUESTION_PROMO_LOCK_WATCHDOG_MS = 15_000L

    }

    internal fun buildTouchDiagSnapshot(): String {
        if (!::binding.isInitialized) return "binding=false"
        val fm = supportFragmentManager
        val base = fm.findFragmentById(R.id.fragmentContainerID)?.javaClass?.simpleName ?: "null"
        val rawAbacus = fm.findFragmentById(R.id.abacusFragmentContainer)
        val abacusFrag = rawAbacus?.javaClass?.simpleName ?: "null"
        // ekli=false → back stack'in tuttuğu hayalet; ekranda yok (bkz. [liveOverlayIn]).
        val abacusAdded = rawAbacus?.isAdded
        val abacusVis = when (binding.abacusFragmentContainer.visibility) {
            View.VISIBLE -> "VISIBLE"
            View.GONE -> "GONE"
            else -> binding.abacusFragmentContainer.visibility.toString()
        }
        return buildString {
            append("base=").append(base)
            append(" abacusFrag=").append(abacusFrag)
            append(" abacusEkli=").append(abacusAdded)
            append(" abacusVis=").append(abacusVis)
            append(" forceDismiss=").append(forcingAbacusOverlayDismissForSeasonGate)
            append(" lessonSheetDepth=").append(lessonSheetOverlayNavigationDepth)
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        MainActivityTouchDiag.reportTouchDownIfSuspicious(this, ev)
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) ActiveLessonTime.onTouch()
        return super.dispatchTouchEvent(ev)
    }

    private fun logFirstTutorial(event: String, details: String = "") {
        val msg = if (details.isEmpty()) event else "$event | $details"
        Log.d(FIRST_TUTORIAL_LOG_TAG, msg)
    }

    private fun overlaySnapshot(caller: String): String {
        if (!::binding.isInitialized) return "caller=$caller binding=false"
        val fm = supportFragmentManager
        val base = fm.findFragmentById(R.id.fragmentContainerID)?.javaClass?.simpleName ?: "null"
        val rawAbacus = fm.findFragmentById(R.id.abacusFragmentContainer)
        val abacusFrag = rawAbacus?.javaClass?.simpleName ?: "null"
        // ekli=false → back stack'in tuttuğu hayalet; ekranda yok (bkz. [liveOverlayIn]).
        val abacusAdded = rawAbacus?.isAdded
        val abacusVis = when (binding.abacusFragmentContainer.visibility) {
            View.VISIBLE -> "VISIBLE"
            View.GONE -> "GONE"
            else -> binding.abacusFragmentContainer.visibility.toString()
        }
        return buildString {
            append("caller=").append(caller)
            append(" dest=").append(intent?.getStringExtra(EXTRA_START_DESTINATION) ?: "null")
            append(" fromLogin=").append(intent?.getBooleanExtra(EXTRA_FROM_LOGIN, false) == true)
            append(" auth=").append(auth.currentUser?.uid?.take(8) ?: "null")
            append(" hadAccount=").append(DeviceAccountStore.hasEverHadAccount(this@MainActivity))
            append(" base=").append(base)
            append(" abacusFrag=").append(abacusFrag)
            append(" abacusEkli=").append(abacusAdded)
            append(" abacusVis=").append(abacusVis)
            append(" backStack=").append(fm.backStackEntryCount)
            append(" lessonSheetDepth=").append(lessonSheetOverlayNavigationDepth)
            append(" forceDismiss=").append(forcingAbacusOverlayDismissForSeasonGate)
        }
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var coin:TextView
    private lateinit var energyManager: EnergyManager
    internal lateinit var adManager: AdManager
    internal lateinit var billingManager: BillingManager
    private val auth = FirebaseAuth.getInstance()
    private val firestore = FirebaseFirestore.getInstance()
    private val authManager by lazy { AuthManager().also { it.initialize(this) } }

    private var lastBackPressTime = 0L
    private val backPressToExitMillis = 2000L
    private var openedFromChatNotification: Boolean = false
    
    private val subscriptionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            // Plan değişti, enerji gösterimini güncelle
            checkSubscriptionAndUpdateEnergy()
        }
    }

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationPermissionRequestInFlight = false
        recordNotificationPermissionResult(this, granted)
        // Yedek istemin sonucu eskiden yok sayılıyordu; bağlamsız sormanın ne kadar işe
        // yaradığını görmek için aynı olayla (source=fallback) ölçülüyor.
        AnalyticsLogger.logStreakReminderSet(
            StreakRepository.reminderHour(this),
            AnalyticsLogger.STREAK_SOURCE_FALLBACK,
            AnalyticsLogger.REMINDER_CHOICE_SYSTEM,
            if (granted) AnalyticsLogger.NOTIF_PERMISSION_GRANTED else AnalyticsLogger.NOTIF_PERMISSION_DENIED,
        )
    }

    /** 2. gün sorusunda "Evet" denince açılan sistem izin penceresinin sonucu. */
    private val day2NotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        recordNotificationPermissionResult(this, granted)
        AnalyticsLogger.logStreakReminderSet(
            StreakRepository.reminderHour(this),
            AnalyticsLogger.STREAK_SOURCE_DAY2,
            AnalyticsLogger.REMINDER_CHOICE_YES,
            if (granted) AnalyticsLogger.NOTIF_PERMISSION_GRANTED else AnalyticsLogger.NOTIF_PERMISSION_DENIED,
        )
        if (granted) MyFirebaseMessagingService.saveCurrentTokenToFirestore()
    }

    private val recordAudioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchMediaProjectionForQuestion() else {
            isQuestionRecordingInProgress = false
            setAskQuestionButtonEnabled(true)
            Toast.makeText(this, appString(R.string.ui_ses_kaydi_icin_izin_gerekli), Toast.LENGTH_SHORT).show()
        }
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK || result.data == null) {
            isQuestionRecordingInProgress = false
            setAskQuestionButtonEnabled(true)
            Toast.makeText(this, appString(R.string.ui_ekran_kaydi_baslatilamadi), Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        maxRecordingSecForSession = if (authManager.getCurrentUserType() == AuthManager.ROLE_TEACHER) 180 else 60
        val serviceIntent = Intent(this, ScreenRecordingService::class.java).apply {
            putExtra(ScreenRecordingService.EXTRA_RESULT_CODE, result.resultCode)
            putExtra(ScreenRecordingService.EXTRA_RESULT_DATA, result.data)
            putExtra(ScreenRecordingService.EXTRA_MAX_DURATION_MS, maxRecordingSecForSession * 1000L)
        }
        // Alıcı ve zaman aşımı servisten ÖNCE kurulmalı: servis ilk saniyede patlarsa
        // gönderdiği RECORDING_FAILED yayınını kaçırmayalım (yoksa panel sessizce açık kalıyor).
        registerRecordingReceiver()
        armRecordingStartTimeout()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
        showRecordingOverlay()
    }

    private var recordingOverlayView: View? = null
    private var drawingOverlayView: DrawingOverlayView? = null
    private var drawingControlsView: View? = null
    private var isDrawingPanelOpen: Boolean = false
    private var recordingTimerRunnable: Runnable? = null
    private var recordingReceiver: BroadcastReceiver? = null
    private val recordingHandler = Handler(Looper.getMainLooper())
    // Öğretmen soru medyasını mevcut sahiplendiği soruya göndermek için geçici state
    private var teacherPendingMediaType: String? = null
    private var teacherPendingMediaPath: String? = null
    private var teacherPendingDescription: String? = null
    // Seçim/gönder barı açılmadan önce abacusFragmentContainer görünür müydü? (iptalde geri yüklemek için)
    private var teacherPendingAbacusContainerWasVisible: Boolean = false
    private var teacherSelectedQuestionId: String? = null
    private var teacherSelectedQuestionTitle: String? = null
    // Seçilen sorunun sahibi öğrenci; yüklenen medyanın studentUid metadata'sına yazılır (bkz. storage.rules).
    private var teacherSelectedQuestionStudentUid: String? = null
    private var notificationPermissionRequestInFlight = false

    private var seasonLeaderboardPendingListener: ListenerRegistration? = null
    private var walletListenerRegistration: ListenerRegistration? = null
    private var seasonLeaderboardGateRetryLifecycleCallbacks: FragmentManager.FragmentLifecycleCallbacks? = null

    /**
     * Quit / ChestResult sonrası overlay kapanırken true: [reconcileAbacusOverlayWhenMapIsBase] host VISIBLE
     * olsa bile pop/remove yapar (aksi halde back stack Abacus geri gelir, kapı bloklanır).
     * Lesson bottom sheet ile ders açılırken false kalır → VISIBLE iken reconcile temizlik yapmaz.
     */
    private var forcingAbacusOverlayDismissForSeasonGate = false
    private var practiceOverlayDismissRunnable: Runnable? = null
    private val practiceOverlayExitAnimMs = 320L

    /** [scheduleSeasonGateAfterAbacusOverlayDismissed] birleştirme; lesson sheet overlay açılmadan önce iptal edilir. */
    private var pendingSeasonGateReconcileRunnable: Runnable? = null

    /** Reklam gösterilirken/sonrasında açılacak rozet payloads (BadgeLevelUpPayload listesi). */
    private var pendingBadgePayloadsForAd: List<com.example.app.BadgeLevelUpPayload> = emptyList()
    /**
     * Türü LESSON olan bir item'dan harita dönüşü başladı mı? Rozet payload'larıyla aynı
     * "bekleyen" deseni: reconcile yolu notifyMapVisibleAfterLessonClaim'i parametresiz
     * çağırıp adCheckForBadgeInProgress'i true yapabildiği için, isLessonTypeReturn bilgisi
     * doğrudan parametreyle taşındığında kaybolabiliyor. Burada biriktirilip onDone'da tüketilir.
     */
    private var pendingLessonTypeReturnForPromo = false
    /**
     * AskQuestionOpen promosunun bu dönüşte gösterileceği belli, ama içerik henüz ekranda değil
     * (reklam kontrolü + harita temizlenme beklemesi). Rozet/rehberdeki desenin aynısı: bayrak
     * açıkken harita kilitli tutulur ve [MapFragment.enableMapTouchRouting] kilidi açmaz.
     */
    private var askQuestionPromoPendingLock = false
    /** Reklam gösterilirken/sonrasında açılacak rozet payloads (String listesi). */
    private var pendingBadgeStringPayloadsForAd: List<String> = emptyList()
    /** Reklam kontrolü zaten uçuştayken ikinci çağrının onDone'ını tetiklemesini önler. */
    private var adCheckForBadgeInProgress = false
    /** Sandık türü ders ilk kez tamamlandığında rating dialog tetiklenmesi için bayrak. */
    var justFinishedChestForRating = false

    /**
     * [prepareMapReturnAfterLessonClaim] claim yolunda set edilir;
     * ChestResult/ChestFragment destroy lifecycle reconcile'ı doğru sırayla tetikler.
     */
    private var claimPathScheduledSeasonGate = false

    /** Bottom sheet → Record/Abacus commit sırasında reconcile overlay'i silmesin. */
    private var lessonSheetOverlayNavigationDepth = 0

    /**
     * [renderFirstTutorial] Map + Tutorial commitleri arasında back stack listener
     * overlay'i henüz görmeden [restoreMapUiAfterLessonOverlayDismiss] çağırmasın.
     */
    private var firstTutorialOverlayBootstrapActive = false

    /**
     * Harita üzerinden ders bottom sheet ile açılan tutorial (kullanıcı bilinçli izliyor).
     * false iken [TutorialFragment] harita tabanında hayalet kalırsa purge/reconcile ile silinir.
     */
    private var activeMapTutorialOverlayFromLesson = false

    /** Aynı karede birden fazla [tryShowSeasonLeaderboardRewardGateIfNeeded] → tek replace/commit. */
    private val seasonLeaderboardGateCommitRunnable = Runnable {
        commitSeasonLeaderboardRewardGateIfNeededNow()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Pencere (decor) kurulumu ve setContentView her şeyden önce: Play vitals'ta sürüm 26'da
        // tablette (Galaxy Tab A11+, Android 16) yeniden başlatmada (döndürme/yeniden boyutlandırma)
        // enableEdgeToEdge → getDecorView → generateLayout içinde "Window couldn't find content
        // container view" çöküşü vardı. Önceden AdMob/UMP başlatması (MobileAds.initialize WebView'ı
        // arka planda yükleyip uygulamanın kaynaklarına yol ekliyor) decor şişirilmeden önce
        // çalışıyordu; ikisi çakışınca decor düzeni eksik kurulabiliyor. Androidx'in önerdiği düzen de
        // enableEdgeToEdge'in super.onCreate'ten hemen sonra çağrılması (26.11.2026).
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        Log.d("ScreenDebug", "screenHeightDp=${resources.configuration.screenHeightDp} screenWidthDp=${resources.configuration.screenWidthDp}")

        // adManager'ı burada init et; AgeConsentManager'ın asenkron callback'i
        // herhangi bir anda tetiklenebileceğinden lateinit crash riskine karşı önce atanmalı.
        adManager = AdManager(this)

        // Play Billing: uygulama açılışında bağlan ve Play'de duran, sunucuya işlenmemiş
        // satın almaları yeniden gönder (ödeme sonrası çökme senaryosunu kurtarır).
        billingManager = BillingManager(this)
        installDefaultBillingCallbacks()
        // Ödeme penceresi kapanınca ders sonrası ekranları (rozet, yeni seri…) bekliyorsa
        // sıradakini aç; akış sürerken kuyruğun kapısı kapalıydı (bkz. subscriptionFlowBlockReason).
        billingManager.onPurchaseFlowEnded = { pumpPostLessonQueue("purchase_flow_ended") }
        billingManager.start()

        // Yaşa ve ülkeye göre reklam muamelesi (TFAT) altyapısıyla AdMob'u başlat.
        // adManager preload işlemleri bu callback'in içinde yapılır;
        // böylece Firestore'dan birthYear gelmeden reklam isteği atılmaz (Claude planı).
        GlobalValues.onAdReturnArmed = adReturnArmedHook
        // Geçiş reklamı kapısının süre kolu: ders ekranları ön plandayken aktif süre sayılır.
        supportFragmentManager.registerFragmentLifecycleCallbacks(ActiveLessonTime.lifecycleCallbacks, true)
        AgeConsentManager.initializeAdMobWithAgeConsent(this) {
            adsInitialized = true
            adManager.preloadAd()
            preloadInterstitialIfEligible()
        }

        supportFragmentManager.addOnBackStackChangedListener {
            if (liveOverlayIn(R.id.createQuestionOverlayContainer) == null) {
                binding.createQuestionOverlayContainer.visibility = View.GONE
                binding.root.post {
                    if (supportFragmentManager.findFragmentById(R.id.fragmentContainerID) is MapFragment) {
                        requestSeasonLeaderboardRewardGateIfPending()
                    }
                }
            }
            // Üst katmanda açılan mağaza kapandı (bkz. openShopFragment): kap boş ama görünür
            // kalırsa tıklanabilir olduğu için alttaki dersin bütün dokunuşlarını yutardı.
            if (liveOverlayIn(R.id.shopOverlayContainer) == null) {
                binding.shopOverlayContainer.visibility = View.GONE
            }
        }

        Log.d("MainActivity", "onCreate intent extras = ${intent?.extras}")

        // Klavye açıldığında bottomNavigationID gizlensin; soru seçilirken (öğretmen medya gönder) de gizli kalsın
        ViewCompat.setOnApplyWindowInsetsListener(binding.bottomNavigationID) { view, insets ->
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            val current = supportFragmentManager.findFragmentById(R.id.fragmentContainerID)
            val coordinator = findViewById<CoordinatorLayout>(R.id.coordinator_layout)
            val isRacePanelOpen = coordinator?.findViewWithTag<View>("race_panel") != null
            view.visibility = when {
                current is AbacusPracticeFragment -> View.GONE
                current is NewChestFragment -> View.GONE
                imeVisible -> View.GONE
                teacherPendingMediaPath != null -> View.GONE
                isRacePanelOpen -> View.GONE
                else -> View.VISIBLE
            }
            insets
        }

        // Alt menünün üst çizgisi alt menüyle (ya da öğretmen gönder barıyla) birlikte görünür.
        // Alt menü gizlenince çizgi ekranın dibine düşüyordu; tam ekran içerik (ör. seri ekranının
        // üstünde açılan boncuklu sandık) ana kapta durduğu için çizgi onun ÜSTÜNDE kalıyordu.
        // Alt menünün görünürlüğü birçok yerden değiştiği için tek yerden, yerleşim sonrası izleniyor.
        binding.root.viewTreeObserver.addOnGlobalLayoutListener {
            val show = binding.bottomNavigationID.visibility == View.VISIBLE ||
                binding.teacherSendToQuestionBar.visibility == View.VISIBLE
            val target = if (show) View.VISIBLE else View.GONE
            if (binding.bottomNavDivider.visibility != target) binding.bottomNavDivider.visibility = target
        }

        supportFragmentManager.addOnBackStackChangedListener {
            // Re-evaluate bottom nav visibility with current fragment state.
            binding.bottomNavigationID.requestApplyInsets()
            updateCurrencyPanelVisibility()
            // Seri ekranında hedef değiştirilmiş olabilir: hedef düşünce bugün zaten
            // tutturulmuş sayılabiliyor ve alev orada yanıyor. Üst bar geri dönüşte
            // güncel olmalı; activity onResume'a girmediği için tek yer burası.
            refreshStreakUi()

            // FM transaction ortasında çağrılır — restore'u bir sonraki kareye ertele.
            // resultFragmentContainer da sayılmalı: LessonResult → ChestFragment geçişinde abacus
            // kabı boşalıyor ve NewChestFragment'in "map_chest" girişi bu dinleyiciyi tetikliyor.
            // Yalnızca abacus'a bakınca "ders kapandı" sanılıp restoreMapUi sandığın kabını GONE
            // yapıyordu: sandık hiç görünmüyor, ders ilerlemesi yazılmıyor, chrome kilidi depth=2'de
            // kalıyordu. Eskiden ham findFragmentById'nin döndürdüğü hayalet bu kontrolü tesadüfen
            // geçiriyordu; [liveOverlayIn]'e geçince o koruma kalktı.
            val topOverlay = liveOverlayIn(R.id.abacusFragmentContainer)
                ?: liveOverlayIn(R.id.resultFragmentContainer)
            if (topOverlay == null) {
                val baseFragment = supportFragmentManager.findFragmentById(R.id.fragmentContainerID)
                if (baseFragment is MapFragment) {
                    if (firstTutorialOverlayBootstrapActive) {
                        logFirstTutorial(
                            "backStackChanged.skip restoreMapUi",
                            "firstTutorialOverlayBootstrapActive " +
                                overlaySnapshot("backStackChanged.skip"),
                        )
                    } else {
                        logFirstTutorial(
                            "backStackChanged->restoreMapUi SCHEDULED",
                            overlaySnapshot("backStackChanged.topOverlayNull"),
                        )
                        binding.root.post {
                            logFirstTutorial(
                                "backStackChanged->restoreMapUi RUN",
                                overlaySnapshot("backStackChanged.post"),
                            )
                            restoreMapUiAfterLessonOverlayDismiss()
                        }
                    }
                } else if (baseFragment != null && baseFragment.isHidden) {
                    binding.root.post {
                        if (baseFragment.isAdded && baseFragment.isHidden) {
                            supportFragmentManager.beginTransaction()
                                .show(baseFragment)
                                .commitAllowingStateLoss()
                        }
                    }
                }
            }
            binding.root.post { tryShowSeasonLeaderboardRewardGateIfNeeded() }
        }
        
        // Bildirimde gelen soru ID'si var mı? (sohbete deep-link)
        openedFromChatNotification =
            intent?.getStringExtra(EXTRA_OPEN_QUESTION_ID)?.isNullOrEmpty() == false

        // Bildirimde gelen soru ID'si var mı? (sohbete deep-link)
        openedFromChatNotification =
            intent?.getStringExtra(EXTRA_OPEN_QUESTION_ID)?.isNullOrEmpty() == false

        // Giriş/kayıt sonrası gelindiyse oturumu temizleme (ProfileFragment vb. güncel kullanıcıyı gösterebilsin)
        val fromLogin = intent?.getBooleanExtra(EXTRA_FROM_LOGIN, false) == true
        val prefs = getSharedPreferences("AppPrefs", MODE_PRIVATE)
        val loginStartEverShown = prefs.getBoolean("login_start_ever_shown", false)
        val hasExistingLogin = auth.currentUser != null
        logFirstTutorial(
            "onCreate.enter",
            overlaySnapshot("onCreate") +
                " loginStartEverShown=$loginStartEverShown online=${isOnline()} " +
                "notifOpen=$openedFromChatNotification",
        )
        if (loginStartEverShown && !hasExistingLogin) {
            logFirstTutorial("onCreate.redirect", "LoginStartActivity (login_start_ever_shown)")
            startActivity(Intent(this, LoginStartActivity::class.java))
            finish()
            return
        }
        if (!fromLogin) {
            logFirstTutorial("onCreate.deleteAllLessonItems", "before clear")
            deleteAllLessonItems(this)
            logFirstTutorial(
                "onCreate.deleteAllLessonItems",
                "after clear lessonItems=${GlobalLessonData.lessonItems.size} " +
                    "account_ever_created=${DeviceAccountStore.hasEverHadAccount(this)}",
            )
        }
        coin = binding.currencyText

        // Onay durumu (isUnapprovedTeacher) energyManager'ın yerel kaydından okunuyor; panel
        // ondan sonra çizilmeli.
        energyManager = EnergyManager(this)

        refreshWalletUi()
        auth.currentUser?.uid?.let { refreshWalletFromFirestore() }
        applyTeacherCurrencyPanel()

        // Enerji sistemini başlat — callback ayarlandığında zaten ilk değeri çeker
        energyManager.setEnergyUpdateCallback { energy ->
            updateEnergyDisplay(energy)
        }
        
        // Süre takibini initialize et (onResume'da başlatılacak)
        TimeTracker.initialize(this)
        
        // Abonelik durumunu kontrol et ve enerji gösterimini güncelle
        checkSubscriptionAndUpdateEnergy()

        // "Bu cihaz hoş geldin kredisini alabilir mi" cevabını tazele; promo kapısı bu
        // önbelleğe bakıyor (bkz. WelcomeCreditEligibility).
        WelcomeCreditEligibility.refresh(applicationContext)

        // Girişli kullanıcı: tüm part'larda eksik lessonProgress dokümanlarını arka planda doldur (idempotent).
        if (auth.currentUser != null) {
            GlobalLessonData.seedAllLessonProgressIfMissing(applicationContext)
        }
        
        // Eğer uygulama çevrimdışıysa, doğrudan offline fragment'ı göster.
        if (!isOnline()) {
            logFirstTutorial("onCreate.route", "offline -> OfflineFragment")
            showOfflineFragment()
        } else if (!openedFromChatNotification) {
            val preparedDestination = intent?.getStringExtra(EXTRA_START_DESTINATION)
            when {
                preparedDestination == START_DESTINATION_MAP -> {
                    logFirstTutorial("onCreate.route", "prepared=MAP -> MapFragment only")
                    supportFragmentManager.beginTransaction().apply {
                        replace(R.id.fragmentContainerID, PartSelectionFragment())
                        addToBackStack(null)
                        commit()
                    }
                }
                preparedDestination == START_DESTINATION_TUTORIAL -> {
                    logFirstTutorial("onCreate.route", "prepared=TUTORIAL -> showFirstTutorialFromPreparedDataOrLoad")
                    showFirstTutorialFromPreparedDataOrLoad()
                }
                else -> {
                    logFirstTutorial("onCreate.route", "prepared=null -> fallback auth check")
                    // Tek şart: bu cihazda daha önce hesap açıldı mı. Girişli kullanıcıda
                    // zaten true döner, yani ayrı bir dal gerekmiyor.
                    val hadAccount = DeviceAccountStore.hasEverHadAccount(this)
                    if (hadAccount) {
                        logFirstTutorial("onCreate.route", "account_ever_created=true -> Map only")
                        supportFragmentManager.beginTransaction().apply {
                            replace(R.id.fragmentContainerID, PartSelectionFragment())
                            addToBackStack(null)
                            commit()
                        }
                    } else {
                        logFirstTutorial("onCreate.route", "account_ever_created=false -> showFirstTutorial")
                        showFirstTutorial()
                    }
                }
            }
        } else {
            logFirstTutorial("onCreate.route", "skipped startup routing (chat notification)")
        }
        binding.fragmentContainerID.post {
            Log.d("MainActivity", "post -> handleOpenQuestionIdFromIntent() called")
            handleOpenQuestionIdFromIntent()
            handleDebugIntent()
        }
        // Sistem çubuğu renklerini message_topbar ile eşitle
        window.statusBarColor = ContextCompat.getColor(this, R.color.background_color)
        window.navigationBarColor = ContextCompat.getColor(this, R.color.background_color)
        binding.bottomNavigationID.apply {
            itemIconTintList = null
            elevation = 0f
            // Material style overlay/tint kaynaklı açılmayı engelle
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.background_color))
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(this@MainActivity, R.color.background_color)
            )
            itemRippleColor = android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
        }
        refreshProfileNavIcon()
        applySobiTab()
        // Üst panelin altındaki çizgi, panel görünürlüğü nereden değişirse değişsin eşitlensin.
        binding.root.viewTreeObserver.addOnGlobalLayoutListener { syncCurrencyPanelDivider() }

        // Geri tuşu: Sadece kökte (geri gidilecek ekran yokken) çift basınca çıkış; yoksa bir önceki ekrana dön
        val backCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (supportFragmentManager.findFragmentByTag(SeasonLeaderboardRewardGateFragment.TAG) != null) {
                    return
                }
                // 1) CreateQuestion akışındayken geri tuşu:
                //    - Eğer öğretmen seçim akışından dönülmüş CreateQuestion ise:
                //      onTeacherCreateQuestionDismissedByBack() + fragment'i gerçekten kapat.
                //    - Diğer CreateQuestion durumlarında sadece fragment'i kapat (backButton ile aynı).
                val createQuestionOverlay = liveOverlayIn(R.id.createQuestionOverlayContainer) as? CreateQuestionFragment
                val createQuestionAbacus = liveOverlayIn(R.id.abacusFragmentContainer) as? CreateQuestionFragment
                if (createQuestionOverlay != null || createQuestionAbacus != null) {
                    val fragment = createQuestionOverlay ?: createQuestionAbacus
                    if (fragment?.isStudentSendingInProgress() == true) {
                        return
                    }
                    val fromTeacherSelectionBack =
                        fragment?.arguments?.getBoolean(CreateQuestionFragment.ARG_FROM_TEACHER_SELECTION_BACK, false) == true
                    if (fromTeacherSelectionBack) {
                        // Öğretmen seçim akışından dönüyorsa özel temizliği yap
                        onTeacherCreateQuestionDismissedByBack()
                    }
                    // Her iki durumda da CreateQuestion fragment'ini kapat (overlay veya abacus)
                    supportFragmentManager.popBackStack()
                    return
                }

                // 2) Öğretmen CreateQuestion'dan gelip soru seçme modundaysa (NotificationFragment + pending medya),
                //    sistem geri tuşu hiçbir şey yapmasın; çıkış sadece bar'daki teacherSendBackButton ile olsun.
                val currentFragment = supportFragmentManager.findFragmentById(R.id.fragmentContainerID)
                if (teacherPendingMediaPath != null && currentFragment is NotificationFragment) {
                    return
                }

                // 3) Kökte değilsek normal backstack davranışı
                val current = supportFragmentManager.findFragmentById(R.id.fragmentContainerID)
                val atRoot = supportFragmentManager.backStackEntryCount <= 1 && current is PartSelectionFragment
                if (!atRoot) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    return
                }
                val now = System.currentTimeMillis()
                if (now - lastBackPressTime < backPressToExitMillis) {
                    finish()
                } else {
                    lastBackPressTime = now
                    Toast.makeText(this@MainActivity, appString(R.string.ui_cikmak_icin_tekrar_bas), Toast.LENGTH_SHORT).show()
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, backCallback)
        supportFragmentManager.addOnBackStackChangedListener {
            val current = supportFragmentManager.findFragmentById(R.id.fragmentContainerID)
            val createQuestionOverlay = liveOverlayIn(R.id.createQuestionOverlayContainer) as? CreateQuestionFragment
            val createQuestionAbacus = liveOverlayIn(R.id.abacusFragmentContainer) as? CreateQuestionFragment
            val createQuestionVisible = createQuestionOverlay != null || createQuestionAbacus != null
            val teacherSelectingQuestion = teacherPendingMediaPath != null && current is NotificationFragment
            val seasonRewardGateVisible =
                supportFragmentManager.findFragmentByTag(SeasonLeaderboardRewardGateFragment.TAG) != null
            backCallback.isEnabled = seasonRewardGateVisible ||
                (current is PartSelectionFragment && supportFragmentManager.backStackEntryCount <= 1) ||
                createQuestionVisible ||
                teacherSelectingQuestion
            binding.root.post { tryShowSeasonLeaderboardRewardGateIfNeeded() }
        }

        // Listener'ları set et
        setupClickListeners()
        binding.fragmentContainerID.post { updateCurrencyPanelVisibility() }

        // Ders overlay'i (abacus/result) kapanınca back stack her zaman değişmez; MapFragment da sürekli resumed
        // kalabilir. Sezon ödül kapısı için bloklayıcı fragment destroy olduğunda yeniden dene.
        seasonLeaderboardGateRetryLifecycleCallbacks =
            object : FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentDestroyed(fm: FragmentManager, f: Fragment) {
                    val cid = fragmentHostContainerIdForSeasonGateRetry(f)
                    val isLessonFlowType = fragmentBlocksSeasonLeaderboardGate(f)
                    val isOverlayHost =
                        cid == R.id.abacusFragmentContainer ||
                            cid == R.id.resultFragmentContainer ||
                            cid == R.id.createQuestionOverlayContainer
                    val isMainFm = fm === supportFragmentManager
                    if (!isLessonFlowType) return
                    // [f.id] yerine [containerId]: LessonResult gibi replace(container, …) ile gelenlerde id yanlış kalabiliyordu.
                    if (!isOverlayHost && !isMainFm) return
                    binding.root.post {
                        if (f is CreateQuestionFragment) {
                            maybeRequestSeasonGateAfterQuestionFlowStep()
                            return@post
                        }
                        if (f is QuestionMediaPickerDialogFragment) {
                            maybeRequestSeasonGateAfterQuestionFlowStep()
                            return@post
                        }
                        if (f is ChestResult || f is ChestFragment || f is MissionChestRewardFragment) {
                            if (claimPathScheduledSeasonGate) {
                                claimPathScheduledSeasonGate = false
                                // Claim yolu: reconcile + notifyVisible gerekli (yalnızca sezon kapısı yetmez).
                                scheduleSeasonGateAfterAbacusOverlayDismissed()
                            } else {
                                scheduleSeasonGateAfterAbacusOverlayDismissed()
                            }
                            return@post
                        }
                        if (forcingAbacusOverlayDismissForSeasonGate) {
                            requestSeasonLeaderboardRewardGateIfPending()
                            return@post
                        }
                        scheduleSeasonGateAfterAbacusOverlayDismissed()
                    }
                }
            }
        supportFragmentManager.registerFragmentLifecycleCallbacks(
            seasonLeaderboardGateRetryLifecycleCallbacks!!,
            true,
        )
    }

    /**
     * İlk açılışta TutorialFragment'ı gösterir
     */
    private fun showFirstTutorial() {
        logFirstTutorial("showFirstTutorial", "initialize partId=4")
        GlobalLessonData.globalPartId = 1
        GlobalLessonData.initialize(this, 1) {
            val item = GlobalLessonData.getLessonItem(1)
            if (item == null) {
                logFirstTutorial(
                    "showFirstTutorial.ABORT",
                    "getLessonItem(1)=null items=${GlobalLessonData.lessonItems.size}",
                )
                return@initialize
            }
            logFirstTutorial(
                "showFirstTutorial.ready",
                "tutorialNumber=${item.tutorialNumber} title=${item.title.take(40)}",
            )
            renderFirstTutorial(item)
        }
    }

    private fun showFirstTutorialFromPreparedDataOrLoad() {
        val preparedItem = GlobalLessonData.getLessonItem(1)
        logFirstTutorial(
            "showFirstTutorialFromPrepared",
            "preparedItem=${preparedItem != null} lessonItems=${GlobalLessonData.lessonItems.size}",
        )
        if (preparedItem == null) {
            val immediateItem = GlobalLessonData.createLessonItems(1).getOrNull(1)
            if (immediateItem != null) {
                logFirstTutorial(
                    "showFirstTutorialFromPrepared",
                    "template fallback tutorialNumber=${immediateItem.tutorialNumber}",
                )
                renderFirstTutorial(immediateItem)
            } else {
                logFirstTutorial("showFirstTutorialFromPrepared", "template null -> showFirstTutorial()")
                showFirstTutorial()
            }
            return
        }
        renderFirstTutorial(preparedItem)
    }

    private fun renderFirstTutorial(item: LessonItem) {
        firstTutorialOverlayBootstrapActive = true
        logFirstTutorial(
            "renderFirstTutorial.START",
            "tutorialNumber=${item.tutorialNumber} ${overlaySnapshot("renderBefore")}",
        )
        item.mapFragmentIndex?.let { index -> GlobalValues.mapFragmentStepIndex = index }
        item.startStepNumber?.let { step -> GlobalValues.lessonStep = step }

        val mapFragment = MapFragment()
        supportFragmentManager.beginTransaction()
            .add(R.id.fragmentContainerID, mapFragment)
            .addToBackStack(null)
            .commit()
        logFirstTutorial("renderFirstTutorial", "MapFragment committed")

        binding.abacusFragmentContainer.visibility = View.VISIBLE
        supportFragmentManager.beginTransaction()
            .replace(R.id.abacusFragmentContainer, TutorialFragment.newInstance(item.tutorialNumber))
            .addToBackStack(null)
            .commit()
        logFirstTutorial(
            "renderFirstTutorial.END",
            overlaySnapshot("renderAfterCommit"),
        )
        binding.root.post {
            firstTutorialOverlayBootstrapActive = false
            logFirstTutorial(
                "renderFirstTutorial.post",
                overlaySnapshot("renderAfterPost"),
            )
        }
    }
    
    /**
     * Click listener'ları set eder (GuidePanel kapandıktan sonra yeniden aktif etmek için)
     */
    fun setupClickListeners() {
        binding.bottomNavigationID.setOnItemSelectedListener {
            bounceBottomNavIcon(it.itemId)
            requireOnlineAndLoggedInOrLogin {
                closeBottomSheet()
                val currentFragment = supportFragmentManager.findFragmentById(R.id.fragmentContainerID)
                when (it.itemId) {
                    R.id.map -> {
                        if (currentFragment is PartSelectionFragment) return@requireOnlineAndLoggedInOrLogin
                        if (currentFragment is MapFragment) {
                            supportFragmentManager.popBackStack("part_map", androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
                            binding.lessonPartBackButton.visibility = View.GONE
                            return@requireOnlineAndLoggedInOrLogin
                        }
                        
                        var hasPartMap = false
                        for (i in 0 until supportFragmentManager.backStackEntryCount) {
                            if (supportFragmentManager.getBackStackEntryAt(i).name == "part_map") {
                                hasPartMap = true
                                break
                            }
                        }
                        
                        if (hasPartMap && GlobalLessonData.globalPartId != 9) {
                            supportFragmentManager.popBackStackImmediate("part_map", 0)
                            binding.lessonPartBackButton.visibility = View.VISIBLE
                            binding.currencyPanel.visibility = View.VISIBLE
                        } else {
                            if (hasPartMap) {
                                supportFragmentManager.popBackStackImmediate("part_map", androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
                                binding.lessonPartBackButton.visibility = View.GONE
                                binding.currencyPanel.visibility = View.VISIBLE
                            } else {
                                changeFragment(PartSelectionFragment())
                            }
                        }
                    }
                    // İki sekme de TasksFragment, yalnızca modu farklı (gerekçe: TasksFragment.MODE_MISSIONS).
                    R.id.tasks ->
                        if (currentFragment is TasksFragment && !currentFragment.isCupTab) return@requireOnlineAndLoggedInOrLogin
                        else changeFragment(TasksFragment.newInstance(TasksFragment.MODE_MISSIONS))
                    R.id.explore ->
                        if (currentFragment is TasksFragment && currentFragment.isCupTab) return@requireOnlineAndLoggedInOrLogin
                        else changeFragment(TasksFragment.newInstance(TasksFragment.MODE_CUP))
                    R.id.profile ->
                        if (currentFragment is ProfileFragment) return@requireOnlineAndLoggedInOrLogin
                        else changeFragment(ProfileFragment())
                    R.id.shop ->
                        if (currentFragment is AbacusCustomizationFragment) return@requireOnlineAndLoggedInOrLogin
                        else changeFragment(AbacusCustomizationFragment())
                    // Öğrencide (danışma kapalıyken) bu sekme Sobi: bkz. applySobiTab.
                    R.id.notification -> if (sobiTabActive) {
                        if (currentFragment is SobiChatFragment) return@requireOnlineAndLoggedInOrLogin
                        changeFragment(SobiChatFragment())
                    } else if (isTeacherClassesTab()) {
                        if (currentFragment is TeacherClassesFragment) return@requireOnlineAndLoggedInOrLogin
                        changeFragment(TeacherClassesFragment.newAsTab())
                    } else {
                        if (currentFragment is NotificationFragment) return@requireOnlineAndLoggedInOrLogin
                        // CreateQuestion'dan Gönder ile açılan seçim modu fragment'ı üzerine yazma
                        if (teacherPendingMediaPath != null) return@requireOnlineAndLoggedInOrLogin
                        changeFragment(NotificationFragment())
                    }
                }
            }
            true
        }
        
        // Can sayacına uzun basınca canı sıfırlayan test kısayolu — SADECE debug derlemesinde.
        //
        // Release'de de açıktı ve yıkıcıydı: useEnergy() sunucuya spendEnergy çağrısı gönderip
        // energy_full_time'ı yetkili olarak ileri itiyor, yani geri alınamıyor. Çocuklar ekranda
        // gördükleri her şeye uzun basar; Free planda tek bir kazayla 50 dakikalık oyun hakkı
        // gidiyordu. Üstelik bu, enerjinin gelir kaldıracı olduğu bir üründe kullanıcıya
        // "uygulama canımı yedi" dedirtecek türden bir hata.
        //
        // BuildConfig.DEBUG derleme zamanı sabiti olduğu için blok release APK'sinde hiç yer
        // almaz; çalışma zamanı kontrolü (FLAG_DEBUGGABLE) kodu APK'de bırakırdı.
        if (BuildConfig.DEBUG) {
            binding.energyText.setOnLongClickListener {
                energyManager.useEnergy(energyManager.getCurrentEnergy())
                true
            }
        }

        // lessonPartBackButton: MapFragment'i kapat, PartSelectionFragment'e dön
        binding.lessonPartBackButton.setOnClickListener {
            val fm = supportFragmentManager
            // İçinde ne kadar hayalet lesson kaydı birikmiş olursa olsun, "part_map" (MapFragment) işlemini ve üstündekileri tamamen temizle.
            fm.popBackStack("part_map", FragmentManager.POP_BACK_STACK_INCLUSIVE)
            binding.lessonPartBackButton.visibility = View.GONE
        }
        
        // Currency panel tıklamaları — ShopFragment aç
        val openShop = View.OnClickListener { openShopFragment(entrySource = ShopFunnel.ENTRY_TOP_BAR) }
        binding.energyText.setOnClickListener(openShop)
        binding.energyIcon.setOnClickListener(openShop)
        binding.diamondID.setOnClickListener(openShop)
        binding.currencyText.setOnClickListener(openShop)
        binding.keyIcon.setOnClickListener(openShop)
        binding.keyText.setOnClickListener(openShop)
        // Kredi göstergesi Sobi kredisi: mağaza doğrudan Sobi paketlerinde açılsın.
        val openSobiCredits = View.OnClickListener {
            openShopFragment(focusSobiCredits = true, entrySource = ShopFunnel.ENTRY_SOBI_CREDITS)
        }
        binding.creditIcon.setOnClickListener(openSobiCredits)
        binding.creditText.setOnClickListener(openSobiCredits)

        // Alev: seri ekranını aç. Üst bardaki diğer göstergeler mağazaya gidiyor, bu
        // gitmiyor — seri bir bakiye değil, kendi ekranı var.
        binding.streakContainer.setOnClickListener { openStreakFragment() }
    }

    /**
     * currencyPanelDivider yalnızca üstte bir panel (currencyPanel ya da teacherSendTopBar)
     * varken görünür. Çizgi bu panellerin alt kenarına bağlı; ikisi de gizliyken (mağaza,
     * ayarlar, abaküs özelleştirme, bildirimler, profil...) en üste kayıp durum çubuğunun hemen
     * altında ayıracak bir şey olmayan bir çizgi olarak kalıyordu.
     *
     * Paneller birçok yerden (MainActivity, ders ve harita kodu) açılıp kapandığı için her
     * düzende (global layout) bakılıyor; görünürlük değişikliği zaten yeni bir düzen tetikliyor.
     */
    private fun syncCurrencyPanelDivider() {
        if (!::binding.isInitialized) return
        val hasTopBar = binding.currencyPanel.visibility == View.VISIBLE ||
            binding.teacherSendTopBar.visibility == View.VISIBLE
        val target = if (hasTopBar) View.VISIBLE else View.GONE
        if (binding.currencyPanelDivider.visibility != target) binding.currencyPanelDivider.visibility = target
    }

    /**
     * Telefonun durum çubuğunu (saat, pil) [color]'a boyar; null eski hâline döndürür. Profil,
     * avatarın arka plan rengini en üste kadar uzatmak için kullanıyor.
     *
     * Kök görünüm fitsSystemWindows ile durum çubuğu kadar aşağıdan başlıyor ve uygulama kenardan
     * kenara (enableEdgeToEdge) çizildiği için şerit şeffaf. Android 15+ window.statusBarColor'ı
     * yok saydığından şeridin arkasına renkli bir görünüm konuyor; eski sürümlerde ikisi de
     * aynı rengi veriyor. İkonlar zemine göre koyu ya da açık. (Şeridin altındaki çizgi
     * currencyPanelDivider; üst panel yokken zaten gizli, bkz. [syncCurrencyPanelDivider].)
     */
    fun setStatusBarTint(color: Int?) {
        val content = findViewById<android.widget.FrameLayout>(android.R.id.content) ?: return
        var strip = content.findViewWithTag<View>(STATUS_BAR_TINT_TAG)
        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        if (color == null) {
            strip?.visibility = View.GONE
            window.statusBarColor = ContextCompat.getColor(this, R.color.background_color)
            controller.isAppearanceLightStatusBars = false
            return
        }
        if (strip == null) {
            strip = View(this).apply { tag = STATUS_BAR_TINT_TAG }
            content.addView(
                strip,
                android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, android.view.Gravity.TOP),
            )
        }
        val top = ViewCompat.getRootWindowInsets(binding.root)
            ?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
        strip.layoutParams = strip.layoutParams.apply { height = top }
        strip.setBackgroundColor(color)
        strip.visibility = View.VISIBLE
        window.statusBarColor = color
        controller.isAppearanceLightStatusBars = androidx.core.graphics.ColorUtils.calculateLuminance(color) > 0.5
    }

    /**
     * Alt bardaki profil sekmesinin ikonu kullanıcının avatarı. Avatar kaydedildiğinde
     * (AvatarCustomFragment) ve Firestore'dan farklı bir avatar geldiğinde yeniden çiziliyor.
     */
    fun refreshProfileNavIcon() {
        val sizePx = resources.getDimensionPixelSize(R.dimen.main_bottom_nav_icon_size)
        val bitmap = AvatarView.toBitmap(this, AvatarStore.loadActive(this), sizePx * 2)
        binding.bottomNavigationID.menu.findItem(R.id.profile)?.icon =
            android.graphics.drawable.BitmapDrawable(resources, bitmap)
    }

    /**
     * Sobi'nin "… derslerine git" düğmesi: ana ekrana geçip [partId] bölümünün haritasını açar (kilit
     * kuralı ana ekranınki, [PartSelectionFragment.openingPart]). Alt menüde ana sayfa işaretlenir;
     * işaretleme dinleyiciyi tetiklemiyor.
     */
    fun openLessonPart(partId: Int) {
        binding.bottomNavigationID.menu.findItem(R.id.map)?.isChecked = true
        changeFragment(PartSelectionFragment.openingPart(partId))
    }

    /** Sohbet sekmesi şu an Sobi sekmesi mi ([applySobiTab]). */
    private var sobiTabActive = false

    /**
     * Öğrencide eski "Sohbet" (öğretmene soru) sekmesinin yerinde Sobi sekmesi ([SobiChatFragment];
     * kullanıcı kararı 02.11.2026). Menüde yeni öğe yok (alt menü en çok 6 öğe alıyor, 6'sı dolu):
     * aynı öğenin simgesi Sobi'nin kafası olur ve dokununca Sobi açılır. Öğretmen gelen soruları bu
     * sekmeden cevapladığı için öğretmende eski ekran kalıyor; [TeacherQuestionsFeature.ENABLED]
     * açılırsa öğrencide de geri geliyor. [role]: users belgesindeki rol (yoksa son bilinen).
     */
    /**
     * Öğretmende sohbet sekmesi doğrudan Sınıflarım ([TeacherClassesFragment]; kullanıcı kararı 19.11.2026):
     * soru gönderme (ekran kaydı) yapısı kullanılmıyor, havuz/sohbet/rapor sekmeleri boş kalıyordu.
     * Onay bekleyen öğretmen eski ekranda kalıyor: "onayın bekleniyor" ve destek düğmesi orada
     * (sınıf açmak zaten onay ve kurs bağlantısı istiyor). [TeacherQuestionsFeature.ENABLED] açılırsa
     * öğretmen yine eski ekrana döner; Sınıflarım oradaki düğmeden açılır.
     */
    private fun isTeacherClassesTab(): Boolean =
        !TeacherQuestionsFeature.ENABLED && isApprovedTeacher()

    private fun applySobiTab(role: String = authManager.getCurrentUserType()) {
        sobiTabActive = !TeacherQuestionsFeature.ENABLED && role != AuthManager.ROLE_TEACHER
        val item = binding.bottomNavigationID.menu.findItem(R.id.notification) ?: return
        if (sobiTabActive) {
            val sizePx = resources.getDimensionPixelSize(R.dimen.main_bottom_nav_icon_size)
            item.icon = android.graphics.drawable.BitmapDrawable(resources, SobiHeadView.toBitmap(this, sizePx * 2))
            androidx.core.view.MenuItemCompat.setContentDescription(item, getString(R.string.sobi_tab_title))
        } else if (role == AuthManager.ROLE_TEACHER && !TeacherQuestionsFeature.ENABLED) {
            // Öğretmende sekme Sınıflarım ([isTeacherClassesTab]); onay bekleyen öğretmende de aynı simge.
            item.setIcon(R.drawable.class_ic)
            androidx.core.view.MenuItemCompat.setContentDescription(item, appString(R.string.class_list_title))
        } else {
            item.setIcon(R.drawable.chat_pair_ic)
            androidx.core.view.MenuItemCompat.setContentDescription(item, null)
        }
    }

    /**
     * Alt barda seçilen sekmenin ikonunu kısa bir zıplatma ile büyütüp geri bırakır ve hafif
     * titreşim verir. Seçili kutu (bottom_nav_item_bg) tek başına sessiz kalıyordu; geçişin
     * "hissedilmesini" bu hareket sağlıyor.
     */
    private fun bounceBottomNavIcon(itemId: Int) {
        val itemView = binding.bottomNavigationID.findViewById<View>(itemId) ?: return
        val icon = itemView.findViewById<View>(com.google.android.material.R.id.navigation_bar_item_icon_view)
            ?: return
        Haptics.click(itemView)
        icon.animate().cancel()
        icon.scaleX = 0.85f
        icon.scaleY = 0.85f
        icon.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(280)
            .setInterpolator(android.view.animation.OvershootInterpolator(3f))
            .start()
    }

    fun setBottomPanelEnabled(enabled: Boolean) {
        binding.bottomPanelOverlay.visibility = if (enabled) View.GONE else View.VISIBLE
        binding.bottomNavigationID.isEnabled = enabled
        binding.bottomNavigationID.alpha = if (enabled) 1f else 0.6f
        val menu = binding.bottomNavigationID.menu
        for (i in 0 until menu.size()) {
            menu.getItem(i).isEnabled = enabled
        }
    }

    /**
     * [fragmentContainerID] içindeki MapFragment kökündeki soru sor butonu.
     * Sandık / sonuç akışında tıklamayı keser; açılınca kayıt devam ediyorsa yine kapalı kalır.
     */
    fun setMapFragmentAskQuestionInteractionBlocked(blocked: Boolean) {
        binding.fragmentContainerID.findViewById<View>(R.id.askQuestionButton)?.apply {
            if (blocked) {
                isEnabled = false
                isClickable = false
                isFocusable = false
                setOnTouchListener { _, _ -> true }
            } else {
                val allow = !isQuestionRecordingInProgress()
                isEnabled = allow
                isClickable = allow
                isFocusable = allow
                setOnTouchListener(null)
                alpha = if (allow) 1f else 0.5f
            }
        }
    }

    /**
     * Soru sorma akışını başlatır (Abacus, Tutorial, Map gibi her yerden kullanılır).
     * @param containerId CreateQuestionFragment'ın açılacağı container (R.id.abacusFragmentContainer veya R.id.fragmentContainerID)
     * @param viewToCapture Ekran görüntüsü alınacak view (fragment root); kamera seçilince bu view capture edilir
     */
    /** Video kaydı (soru için) başlatıldığında true; overlay kapanınca false. Butonlar bu sürede tıklanmaz. */
    private var isQuestionRecordingInProgress = false

    fun isQuestionRecordingInProgress(): Boolean = isQuestionRecordingInProgress

    /** Öğretmen, CreateQuestion'dan Gönder ile NotificationFragment'te soru seçme modundaysa true.
     *  abacusFragmentContainer bu sürede gizlense de içindeki fragment (Abacus/AbacusPractice) canlı
     *  kalıp kendi geri tuşu callback'ini tetikleyebiliyor; bu callback'ler geri tuşunu yutmak için
     *  bunu kontrol ediyor. */
    fun isTeacherSelectingQuestionToSend(): Boolean = teacherPendingMediaPath != null

    fun startQuestionFlow(containerId: Int, viewToCapture: () -> View?) {
        if (isQuestionRecordingInProgress) return
        if (supportFragmentManager.findFragmentByTag(QuestionMediaPickerDialogFragment.TAG) != null) return
        supportFragmentManager.setFragmentResultListener(
            QuestionMediaPickerDialogFragment.REQUEST_KEY,
            this
        ) { _, result ->
            when (result.getString(QuestionMediaPickerDialogFragment.RESULT_PICK)) {
                QuestionMediaPickerDialogFragment.PICK_CAMERA -> {
                    val view = viewToCapture()
                    if (view != null) {
                        view.post { captureViewAndOpenCreateQuestion(view, containerId) }
                    } else {
                        Toast.makeText(this, appString(R.string.ui_goruntu_alinamadi), Toast.LENGTH_SHORT).show()
                    }
                }
                QuestionMediaPickerDialogFragment.PICK_VIDEO -> requestQuestionScreenRecording(containerId)
            }
        }
        QuestionMediaPickerDialogFragment()
            .show(supportFragmentManager, QuestionMediaPickerDialogFragment.TAG)
    }

    private fun captureViewAndOpenCreateQuestion(view: View, containerId: Int) {
        if (view.width == 0 || view.height == 0) {
            view.post { captureViewAndOpenCreateQuestion(view, containerId) }
            return
        }
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        view.draw(canvas)
        val file = File(cacheDir, "question_screenshot_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out) }
        bitmap.recycle()
        openCreateQuestionInOverlay(file.absolutePath, forVideo = false)
    }

    /** CreateQuestionFragment'ı overlay'de açar. fromTeacherSelectionBack=true ise fragment back ile kapanınca nav/tab eski haline döner. */
    private fun openCreateQuestionInOverlay(path: String, forVideo: Boolean, description: String? = null, fromTeacherSelectionBack: Boolean = false) {
        binding.createQuestionOverlayContainer.visibility = View.VISIBLE
        val fragment = if (forVideo) CreateQuestionFragment.newInstanceForVideo(path) else CreateQuestionFragment.newInstance(path)
        val isTeacher = authManager.getCurrentUserType() == AuthManager.ROLE_TEACHER
        fragment.arguments = (fragment.arguments ?: Bundle()).apply {
            putBoolean(CreateQuestionFragment.ARG_IS_TEACHER, isTeacher)
            description?.let { putString(CreateQuestionFragment.ARG_DESCRIPTION, it) }
            putBoolean(CreateQuestionFragment.ARG_FROM_TEACHER_SELECTION_BACK, fromTeacherSelectionBack)
        }
        supportFragmentManager.beginTransaction()
            .replace(R.id.createQuestionOverlayContainer, fragment)
            .addToBackStack(null)
            .commit()
    }

    /**
     * Öğretmen CreateQuestionFragment'ta Gönder'e bastığında çağrılır.
     * Yeni soru oluşturmak yerine, NotificationFragment'in öğretmen sohbetler sekmesinde seçim modu başlatılır.
     */
    fun onTeacherSubmitQuestionMedia(mediaType: String, mediaPath: String, description: String?) {
        // 1) Pending medya bilgisini sakla
        teacherPendingMediaType = mediaType
        teacherPendingMediaPath = mediaPath
        teacherPendingDescription = description
        teacherSelectedQuestionId = null
        teacherSelectedQuestionTitle = null
        teacherSelectedQuestionStudentUid = null

        // 2) Alt panel + geri butonu; soru seçilirken alt navigasyon gizlensin
        binding.teacherSendToQuestionBar.visibility = View.VISIBLE
        binding.teacherSendTopBar.visibility = View.VISIBLE
        binding.teacherSendBackButton.visibility = View.VISIBLE
        binding.bottomNavigationID.visibility = View.GONE

        // Abaküs/ders pratik ekranı (abacusFragmentContainer) tüm ekranı kaplayıp tıklamaları yuttuğu için,
        // altta açılacak NotificationFragment + seçim barını görünmez kılıyordu. Geçici olarak kapat.
        teacherPendingAbacusContainerWasVisible = binding.abacusFragmentContainer.visibility == View.VISIBLE
        binding.abacusFragmentContainer.visibility = View.GONE
        binding.teacherSendQuestionTitle.text = ""
        binding.teacherSendButton.isEnabled = false
        binding.teacherSendButton.alpha = 0.5f
        binding.teacherSendButton.setOnClickListener {
            handleTeacherSendToSelectedQuestion()
        }
        binding.teacherSendBackButton.setOnClickListener {
            onTeacherSelectionBackFromNotification()
        }

        // 3) CreateQuestion overlay'ini kapat (varsa)
        liveOverlayIn(R.id.createQuestionOverlayContainer)?.let {
            supportFragmentManager.popBackStackImmediate()
        }
        binding.createQuestionOverlayContainer.visibility = View.GONE

        // 4) NotificationFragment'i öğretmen sohbetler sekmesinde, selection mode açık olacak şekilde aç
        val fragment = NotificationFragment.newWithTeacherSelection(
            mediaType = mediaType,
            mediaPath = mediaPath,
            description = description
        )
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainerID, fragment)
            .addToBackStack(null)
            .commit()
        // Transaction uygulansın ki bottom nav listener tetiklendiğinde container'da zaten bu fragment olsun
        supportFragmentManager.executePendingTransactions()
        binding.bottomNavigationID.selectedItemId = R.id.notification
    }

    /**
     * NotificationFragment'te bir sohbet seçildiğinde çağrılır.
     * Seçilen soru alt panelde gösterilir ve send butonu aktifleşir.
     */
    fun onTeacherChatSelectedFromNotification(questionId: String, title: String, studentUid: String) {
        teacherSelectedQuestionId = questionId
        teacherSelectedQuestionTitle = title
        teacherSelectedQuestionStudentUid = studentUid
        binding.teacherSendQuestionTitle.text = title
        binding.teacherSendButton.isEnabled = true
        binding.teacherSendButton.alpha = 1f
    }

    /**
     * Alt paneldeki back (ic_back_arrow) tıklandığında çağrılır.
     * CreateQuestionFragment'a dönülür; açıklama vs. düzenlenip tekrar gönderilebilir.
     */
    fun onTeacherSelectionBackFromNotification() {
        (supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? NotificationFragment)
            ?.exitTeacherSelectionMode()

        binding.teacherSendToQuestionBar.visibility = View.GONE
        binding.teacherSendTopBar.visibility = View.GONE
        binding.teacherSendBackButton.visibility = View.GONE
        binding.bottomNavigationID.visibility = View.VISIBLE
        teacherSelectedQuestionId = null
        teacherSelectedQuestionTitle = null
        teacherSelectedQuestionStudentUid = null

        // CreateQuestion'a geri dön (medya ve açıklama korunur, düzenlenebilir)
        val mediaPath = teacherPendingMediaPath
        val mediaType = teacherPendingMediaType
        val description = teacherPendingDescription
        if (!mediaPath.isNullOrEmpty() && !mediaType.isNullOrEmpty()) {
            val forVideo = mediaType == StudentQuestion.MEDIA_TYPE_VIDEO
            openCreateQuestionInOverlay(mediaPath, forVideo, description, fromTeacherSelectionBack = true)
        }
    }

    /** CreateQuestionFragment (öğretmen geri dönüşünden açılmış) back ile kapatıldığında: state temizle, nav ve tab eski haline getir. */
    fun onTeacherCreateQuestionDismissedByBack() {
        teacherPendingMediaPath?.let { path -> runCatching { File(path).takeIf { it.exists() }?.delete() } }
        teacherPendingMediaType = null
        teacherPendingMediaPath = null
        teacherPendingDescription = null
        teacherSelectedQuestionId = null
        teacherSelectedQuestionTitle = null
        teacherSelectedQuestionStudentUid = null
        binding.teacherSendToQuestionBar.visibility = View.GONE
        binding.teacherSendTopBar.visibility = View.GONE
        binding.teacherSendBackButton.visibility = View.GONE
        binding.bottomNavigationID.visibility = View.VISIBLE
        if (teacherPendingAbacusContainerWasVisible) {
            binding.abacusFragmentContainer.visibility = View.VISIBLE
        }
        teacherPendingAbacusContainerWasVisible = false
        (supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? NotificationFragment)?.exitTeacherSelectionMode()
    }

    private fun handleTeacherSendToSelectedQuestion() {
        val questionId = teacherSelectedQuestionId
        val mediaType = teacherPendingMediaType
        val mediaPath = teacherPendingMediaPath
        val description = teacherPendingDescription
        val studentUid = teacherSelectedQuestionStudentUid
        // studentUid olmadan gönderilirse servis gönderenin (öğretmenin) uid'sini metadata'ya yazar
        // ve storage.rules öğrencinin bu medyayı indirmesini reddeder.
        if (questionId.isNullOrEmpty() || mediaType.isNullOrEmpty() || mediaPath.isNullOrEmpty() || studentUid.isNullOrEmpty()) {
            Toast.makeText(this, appString(R.string.ui_lutfen_bir_soru_secin), Toast.LENGTH_SHORT).show()
            return
        }
        val uid = auth.currentUser?.uid
        if (uid.isNullOrEmpty()) {
            Toast.makeText(this, appString(R.string.ui_oturum_acik_degil), Toast.LENGTH_SHORT).show()
            return
        }
        val role = authManager.getCurrentUserType()
        val messageType = if (mediaType == StudentQuestion.MEDIA_TYPE_VIDEO) QuestionMessage.TYPE_VIDEO else QuestionMessage.TYPE_IMAGE

        // 1) Medya mesajını (varsa açıklama ile tek mesaj olarak) kuyruğa al.
        val mediaClientId = "pending_${System.currentTimeMillis()}"

        // QuestionChatFragment bu upload'ı kendisi başlatmadığı için (fragment henüz açık değil),
        // retry meta'sını ve optimistic pending mesajı burada, QuestionChatFragment.startUploadService()
        // ile aynı şekilde kaydediyoruz. Aksi halde: (a) servisin ACTION_UPLOAD_STARTED broadcast'i
        // fragment receiver'ı register olmadan gelirse mesaj sohbette hiç görünmez, (b) upload
        // başarısız olursa ne kullanıcı fark eder ne de "tekrar gönder" seçeneği çalışır.
        GlobalValues.uploadMetaByClientId[mediaClientId] = PendingUploadMeta(
            questionId = questionId,
            type = messageType,
            filePath = mediaPath,
            textContent = null,
            caption = description
        )
        GlobalValues.activeUploadIdsByQuestion.getOrPut(questionId) { mutableSetOf() }.add(mediaClientId)
        GlobalValues.pendingQuestionMessages.getOrPut(questionId) { mutableListOf() }.add(
            QuestionMessage(
                id = mediaClientId,
                senderUid = uid,
                senderRole = role,
                type = messageType,
                textContent = description,
                createdAt = Timestamp.now()
            )
        )

        Intent(this, QuestionUploadForegroundService::class.java).apply {
            putExtra(QuestionUploadForegroundService.KEY_QUESTION_ID, questionId)
            putExtra(QuestionUploadForegroundService.KEY_TYPE, messageType)
            putExtra(QuestionUploadForegroundService.KEY_CLIENT_ID, mediaClientId)
            putExtra(QuestionUploadForegroundService.KEY_SENDER_UID, uid)
            putExtra(QuestionUploadForegroundService.KEY_SENDER_ROLE, role)
            putExtra(QuestionUploadForegroundService.KEY_STUDENT_UID, studentUid)
            putExtra(QuestionUploadForegroundService.KEY_FILE_PATH, mediaPath)
            if (!description.isNullOrBlank()) {
                putExtra(QuestionUploadForegroundService.KEY_CAPTION, description)
            }
        }.also {
            QuestionUploadForegroundService.start(applicationContext, it)
        }

        // 2) Sohbetin son mesaj zamanını güncelle; aksi halde sohbet listeleri (lastMessageAt'e göre
        // sıralanıyor) bu yeni mesajı yansıtmak için üste taşınmaz.
        firestore.collection("questions").document(questionId)
            .update("lastMessageAt", Timestamp.now())

        // Temizlik: overlay, bar, geri butonu, alt nav tekrar göster, geçici state (dosyayı servis silecek)
        liveOverlayIn(R.id.createQuestionOverlayContainer)?.let {
            supportFragmentManager.popBackStack()
        }
        // NotificationFragment az sonra QuestionChatFragment ile replace edilecek; oradan geri
        // dönüldüğünde (popBackStack) view'ı yeniden oluşturulunca seçim moduna tekrar girmesin
        // diye burada, henüz view'ı yok edilmeden seçim modundan çıkarıyoruz.
        (supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? NotificationFragment)
            ?.exitTeacherSelectionMode()
        binding.teacherSendToQuestionBar.visibility = View.GONE
        binding.teacherSendTopBar.visibility = View.GONE
        binding.teacherSendBackButton.visibility = View.GONE
        binding.bottomNavigationID.visibility = View.VISIBLE
        // abacusFragmentContainer kasıtlı olarak GONE bırakılıyor: kullanıcı artık sohbet ekranına gidiyor,
        // pratik ekranı geri gelirse chat'i (elevation'ı düşük olduğu için) tamamen kaplar.
        teacherPendingAbacusContainerWasVisible = false
        teacherPendingMediaType = null
        teacherPendingMediaPath = null
        teacherPendingDescription = null
        teacherSelectedQuestionId = null
        teacherSelectedQuestionTitle = null
        teacherSelectedQuestionStudentUid = null

        Toast.makeText(this, appString(R.string.ui_sohbete_gonderildi), Toast.LENGTH_SHORT).show()

        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainerID, QuestionChatFragment.newInstance(questionId))
            .addToBackStack(null)
            .commit()
    }

    /** Video kaydı bitince CreateQuestionFragment'ın açılacağı container (soru akışı video seçilince set edilir). */
    private var questionFlowContainerIdForRecording: Int = R.id.abacusFragmentContainer

    /** Video soru akışı: izinler + MediaProjection + 60sn kayıt + overlay. */
    fun requestQuestionScreenRecording(containerId: Int) {
        questionFlowContainerIdForRecording = containerId
        isQuestionRecordingInProgress = true
        setAskQuestionButtonEnabled(false)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        launchMediaProjectionForQuestion()
    }

    private fun launchMediaProjectionForQuestion() {
        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
    }

    private var recordingStartTimeMs: Long = 0L
    private var recordingPausedAtMs: Long = 0L
    private var totalPausedDurationMs: Long = 0L
    private var isRecordingPaused = false
    private var maxRecordingSecForSession = 60

    /** Servis ACTION_RECORDING_STARTED gönderdi mi? Gönderilmezse panel kapatılıp hata gösterilir. */
    private var recordingStartConfirmed = false
    private var recordingStartTimeoutRunnable: Runnable? = null
    /** MediaProjection izni + encoder kurulumu için rahat bir pay; aşılırsa kayıt başlamamıştır. */
    private val RECORDING_START_TIMEOUT_MS = 8_000L

    private fun showRecordingOverlay() {
        recordingStartTimeMs = System.currentTimeMillis()
        totalPausedDurationMs = 0L
        isRecordingPaused = false
        if (recordingOverlayView == null) {
            // Önce çizim overlay'ini (tüm ekranı kaplayan şeffaf view) ekle
            drawingOverlayView = DrawingOverlayView(this).apply {
                visibility = View.GONE
                setDrawingEnabled(false)
            }
            val drawingParams = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
            binding.recordingOverlayContainer.addView(drawingOverlayView, drawingParams)

            // Sonra kayıt barını (üst panel) ekle - ekranın üstünde
            recordingOverlayView = LayoutInflater.from(this)
                .inflate(R.layout.view_recording_overlay, binding.recordingOverlayContainer, false)
            val params = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.TOP }
            binding.recordingOverlayContainer.addView(recordingOverlayView, params)

            // Sol kenara çizim kontrol panelini (çekmece) ekle
            drawingControlsView = LayoutInflater.from(this)
                .inflate(R.layout.view_drawing_controls_overlay, binding.recordingOverlayContainer, false)
            val controlsParams = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
            // Çekmece soldan kayıyor (translationX eksi): Arapçada da solda, içi soldan sağa (overlay layout'u).
            ).apply { gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL }
            binding.recordingOverlayContainer.addView(drawingControlsView, controlsParams)

            binding.recordingOverlayContainer.isClickable = false
            binding.recordingOverlayContainer.setOnTouchListener { _, _ -> false }

            val btnPauseResume =
                recordingOverlayView!!.findViewById<ImageButton>(R.id.recordingBtnPauseResume)
            btnPauseResume.setImageResource(R.drawable.pause_video_ic)
            btnPauseResume.contentDescription = appString(R.string.ui_durdur)
            btnPauseResume.setOnClickListener {
                if (isRecordingPaused) {
                    startService(
                        Intent(
                            this,
                            ScreenRecordingService::class.java
                        ).setAction(ScreenRecordingService.ACTION_RESUME)
                    )
                } else {
                    startService(
                        Intent(
                            this,
                            ScreenRecordingService::class.java
                        ).setAction(ScreenRecordingService.ACTION_PAUSE)
                    )
                }
            }
            recordingOverlayView!!.findViewById<ImageButton>(R.id.recordingBtnSave)
                .setOnClickListener {
                    startService(
                        Intent(
                            this,
                            ScreenRecordingService::class.java
                        ).setAction(ScreenRecordingService.ACTION_STOP_AND_SAVE)
                    )
                }
            recordingOverlayView!!.findViewById<ImageButton>(R.id.recordingBtnCancel)
                .setOnClickListener {
                    startService(
                        Intent(
                            this,
                            ScreenRecordingService::class.java
                        ).setAction(ScreenRecordingService.ACTION_STOP_AND_DISCARD)
                    )
                    hideRecordingOverlay()
                }

            // Çizim kontrollerini bağla (ekranın solunda çekmece olarak)
            val drawerRoot =
                drawingControlsView!!.findViewById<View>(R.id.drawingControlsRoot)
            val drawerButton =
                drawingControlsView!!.findViewById<View>(R.id.drawerButton)
            val drawerButtonIcon =
                drawingControlsView!!.findViewById<android.widget.ImageView>(R.id.drawerButtonIcon)
            val pencilButton =
                drawingControlsView!!.findViewById<ImageButton>(R.id.pencilButton)
            val colorStrip =
                drawingControlsView!!.findViewById<DrawingColorStripView>(R.id.colorStrip)
            val undoButton =
                drawingControlsView!!.findViewById<ImageButton>(R.id.undoButton)
            val strokeWidthSeekBar =
                drawingControlsView!!.findViewById<VerticalSliderView>(R.id.strokeWidthSeekBar)
            val strokePreview =
                drawingControlsView!!.findViewById<StrokePreviewView>(R.id.strokePreview)

            // Panel başlangıçta kapalı olsun: tüm kartı (handle + panel) sola it,
            // drawerButton ekran kenarında, panel ise dışında kalsın.
            val panel =
                drawingControlsView!!.findViewById<View>(R.id.drawingControlsContainer)
            // İlk frame'de "açık görünüp sonra kapanma" flash'ını engelle: ölçüm bitene kadar gizle.
            drawerRoot.visibility = View.INVISIBLE
            drawerRoot.post {
                isDrawingPanelOpen = false
                drawerRoot.translationX = -panel.width.toFloat()
                drawerButtonIcon.rotationY = -180f
                drawerRoot.visibility = View.VISIBLE
            }

            // rotationY 3D dönüşünün belirgin görünmesi için cameraDistance ayarla (px).
            drawerButtonIcon.cameraDistance = 8000f * resources.displayMetrics.density

            drawerButton.setOnClickListener {
                val targetOpen = !isDrawingPanelOpen
                isDrawingPanelOpen = targetOpen
                drawerButtonIcon.animate()
                    .rotationY(if (targetOpen) 0f else -180f)
                    .setDuration(200)
                    .start()
                drawerRoot.animate()
                    .translationX(if (targetOpen) 0f else -panel.width.toFloat())
                    .setDuration(200)
                    .start()
            }

            // Renk seçici: hem kalemin rengini hem de buton görünümünü güncelle
            colorStrip.listener = object : DrawingColorStripView.OnColorSelectedListener {
                override fun onColorSelected(color: Int) {
                    drawingOverlayView?.setStrokeColor(color)
                    // Kullanıcıya seçili rengi göstermek için ikon tint'ini anlık değiştir
                    pencilButton.imageTintList =
                        android.content.res.ColorStateList.valueOf(color)
                    strokePreview.setColor(color)
                }
            }

            // Kalınlık slider'ı: min–max aralığını DrawingOverlayView sabitlerine göre ölçekle
            strokeWidthSeekBar.max = 1000
            // Varsayılan strok kalınlığını ortalara koy (örnek: 40)
            strokeWidthSeekBar.progress = 500
            strokeWidthSeekBar.listener = object : VerticalSliderView.Listener {
                override fun onProgressChanged(progress: Int, fromUser: Boolean) {
                    val fraction = progress / strokeWidthSeekBar.max.toFloat()
                    val width = DrawingOverlayView.MIN_STROKE_WIDTH +
                            fraction * (DrawingOverlayView.MAX_STROKE_WIDTH - DrawingOverlayView.MIN_STROKE_WIDTH)
                    drawingOverlayView?.setStrokeWidth(width)
                    strokePreview.setStrokeWidth(width)
                }

                override fun onStartTrackingTouch() {
                    // Dokunulurken: kalem gizli, önizleme noktası görünür
                    pencilButton.visibility = View.INVISIBLE
                    strokePreview.visibility = View.VISIBLE
                }

                override fun onStopTrackingTouch() {
                    // Dokunma bittiğinde: kalem tekrar görünür, önizleme gizlenir
                    pencilButton.visibility = View.VISIBLE
                    strokePreview.visibility = View.GONE
                }
            }

            // Kalem toggle
            pencilButton.setOnClickListener {
                val enabled = !(pencilButton.isSelected)
                pencilButton.isSelected = enabled
                // Seçili durumda gri yuvarlak arka plan; seçili değilse şeffaf yuvarlak
                if (enabled) {
                    pencilButton.setBackgroundResource(R.drawable.bg_pencil_circle_selected)
                } else {
                    pencilButton.setBackgroundResource(R.drawable.bg_pencil_circle)
                }
                if (enabled) {
                    // Çizim modunu aç: hem mevcut çizimler hem de yeni dokunuşlar aktif olsun
                    drawingOverlayView?.visibility = View.VISIBLE
                    drawingOverlayView?.setDrawingEnabled(true)
                } else {
                    // Çizim modunu kapat: yeni dokunuşları alttaki UI'ya geçir ama
                    // ekrandaki mevcut çizimleri göstermeye devam et.
                    drawingOverlayView?.setDrawingEnabled(false)
                }
            }

            // Undo: tek tıklama son stroke'u siler, uzun basma tümünü temizler
            undoButton.setOnClickListener {
                drawingOverlayView?.undoLastStroke()
            }
            undoButton.setOnLongClickListener {
                drawingOverlayView?.clearAllStrokes()
                true
            }
        } else {
            val btnPauseResume =
                recordingOverlayView!!.findViewById<ImageButton>(R.id.recordingBtnPauseResume)
            btnPauseResume.setImageResource(R.drawable.pause_video_ic)
            btnPauseResume.contentDescription = appString(R.string.ui_durdur)
            isRecordingPaused = false

            // Her yeni kayıtta kalem pasif ve arka plan şeffaf yuvarlak başlasın
            drawingOverlayView?.apply {
                setDrawingEnabled(false)
                visibility = View.GONE
            }
            // Çizim panelini de kapalı konuma ve ikon rotasyonuna sıfırla
            drawingControlsView?.let { rootView ->
                val drawerRoot = rootView.findViewById<View>(R.id.drawingControlsRoot)
                val panel = rootView.findViewById<View>(R.id.drawingControlsContainer)
                val drawerButtonIcon = rootView.findViewById<android.widget.ImageView>(R.id.drawerButtonIcon)
                isDrawingPanelOpen = false
                // Önceki kayıtta açık kalsa bile ilk frame'de flash olmasın.
                drawerRoot.visibility = View.INVISIBLE
                drawerRoot.post {
                    drawerRoot.translationX = -panel.width.toFloat()
                    drawerButtonIcon.rotationY = -180f
                    drawerRoot.visibility = View.VISIBLE
                }
            }
            drawingControlsView?.findViewById<ImageButton>(R.id.pencilButton)?.apply {
                isSelected = false
                visibility = View.VISIBLE
                setBackgroundResource(R.drawable.bg_pencil_circle)
            }
            drawingControlsView?.findViewById<StrokePreviewView>(R.id.strokePreview)?.apply {
                visibility = View.GONE
            }
        }
        binding.recordingOverlayContainer.visibility = View.VISIBLE
        updateRecordingTimerText(0)
        registerRecordingReceiver()
        recordingTimerRunnable = object : Runnable {
            override fun run() {
                val elapsedSec = ((System.currentTimeMillis() - recordingStartTimeMs - totalPausedDurationMs) / 1000).toInt().coerceAtMost(maxRecordingSecForSession)
                updateRecordingTimerText(elapsedSec)
                if (elapsedSec < maxRecordingSecForSession && !isRecordingPaused) recordingHandler.postDelayed(this, 1000L)
            }
        }
        recordingHandler.postDelayed(recordingTimerRunnable!!, 1000L)
        setQuitButtonEnabled(false)
        setAskQuestionButtonEnabled(false)
    }

    /**
     * Kayıt yayınlarının alıcısını kurar. Servis başlatılmadan ÖNCE çağrılır: servis daha
     * ilk saniyede patlarsa (startForeground / encoder hatası) gönderdiği RECORDING_FAILED
     * yayını, alıcı henüz kayıtlı olmadığı için kaybolabiliyordu. Zaten kayıtlıysa no-op.
     */
    private fun registerRecordingReceiver() {
        if (recordingReceiver != null) return
        recordingReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    ScreenRecordingService.ACTION_RECORDING_STARTED -> {
                        recordingStartConfirmed = true
                        recordingStartTimeoutRunnable?.let { recordingHandler.removeCallbacks(it) }
                        recordingStartTimeoutRunnable = null
                        // Sayaç, panelin açıldığı andan değil kaydın gerçekten başladığı
                        // andan işlesin (MediaProjection kurulumu birkaç yüz ms sürebiliyor).
                        recordingStartTimeMs = System.currentTimeMillis()
                        totalPausedDurationMs = 0L
                        updateRecordingTimerText(0)
                    }
                    ScreenRecordingService.ACTION_RECORDING_FINISHED -> {
                        val path = intent.getStringExtra(ScreenRecordingService.EXTRA_OUTPUT_PATH)
                        hideRecordingOverlay()
                        if (!path.isNullOrEmpty()) {
                            openCreateQuestionInOverlay(path, forVideo = true)
                        }
                    }
                    ScreenRecordingService.ACTION_RECORDING_FAILED -> {
                        hideRecordingOverlay()
                        Toast.makeText(this@MainActivity, appString(R.string.ui_kayit_basarisiz), Toast.LENGTH_SHORT).show()
                    }
                    ScreenRecordingService.ACTION_RECORDING_PAUSED -> {
                        isRecordingPaused = true
                        recordingPausedAtMs = System.currentTimeMillis()
                        recordingTimerRunnable?.let { recordingHandler.removeCallbacks(it) }
                        recordingTimerRunnable = null
                        recordingOverlayView?.findViewById<ImageButton>(R.id.recordingBtnPauseResume)?.apply {
                            setImageResource(R.drawable.play_video_ic)
                            contentDescription = appString(R.string.ui_devam_et)
                        }
                    }
                    ScreenRecordingService.ACTION_RECORDING_RESUMED -> {
                        totalPausedDurationMs += System.currentTimeMillis() - recordingPausedAtMs
                        isRecordingPaused = false
                        recordingOverlayView?.findViewById<ImageButton>(R.id.recordingBtnPauseResume)?.apply {
                            setImageResource(R.drawable.pause_video_ic)
                            contentDescription = appString(R.string.ui_durdur)
                        }
                        recordingTimerRunnable = object : Runnable {
                            override fun run() {
                                val elapsedSec = ((System.currentTimeMillis() - recordingStartTimeMs - totalPausedDurationMs) / 1000).toInt().coerceAtMost(maxRecordingSecForSession)
                                updateRecordingTimerText(elapsedSec)
                                if (elapsedSec < maxRecordingSecForSession) recordingHandler.postDelayed(this, 1000L)
                            }
                        }
                        val elapsedSec = ((System.currentTimeMillis() - recordingStartTimeMs - totalPausedDurationMs) / 1000).toInt().coerceAtMost(maxRecordingSecForSession)
                        updateRecordingTimerText(elapsedSec)
                        recordingHandler.postDelayed(recordingTimerRunnable!!, 1000L)
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(ScreenRecordingService.ACTION_RECORDING_STARTED)
            addAction(ScreenRecordingService.ACTION_RECORDING_FINISHED)
            addAction(ScreenRecordingService.ACTION_RECORDING_FAILED)
            addAction(ScreenRecordingService.ACTION_RECORDING_PAUSED)
            addAction(ScreenRecordingService.ACTION_RECORDING_RESUMED)
        }
        ContextCompat.registerReceiver(this, recordingReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /**
     * Servisten "kayıt başladı" sinyali gelmezse paneli kapatıp kullanıcıyı uyarır.
     * Bu olmadan, kayıt hiç başlamamışken panel açık kalıp sayaç işliyor; kaydet ve duraklat
     * butonları da yanıtı servisten bekledikleri için hiçbir şey yapmıyor gibi görünüyordu.
     */
    private fun armRecordingStartTimeout() {
        recordingStartConfirmed = false
        recordingStartTimeoutRunnable?.let { recordingHandler.removeCallbacks(it) }
        val runnable = Runnable {
            recordingStartTimeoutRunnable = null
            if (recordingStartConfirmed) return@Runnable
            startService(
                Intent(this, ScreenRecordingService::class.java)
                    .setAction(ScreenRecordingService.ACTION_STOP_AND_DISCARD)
            )
            hideRecordingOverlay()
            Toast.makeText(this, appString(R.string.ui_ekran_kaydi_bu_cihazda_baslatilamadi), Toast.LENGTH_LONG).show()
        }
        recordingStartTimeoutRunnable = runnable
        recordingHandler.postDelayed(runnable, RECORDING_START_TIMEOUT_MS)
    }

    private fun updateRecordingTimerText(elapsedSec: Int) {
        val maxM = maxRecordingSecForSession / 60
        val maxS = maxRecordingSecForSession % 60
        recordingOverlayView?.findViewById<TextView>(R.id.recordingTimerText)?.text =
            RtlSupport.ltr("${String.format("%d:%02d", elapsedSec / 60, elapsedSec % 60)} / $maxM:${String.format("%02d", maxS)}")
    }

    private fun hideRecordingOverlay() {
        recordingTimerRunnable?.let { recordingHandler.removeCallbacks(it) }
        recordingTimerRunnable = null
        recordingStartTimeoutRunnable?.let { recordingHandler.removeCallbacks(it) }
        recordingStartTimeoutRunnable = null
        recordingStartConfirmed = false
        recordingReceiver?.let { receiver ->
            try {
                unregisterReceiver(receiver)
            } catch (_: IllegalArgumentException) { /* zaten kaldırılmış */ }
        }
        recordingReceiver = null
        binding.recordingOverlayContainer.visibility = View.GONE
        // Çizim overlay state'ini de sıfırla
        drawingOverlayView?.apply {
            clearAllStrokes()
            setDrawingEnabled(false)
            visibility = View.GONE
        }
        isQuestionRecordingInProgress = false
        setQuitButtonEnabled(true)
        setAskQuestionButtonEnabled(true)
        binding.root.post { maybeRequestSeasonGateAfterQuestionFlowStep() }
    }

    private fun setAskQuestionButtonEnabled(enabled: Boolean) {
        listOf(binding.abacusFragmentContainer, binding.fragmentContainerID).forEach { container ->
            container.findViewById<View>(R.id.askQuestionButton)?.apply {
                isEnabled = enabled
                isClickable = enabled
                alpha = if (enabled) 1f else 0.5f
            }
        }
    }

    private fun setQuitButtonEnabled(enabled: Boolean) {
        binding.abacusFragmentContainer.findViewById<View>(R.id.quitButton)?.apply {
            isEnabled = enabled
            isClickable = enabled
            alpha = if (enabled) 1f else 0.5f
        }
    }

    private fun changeFragment(fragment: Fragment) {
        dismissMapLessonOverlayChrome()
        releasePracticeTouchBlocker()
        releaseLessonActionTouchBlocker()
        if (fragment !is MapFragment) {
            purgeAbacusOverlayHosts("changeFragment.leaveMap")
        }
        supportFragmentManager.beginTransaction().apply {
            replace(R.id.fragmentContainerID, fragment)
            addToBackStack(null)
            commit()
        }
        binding.fragmentContainerID.post {
            updateCurrencyPanelVisibility()
            when (fragment) {
                is MapFragment -> sanitizeMapTouchSurface("changeFragment.map")
                is TasksFragment -> reconcileAbacusOverlayWhenTasksIsBase("changeFragment.tasks")
                else -> {
                    purgeAbacusOverlayHosts("changeFragment.other")
                    ensureChromeUnlockedAfterMapReturn("changeFragment.tab")
                }
            }
            logTouchDiag("changeFragment.post:${fragment.javaClass.simpleName}")
        }
    }

    private fun updateCurrencyPanelVisibility() {
        val current = supportFragmentManager.findFragmentById(R.id.fragmentContainerID)
        binding.currencyPanel.visibility = if (current is MapFragment || current is PartSelectionFragment || current is TasksFragment) View.VISIBLE else View.GONE
        
        // MapFragment'ten çıkıldıysa (başka bir tab'a vs geçildiyse) lessonPartBackButton'u gizle.
        // Mağaza ve seri ekranı haritanın ÜSTÜNE ekleniyor (openShopFragment / openStreakFragment):
        // kapanınca altta aynı harita kalıyor, düğmeyi geri açan bir yol yok — gizlenmemeli.
        if (current !is MapFragment && current !is ShopFragment && current !is StreakFragment) {
            binding.lessonPartBackButton.visibility = View.GONE
        }
    }

    fun showOfflineFragment() {
        // Hangi container'ın üstünde offline göstereceğiz?
        // Eğer abacusFragmentContainer görünürse, onu kaplasın; aksi halde ana container'ı.
        val useAbacusContainer = binding.abacusFragmentContainer.visibility == View.VISIBLE
        val containerId = if (useAbacusContainer) {
            R.id.abacusFragmentContainer
        } else {
            R.id.fragmentContainerID
        }

        val current = supportFragmentManager.findFragmentById(containerId)
        if (current is OfflineFragment) return

        supportFragmentManager.beginTransaction()
            .replace(containerId, OfflineFragment())
            .addToBackStack(null)
            .commit()
    }

    /**
     * OfflineFragment içinden Retry'e basıldığında çağrılır.
     * - Eğer altında zaten bir fragment varsa (Map, Abacus, vb.) sadece backstack'ten offline'ı pop eder.
     * - Eğer hiçbir fragment yoksa (uygulama tamamen offline açılmış ve henüz Map/Tutorial yüklenmemişse),
     *   Map/Tutorial başlangıç akışını başlatır.
     */
    fun handleOfflineRetry() {
        val fm = supportFragmentManager

        // Önce OfflineFragment'i back stack'ten kaldır.
        fm.popBackStack()
        fm.executePendingTransactions()

        // Abacus veya ana container'da hâlihazırda fragment varsa, ekstra bir şey yapma.
        // Burada bilinçli olarak [liveOverlayIn] DEĞİL ham findFragmentById kullanılıyor: soğuk
        // açılışta hayalet bile olsa bir fragment varsa başlangıç akışını ikinci kez kurmak
        // (Map/Tutorial'ı yeniden açmak) daha büyük risk.
        val hasMainFragment =
            fm.findFragmentById(R.id.fragmentContainerID) != null ||
                fm.findFragmentById(R.id.abacusFragmentContainer) != null
        if (hasMainFragment) return

        // Hiç fragment yoksa, bu muhtemelen uygulamanın offline olarak açıldığı ilk durumdur.
        // Normal başlangıç akışını tekrar uygula (Map/Tutorial).
        val prefs = getSharedPreferences("AppPrefs", MODE_PRIVATE)
        val firstTutorialShown = DeviceAccountStore.hasEverHadAccount(this)

        if (firstTutorialShown) {
            fm.beginTransaction().apply {
                replace(R.id.fragmentContainerID, MapFragment())
                addToBackStack(null)
                commit()
            }
        } else {
            showFirstTutorial()
        }
    }

    private fun closeBottomSheet() {
        dismissMapLessonOverlayChrome()
    }

    /**
     * Ders bottom sheet / scrim haritayı kapattıysa anında temizle (Abacus quit sonrası liste görünmez kalmasın).
     */
    fun dismissMapLessonOverlayChrome() {
        if (!::binding.isInitialized) return
        findViewById<View>(R.id.scrimView)?.apply {
            animate().cancel()
            alpha = 0f
            visibility = View.GONE
            isClickable = false
            isFocusable = false
            setOnClickListener(null)
        }
        val coordinator = findViewById<CoordinatorLayout>(R.id.coordinator_layout)
        coordinator?.findViewWithTag<View>(LessonPanel.TAG)?.let { sheet -> (sheet.parent as? ViewGroup)?.removeView(sheet) }
        // Ders panelinin üst panel / alt menü karartmaları pencere kökünde; onlar da kalkmalı.
        findViewById<ViewGroup>(android.R.id.content)?.let { content ->
            while (true) {
                val dim = content.findViewWithTag<View>(LessonAdapter.CHROME_DIM_TAG) ?: break
                content.removeView(dim)
            }
        }
        LessonAdapter.savedBarColors?.let { saved ->
            window.statusBarColor = saved[0]
            window.navigationBarColor = saved[1]
            LessonAdapter.savedBarColors = null
        }
        coordinator?.findViewWithTag<View>("race_panel")?.let { sheet -> (sheet.parent as? ViewGroup)?.removeView(sheet) }
        coordinator?.findViewWithTag<View>("race_lesson_bottom_sheet")?.let { sheet -> (sheet.parent as? ViewGroup)?.removeView(sheet) }
    }

    /** [LessonAdapter] geçiş blocker'ı (content üstü tam ekran). */
    fun releaseLessonActionTouchBlocker() {
        findViewById<ViewGroup>(android.R.id.content)
            ?.findViewWithTag<View>(LESSON_ACTION_TOUCH_BLOCKER_TAG)
            ?.let { blocker -> (blocker.parent as? ViewGroup)?.removeView(blocker) }
    }

    /**
     * Harita tabanındayken scrim / touch blocker / hayalet abacus fragment ve host'u temizler.
     * Alt sekme → harita dönüşünde dokunma kilitlenmesini giderir.
     */
    fun sanitizeMapTouchSurface(caller: String) {
        if (!::binding.isInitialized || isFinishing || isDestroyed) return
        logMapTouchDiag("sanitize.enter", "CHECKING", "caller=$caller")
        logFirstTutorial("sanitizeMapTouchSurface.enter", "caller=$caller ${overlaySnapshot("sanitize")}")
        dismissMapLessonOverlayChrome()
        releasePracticeTouchBlocker()
        releaseLessonActionTouchBlocker()
        val fm = supportFragmentManager
        if (fm.findFragmentById(R.id.fragmentContainerID) !is MapFragment) {
            logMapTouchDiag("sanitize", "SKIP_NOT_MAP", "caller=$caller")
            ensureChromeUnlockedAfterMapReturn("sanitizeMapTouchSurface.notMap:$caller")
            return
        }
        fm.executePendingTransactions()
        val active = liveOverlayIn(R.id.abacusFragmentContainer)
        val hostVisible = binding.abacusFragmentContainer.visibility == View.VISIBLE
        if (hostVisible && active != null && fragmentBlocksSeasonLeaderboardGate(active) &&
            !forcingAbacusOverlayDismissForSeasonGate &&
            !isStaleTutorialGhostOverlay(active)
        ) {
            logMapTouchDiag(
                "sanitize",
                "SKIP_ACTIVE_OVERLAY",
                "caller=$caller active=${active.javaClass.simpleName} hostVisible=true → enableMapTouchRouting ÇAĞRILMADI",
            )
            logFirstTutorial("sanitizeMapTouchSurface.skip", "active lesson overlay caller=$caller")
            ensureChromeUnlockedAfterMapReturn("sanitizeMapTouchSurface.activeLesson:$caller")
            return
        }
        if (hostVisible && isStaleTutorialGhostOverlay(active)) {
            logMapTouchDiag(
                "sanitize",
                "PURGE_STALE_TUTORIAL",
                "caller=$caller → hayalet TutorialFragment temizlenecek",
            )
        }
        val prevForce = forcingAbacusOverlayDismissForSeasonGate
        forcingAbacusOverlayDismissForSeasonGate = true
        try {
            purgeAbacusOverlayHosts("sanitizeMapTouchSurface:$caller")
            restoreMapUiAfterLessonOverlayDismiss()
            (fm.findFragmentById(R.id.fragmentContainerID) as? MapFragment)?.let { map ->
                if (map.isAdded && map.view != null) {
                    map.enableMapTouchRouting()
                }
            }
        } finally {
            forcingAbacusOverlayDismissForSeasonGate = prevForce
        }
        ensureChromeUnlockedAfterMapReturn("sanitizeMapTouchSurface:$caller")
        logMapTouchDiag("sanitize", "SANITIZE_DONE", "caller=$caller")
        logChromeBlockerDiagnostic("sanitizeMapTouchSurface:$caller")
        logTouchDiag("sanitizeMapTouchSurface:$caller")
    }

    /**
     * Container'da GERÇEKTEN duran overlay. Ham [androidx.fragment.app.FragmentManager.findFragmentById]
     * yetmiyor: o çağrı önce ekli fragment'lara, bulamazsa "bilinen bütün fragment'lara" bakıyor.
     * Ders/tutorial ekranları `replace(...).addToBackStack(null)` ile açıldığı için, `replace` onları
     * container'dan kaldırdıktan sonra bile o back stack girişi onları canlı tutuyor ve bu ikinci
     * taramada bulunuyorlar.
     *
     * Bildirilen hatanın kökü buydu: ders bitişinde (LessonResult → ChestFragment) LessonResult
     * abacusFragmentContainer'dan kaldırılıyor, host VISIBLE kalıyor ve container EKLİ hiçbir şey
     * içermiyor; ama ders açılışının `addToBackStack(null)` girişi başarılı bitiş yolunda hiç pop
     * edilmediği için findFragmentById hâlâ o TutorialFragment'ı döndürüyordu. Sonuç:
     * "bekliyor | block=abacus_overlay:TutorialFragment hostVisible=true" ile kuyruk kilitleniyor,
     * boş ama görünür host (clickable + match_parent + elevation 10dp) bütün harita dokunuşlarını
     * yutuyor ve ders adımı animasyonu hiç oynamıyordu. Geri tuşu o girişi pop edip hayaleti
     * düşürdüğü an ekran kendiliğinden düzeliyordu — kullanıcının gördüğü tam olarak buydu.
     *
     * Ekranda gerçekten duran bir overlay HER ZAMAN [Fragment.isAdded]'dir; hayalet değildir.
     */
    private fun liveOverlayIn(containerId: Int): Fragment? =
        supportFragmentManager.findFragmentById(containerId)?.takeIf { it.isAdded }

    /** Harita tabanındayken bilinçli tutorial oturumu yoksa hayalet [TutorialFragment] sayılır. */
    private fun isStaleTutorialGhostOverlay(overlay: Fragment?): Boolean {
        if (overlay !is TutorialFragment) return false
        if (firstTutorialOverlayBootstrapActive) return false
        if (activeMapTutorialOverlayFromLesson) return false
        // İlk tutorial henüz bitmediyse (renderFirstTutorial) hayalet sayma.
        if (!DeviceAccountStore.hasEverHadAccount(this)) return false
        return true
    }

    fun setActiveMapTutorialOverlayFromLesson(active: Boolean) {
        activeMapTutorialOverlayFromLesson = active
        logFirstTutorial("setActiveMapTutorialOverlayFromLesson", "active=$active")
    }

    private fun purgeAbacusOverlayHosts(caller: String) {
        if (!::binding.isInitialized) return
        val fm = supportFragmentManager
        var steps = 0
        while (steps++ < 8) {
            // FragmentManager kendi işlemlerini yürütürken çağrıldıysak (ör. bir fragment-result
            // dinleyicisinin içinden: ChestFragment chest_closed → ödül hatası → harita dönüşü)
            // executePendingTransactions ve commitNow "already executing transactions" ile çöküyor
            // (Crashlytics, sürüm 21). Temizliği bir sonraki kareye ertele; kaplar şimdiden gizlenir.
            try {
                fm.executePendingTransactions()
            } catch (busy: IllegalStateException) {
                logMapTouchDiag("purgeAbacus", "DEFERRED_FM_BUSY", "caller=$caller")
                binding.root.post {
                    if (!isFinishing && !isDestroyed) purgeAbacusOverlayHosts("$caller.deferred")
                }
                break
            }
            val overlay = liveOverlayIn(R.id.abacusFragmentContainer) ?: break
            if (firstTutorialOverlayBootstrapActive && overlay is TutorialFragment) break
            if (overlay is TutorialFragment && activeMapTutorialOverlayFromLesson) break
            if (!fragmentBlocksSeasonLeaderboardGate(overlay)) break
            logFirstTutorial("purgeAbacusOverlayHosts.remove", "caller=$caller frag=${overlay.javaClass.simpleName}")
            logMapTouchDiag("purgeAbacus", "REMOVE_FRAGMENT", "caller=$caller frag=${overlay.javaClass.simpleName}")
            fm.beginTransaction().remove(overlay).commitNowAllowingStateLoss()
        }
        binding.abacusFragmentContainer.visibility = View.GONE
        binding.resultFragmentContainer.visibility = View.GONE
    }

    /**
     * Overlay kapandıktan sonra harita container'ı, MapFragment ve lesson sheet chrome'unu görünür yap.
     */
    fun restoreMapUiAfterLessonOverlayDismiss() {
        logFirstTutorial(
            "restoreMapUiAfterLessonOverlayDismiss",
            overlaySnapshot("restoreMapUi"),
        )
        if (!::binding.isInitialized || isFinishing || isDestroyed) return
        dismissMapLessonOverlayChrome()
        binding.coordinatorLayout.visibility = View.VISIBLE
        binding.fragmentContainerID.visibility = View.VISIBLE
        binding.abacusFragmentContainer.visibility = View.GONE
        binding.resultFragmentContainer.visibility = View.GONE
        releasePracticeTouchBlocker()
        releaseLessonActionTouchBlocker()
        val fm = supportFragmentManager
        if (fm.isStateSaved) return
        val base = fm.findFragmentById(R.id.fragmentContainerID) ?: return
        if (base.isHidden) {
            fm.beginTransaction().show(base).commitAllowingStateLoss()
        }
    }
    fun deleteAllLessonItems(context: Context) {
        // Test: Her uygulama açılışında hiçbir kullanıcı kayıtlı değilmiş gibi başlat (oturumu kapat)
        //FirebaseAuth.getInstance().signOut()
        //val webClientId = context.getString(com.example.app.R.string.default_web_client_id)
        /*if (webClientId.isNotEmpty() && webClientId != "YOUR_WEB_CLIENT_ID_HERE") {
            val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestIdToken(webClientId)
                .requestEmail()
                .build()
            GoogleSignIn.getClient(context, gso).signOut()
        }
        context.getSharedPreferences("auth_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        */

        // Görev ilerlemesini sıfırla — yalnızca [MissionProgressDebug] anahtarı açıkken.
        // Sırası önemli, açıklaması o dosyada.
        if (MissionProgressDebug.resetOnLaunch) {
            // 1) Yerel önbellek: ilerleme önce buradan okunuyor.
            MissionsProgressStore.clearLocalCache(context)
            // 2) Sayaçlar ve "ödül alındı" işaretleri.
            MissionsProgressStore.resetAllProgress(context)
            // 3) Günlük/haftalık görev kombinasyonunu yeniden seçtir.
            MissionsProgressStore.forceReselectMissions(context)
            // 4) Seçilen görevleri hemen üretip state'e yazdır.
            val daily = MissionsProgressStore.selectedMissionsForDaily(context)
            val weekly = MissionsProgressStore.selectedMissionsForWeekly(context)
            // 5) Sıfırlanmış durumu buluta yaz. Bu olmadan bir sonraki okumada
            //    buluttaki ESKİ değerler geri hydrate ediliyor ve sıfırlama boşa gidiyor.
            MissionsProgressStore.forceUploadStateToCloud(context)
            // Seçilen görevler log'a yazılıyor: ödül paneli ancak bir görev TAMAMLANINCA
            // açılıyor, yani kaç ders gerektiğini bilmeden test etmek tahmine kalıyor.
            android.util.Log.w(
                "MissionProgressDebug",
                "gorev ilerlemesi sifirlandi | gunluk=" +
                    daily.joinToString { "${it.id}(hedef=${it.target})" } +
                    " haftalik=" + weekly.joinToString { "${it.id}(hedef=${it.target})" },
            )
        }
        // Kullanıcıya özel lesson verilerini local'den temizler.
        //GlobalLessonData.clearCurrentUserLessonData(context)
        // Kullanıcı lesson verilerini Firestore'den siler (uid geç gelirse bekleyip tekrar dener)
        //deleteLessonProgressFromFirestoreWithAuthWait()
        // GuidePanel animasyon flag'lerini temizle (test için) Yönlendirme paneli
        //val guidePanelPrefs = context.getSharedPreferences("GuidePanelPrefs", Context.MODE_PRIVATE)
        //guidePanelPrefs.edit().clear().apply()
        
        // İlk tutorial flag'ini de temizle (test için)
        val appPrefs = context.getSharedPreferences("AppPrefs", Context.MODE_PRIVATE)
        appPrefs.edit()
            //f.putBoolean("first_tutorial_shown", false)
            //.putBoolean("tutorial1_login_shown", false)  // Test: claimButton'da login tekrar gösterilsin
            .apply()
    }

    private fun deleteLessonProgressFromFirestoreWithAuthWait() {
        fun deleteForUid(uid: String) {
            firestore.collection("users")
                .document(uid)
                .collection("lessonProgress")
                .get()
                .addOnSuccessListener { snapshot ->
                    if (snapshot.isEmpty) return@addOnSuccessListener
                    val batch = firestore.batch()
                    snapshot.documents.forEach { doc -> batch.delete(doc.reference) }
                    batch.commit()
                        .addOnFailureListener { e ->
                            Log.e("MainActivity", "lessonProgress batch delete failed", e)
                        }
                }
                .addOnFailureListener { e ->
                    Log.e("MainActivity", "lessonProgress read before delete failed", e)
                }
        }

        val authInstance = FirebaseAuth.getInstance()
        val existingUid = authInstance.currentUser?.uid
        if (!existingUid.isNullOrBlank()) {
            deleteForUid(existingUid)
            return
        }

        val handler = Handler(Looper.getMainLooper())
        lateinit var listener: FirebaseAuth.AuthStateListener
        val timeoutRunnable = Runnable {
            authInstance.removeAuthStateListener(listener)
        }
        listener = FirebaseAuth.AuthStateListener { auth ->
            val uid = auth.currentUser?.uid
            if (!uid.isNullOrBlank()) {
                authInstance.removeAuthStateListener(listener)
                handler.removeCallbacks(timeoutRunnable)
                deleteForUid(uid)
            }
        }
        authInstance.addAuthStateListener(listener)
        handler.postDelayed(timeoutRunnable, 4000L)
    }
    private fun showAbacusFragment() {
        val fragmentContainer = binding.abacusFragmentContainer
        fragmentContainer.visibility = View.VISIBLE

        // Fragment'ı oluştur
        val fragment = AbacusFragment()

        // Animasyon için slide-in efekti
        // Sağdan girer, sola çıkar — uygulamadaki bütün ekran geçişleriyle aynı.
        // android.R.anim.slide_in_left SOLDAN getiriyordu, yani zincirin tersi yöne.
        val slideIn = R.anim.queue_screen_in
        val slideOut = R.anim.queue_screen_out

        // Fragment'ı container'a ekle
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(slideIn, slideOut, slideIn, slideOut)
            .replace(R.id.abacusFragmentContainer, fragment)
            .addToBackStack(null)
            .commit()
    }
    // Önbellek dosyası kullanıcıya özeldir; adını UserWalletFirestore belirler. Buradan
    // doğrudan "app_prefs" açmak, hesap değişiminde önceki kullanıcının bakiyesini
    // gösterilmesine yol açıyordu.
    fun saveCurrency(context: Context, value: Int) {
        UserWalletFirestore.cacheCurrency(context, value)
    }

    fun saveKeys(context: Context, value: Int) {
        UserWalletFirestore.cacheKeys(context, value)
    }

    fun getCurrency(context: Context): Int = UserWalletFirestore.getCachedCurrency(context)

    private fun refreshWalletFromFirestore() {
        val uid = auth.currentUser?.uid ?: return
        walletListenerRegistration?.remove()
        walletListenerRegistration = UserWalletFirestore.listenToWallet(
            context = this,
            uid = uid,
            onUpdate = { wallet ->
                if (::binding.isInitialized) {
                    applyWalletToUi(wallet)
                }
            }
        )
    }

    private fun applyWalletToUi(wallet: UserWallet) {
        binding.currencyText.text = wallet.currency.toString()
        binding.keyText.text = wallet.keys.toString()
        // Panelde Sobi kredisi (öğretmen danışma kredisi şimdilik kullanılmıyor). Yerel
        // önbellekte tutulmuyor; değeri yalnızca bu canlı dinleyici besliyor. Böylece sunucu
        // tarafındaki değişiklikler (paket alma, Sobi mesajı, iade) panele kendiliğinden
        // yansıyor. İade eksiye düşürebilir; çocuğa "-3" göstermek yerine 0.
        binding.creditText.text = wallet.sobiCredits.coerceAtLeast(0).toString()

        // Plan sunucuda değişmiş olabilir (abonelik yenilendi, iptal edildi, süresi doldu
        // ya da başka bir cihazdan işlem yapıldı). Bunların hiçbiri istemcide bir satın
        // alma geri çağrısı üretmez; tek haber kanalı bu dinleyicidir. Yalnızca gerçekten
        // değiştiğinde tam güncellemeyi çalıştırıyoruz ki her snapshot'ta gereksiz iş olmasın.
        if (wallet.plan != energyManager.getUserPlan()) {
            checkSubscriptionAndUpdateEnergy()
        }
    }

    fun refreshWalletUi() {
        binding.currencyText.text = UserWalletFirestore.getCachedCurrency(this).toString()
        binding.keyText.text = UserWalletFirestore.getCachedKeys(this).toString()
    }

    /**
     * Rol öğretmen ama hesap henüz onaylanmamış.
     *
     * Onay, energyManager'ın kullanıcıya özel yerel kaydından okunuyor; ilk girişte o kayıt
     * boş olduğu için hesap Firestore cevabı gelene kadar onaysız sayılır. Yanlış yön bu
     * değil: yeni öğretmen hesapları zaten onaysız açılıyor, onaylı biri ise ilk girişte
     * bir anlığına kısıtlı panel görür ve [checkSubscriptionAndUpdateEnergy] düzeltir.
     */
    fun isUnapprovedTeacher(): Boolean {
        if (authManager.getCurrentUserType() != AuthManager.ROLE_TEACHER) return false
        if (!::energyManager.isInitialized) return true
        return !energyManager.isTeacherApproved()
    }

    /** Onaylı öğretmen: altın, anahtar ve can sınırsız. Kaynak [isUnapprovedTeacher] ile aynı. */
    fun isApprovedTeacher(): Boolean =
        authManager.getCurrentUserType() == AuthManager.ROLE_TEACHER && !isUnapprovedTeacher()

    /**
     * Öğretmen hesabında currencyPanel'in hangi parçalarının görüneceği.
     *
     * Onay durumu oturum ortasında değişebildiği için (destek hesabı onaylar) yalnızca
     * onCreate'te değil, her [checkSubscriptionAndUpdateEnergy] cevabında yeniden çalışır;
     * bu yüzden iki yön de açıkça yazılır.
     */
    private fun applyTeacherCurrencyPanel() {
        if (!::binding.isInitialized) return
        if (authManager.getCurrentUserType() != AuthManager.ROLE_TEACHER) return
        // Öğretmenin altını, anahtarı ve canı yok; bunlar onaydan bağımsız gizli.
        binding.diamondID.visibility = View.GONE
        binding.currencyText.visibility = View.GONE
        binding.keyIcon.visibility = View.GONE
        binding.keyText.visibility = View.GONE
        binding.energyIcon.visibility = View.GONE
        binding.energyText.visibility = View.GONE
        // Kredi: öğretmen soru sormuyor, gönderiyor. Seri: ödülü altın ve öğretmenin altını
        // ya yok ya sınırsız. Can: ya hep 0 ya sınırsız; onaylıda üç tane "∞" göstermek bilgi
        // vermez. Kabın tamamı gizleniyor; yalnızca ikon gizlenince "∞" rozeti boşlukta
        // tek başına kalıyordu.
        binding.streakContainer.visibility = View.GONE
        binding.creditIcon.visibility = View.GONE
        binding.creditText.visibility = View.GONE
        binding.energyIconFrame.visibility = View.GONE
        // Panelde yalnızca hesabın durumu kalıyor. Onaysızda yazıya dokunmak destek butonlu
        // uyarıyı açıyor: panel boş kalınca öğretmen neden hiçbir şey yapamadığını ancak bir
        // yere dokununca öğreniyordu.
        val unapproved = isUnapprovedTeacher()
        val label = binding.teacherApprovalPendingText
        label.visibility = View.VISIBLE
        label.setText(if (unapproved) R.string.teacher_approval_pending_banner else R.string.teacher_account_banner)
        val color = android.graphics.Color.parseColor(if (unapproved) "#FFB74D" else "#81C784")
        label.setTextColor(color)
        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(
            label,
            android.content.res.ColorStateList.valueOf(color),
        )
        label.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (unapproved) R.drawable.ic_schedule_clock else R.drawable.ic_teacher_verified, 0, 0, 0,
        )
        if (unapproved) {
            label.setOnClickListener { TeacherApprovalGate.showNotApprovedDialog(this) }
        } else {
            label.setOnClickListener(null)
            label.isClickable = false
        }
    }

    /**
     * Üst bardaki günlük seri göstergesini tazeler.
     *
     * Seri kırıkken alev gri ve sayı 0: "bugün yapılacak bir şey var" mesajı, hiç
     * göstermemekten daha etkili. Gizlemek yerine söndürmek, Duolingo ve Mimo'nun da
     * yaptığı şey.
     */
    fun refreshStreakUi() {
        if (!::binding.isInitialized) return
        // Yerel seri verisi cihaza ait, uid'ye değil. Oturumdaki hesap değiştiyse önceki
        // kullanıcının verisi burada siliniyor — yoksa yeni hesap onun serisini devralırdı.
        StreakRepository.bindToUser(this, auth.currentUser?.uid)
        // Kayıt sorularının seri cevapları: hesap yeni açıldıysa uygulanıyor, kayıt ekranında
        // mevcut bir hesaba girildiyse atılıyor (o hesabın kendi ayarları geçerli).
        auth.currentUser?.let {
            StreakRepository.applyPendingSignup(this, it.uid, it.metadata?.creationTimestamp)
        }
        val state = StreakRepository.refresh(this)
        // refresh() hedefi tutturan günü burada ilerletiyor; kutlama da aynı yerden
        // kuyruğa giriyor. Tek tazeleme noktası olduğu için kutlamayı denemenin doğru yeri de
        // burası: ekran dönüşleri, geri yığını değişimi ve süre değişimi hepsi buradan geçiyor.
        maybeShowStreakCelebration()
        // Seri dondurma refresh() içinde, kullanıcı hiçbir şey yapmadan harcanıyor. Haber
        // verilmezse çocuk 4000 altınının nereye gittiğini ancak mağazaya girince fark eder —
        // "serin kurtuldu" ise hiç söylenmemiş olur. Toast, çünkü tek tazeleme noktası
        // burası ve ders ekranları dahil her yerden geçiliyor: ekran açan bir şey ders
        // sonrası zincirine karışırdı.
        when (StreakRepository.takeFreezeNotice(this)) {
            StreakRepository.FreezeNotice.SAVED -> Toast.makeText(
                this,
                appString(R.string.ui_dun_calisamadin_ama_seri_dondurman_serini),
                Toast.LENGTH_LONG,
            ).show()
            StreakRepository.FreezeNotice.LOST -> Toast.makeText(
                this,
                appString(R.string.ui_seri_dondurman_bir_gunu_kapatti_ama),
                Toast.LENGTH_LONG,
            ).show()
            null -> Unit
        }
        // Ödüller sunucudaki sayaca bakıyor. Eşitleme burada tetikleniyor çünkü gün ders
        // ekranındayken tutturuluyor ve activity o sırada onResume'a girmiyor; kuyruk boşsa
        // ya da bir deneme sürüyorsa çağrı kendini eliyor.
        StreakSyncService.syncPendingDays(this)
        binding.streakText.text = state.current.toString()
        val alive = state.current > 0
        binding.streakIcon.alpha = if (alive) 1f else 0.45f
        binding.streakIcon.colorFilter = if (alive) {
            null
        } else {
            android.graphics.PorterDuffColorFilter(
                android.graphics.Color.parseColor("#78909C"),
                android.graphics.PorterDuff.Mode.SRC_IN,
            )
        }
        binding.streakText.setTextColor(
            android.graphics.Color.parseColor(if (alive) "#FF9800" else "#78909C"),
        )
    }


    /**
     * Billing geri çağrılarını varsayılan (ekran bağımsız) haline döndürür.
     *
     * ShopFragment açıkken kendi geri çağrılarını kurup animasyon/fiyat gösterir; kapanırken
     * bu metodu çağırarak devri geri verir. Böylece mağaza kapalıyken tamamlanan bir satın alma
     * yine de bakiyeyi tazeler.
     */
    fun installDefaultBillingCallbacks() {
        if (!::billingManager.isInitialized) return
        billingManager.onPricesReady = null
        billingManager.onError = null
        billingManager.onPurchaseGranted = { resyncWalletFromServer() }
        billingManager.onSubscriptionUpdated = {
            checkSubscriptionAndUpdateEnergy()
            // Kredi bu doğrulamada verilmiş olabilir; cihaz artık uygun olmayabilir.
            WelcomeCreditEligibility.refresh(applicationContext)
        }
    }

    /**
     * Sunucu bir cüzdan işlemini reddettiğinde (ödül üst sınırı, saatlik tavan, yetersiz bakiye)
     * iyimser olarak yazdığımız değer yanlış kalır. Gerçek bakiyeyi Firestore'dan tekrar çekip
     * hem önbelleği hem arayüzü düzeltir.
     */
    private fun resyncWalletFromServer() {
        val uid = auth.currentUser?.uid ?: return
        UserWalletFirestore.loadWallet(
            context = this,
            uid = uid,
            onResult = { wallet ->
                if (::binding.isInitialized) applyWalletToUi(wallet)
            },
        )
    }





    /**
     * Üst paneldeki elmas bakiyesinden düşer (Firestore `users.currency`).
     *
     * @param itemId Neye harcandığı; ölçüme aynen gider (bkz. [AnalyticsLogger.logGoldSpent]).
     */
    fun spendDiamonds(amount: Int, itemId: String): Boolean {
        if (amount <= 0) return true
        val current = binding.currencyText.text.toString().toIntOrNull()
            ?: UserWalletFirestore.getCachedCurrency(this)
        if (current < amount) return false
        val next = current - amount
        if (::binding.isInitialized) {
            binding.currencyText.text = next.toString()
        }
        saveCurrency(this, next)
        auth.currentUser?.uid?.let { uid ->
            UserWalletFirestore.applyCurrencyDelta(
                context = this,
                uid = uid,
                delta = -amount,
                reason = WalletReason.SPEND,
                itemId = itemId,
                onSuccess = { wallet -> applyWalletToUi(wallet) },
                onFailure = { resyncWalletFromServer() },
            )
        }
        return true
    }

    /**
     * Üst paneldeki anahtar bakiyesinden düşer (Firestore `users.keys`).
     *
     * @param itemId Neye harcandığı; ölçüme aynen gider (bkz. [AnalyticsLogger.logKeySpent]).
     */
    fun spendKeys(amount: Int, itemId: String): Boolean {
        if (amount <= 0) return true
        val current = binding.keyText.text.toString().toIntOrNull()
            ?: UserWalletFirestore.getCachedKeys(this)
        if (current < amount) return false
        val next = current - amount
        if (::binding.isInitialized) {
            binding.keyText.text = next.toString()
        }
        auth.currentUser?.uid?.let { uid ->
            UserWalletFirestore.applyKeyDelta(
                context = this,
                uid = uid,
                delta = -amount,
                reason = WalletReason.SPEND,
                itemId = itemId,
                onSuccess = { wallet -> applyWalletToUi(wallet) },
                onFailure = { resyncWalletFromServer() },
            )
        }
        return true
    }

    /**
     * [spendKeys]'in sunucu onaylı hâli: karşılığı geri alınamayan bir şey verilecekse
     * (ör. ders kilidi açmak) kullanılır. [onSuccess] ancak anahtar sunucuda GERÇEKTEN
     * düşüldükten sonra çağrılır; [spendKeys] iyimser olduğu için reddedilen harcamada da
     * karşılığı verirdi ve kullanıcı bedavaya ders açardı.
     *
     * @return Bakiye yetmiyorsa false (hiçbir çağrı yapılmaz), aksi halde true.
     */
    fun spendKeysConfirmed(
        amount: Int,
        itemId: String,
        onSuccess: () -> Unit,
        onFailure: () -> Unit,
    ): Boolean {
        val uid = auth.currentUser?.uid ?: return false
        val current = (if (::binding.isInitialized) binding.keyText.text.toString().toIntOrNull() else null)
            ?: UserWalletFirestore.getCachedKeys(this)
        if (current < amount) return false
        // Anlık (iyimser) gösterim; sunucu reddederse bakiye sunucudan yeniden okunur.
        if (::binding.isInitialized) binding.keyText.text = (current - amount).toString()
        UserWalletFirestore.applyKeyDelta(
            context = this,
            uid = uid,
            delta = -amount,
            reason = WalletReason.SPEND,
            itemId = itemId,
            onSuccess = { wallet ->
                if (::binding.isInitialized) applyWalletToUi(wallet)
                onSuccess()
            },
            onFailure = {
                resyncWalletFromServer()
                onFailure()
            },
        )
        return true
    }

    private fun updateEnergyDisplay(energy: Int) {
        // NOT: Burada checkSubscriptionAndUpdateEnergy() ÇAĞIRMA — o fonksiyon Firestore'dan
        // veri çekip energyManager.setUserPlan()/setUserRoleApproval() çağırıyor, onlar da bu
        // callback'i (energyUpdateCallback) tekrar tetikliyor. Böyle bir çağrı sonsuz (ve her
        // adımda dallanan) bir Firestore fetch döngüsüne yol açıp uygulamayı kilitliyordu.
        // Burada sadece zaten bilinen yerel duruma göre UI'ı güncelliyoruz.
        if (!::binding.isInitialized) return
        EnergyDisplay.apply(
            text = binding.energyText,
            infiniteBadge = binding.energyInfiniteBadge,
            icon = binding.energyIcon,
            isInfinite = !energyManager.isEnergyBlocked() && energyManager.isInfiniteEnergy(),
            isPremium = PlanStatus.isProPlan(energyManager.getUserPlan()),
            value = if (energyManager.isEnergyBlocked()) {
                "0/${energyManager.getMaxEnergy()}"
            } else {
                "$energy/${energyManager.getMaxEnergy()}"
            },
        )
    }
    
    fun checkSubscriptionAndUpdateEnergy() {
        val currentUser = auth.currentUser
        if (currentUser == null) {
            // Kullanıcı giriş yapmamış, normal gösterim
            updateEnergyDisplay(energyManager.getCurrentEnergy())
            return
        }
        
        // Firestore'dan abonelik durumunu kontrol et
        firestore.collection("users").document(currentUser.uid)
            .get()
            .addOnSuccessListener { doc ->
                if (doc.exists()) {
                    // planExpiresAt: doğrulanmış Play aboneliğinin bitiş zamanı (ms).
                    // Süresi geçmişse kullanıcı Free'ye düşer — abonelik iptal edildiğinde
                    // sunucudan yeni bir doğrulama gelmese bile Pro süresiz kalmasın diye.
                    // Yayın hediyesi (giftProUntil) de burada sayılıyor, bkz. PlanStatus.
                    val plan = PlanStatus.effectivePlan(doc)
                    val role = doc.getString("role") ?: ""
                    val teacherApproved = doc.getBoolean("teacherApproved") == true
                    // Avatar başka cihazda değişmiş ya da hesap değişmiş olabilir; alt bar ikonu
                    // kullanıcının avatarına çekiliyor. Aynı dokümandan, ayrı okuma yok.
                    AvatarStore.applyRemote(this, doc.getString(AvatarStore.FIRESTORE_FIELD))
                    refreshProfileNavIcon()
                    applySobiTab(role)
                    GlobalValues.isTeacherApproved = teacherApproved
                    energyManager.setUserPlan(plan)
                    energyManager.setUserRoleApproval(role, teacherApproved)
                    // Onay şimdi öğrenilmiş ya da değişmiş olabilir. Bakiyeyi cüzdan
                    // dinleyicisi kendisi düzeltiyor (bkz. UserWalletFirestore.visibleBalance).
                    applyTeacherCurrencyPanel()
                    AnalyticsLogger.setUserRole(
                        when {
                            role != AuthManager.ROLE_TEACHER -> AnalyticsLogger.USER_ROLE_STUDENT
                            teacherApproved -> AnalyticsLogger.USER_ROLE_TEACHER
                            else -> AnalyticsLogger.USER_ROLE_TEACHER_PENDING
                        },
                    )
                    val isTeacher = role == AuthManager.ROLE_TEACHER
                    AnalyticsLogger.setPlanEffective(PlanStatus.analyticsLabel(doc, isTeacher))
                    // Hediye Pro bitiyor/bitti uyarısı: gerekiyorsa sıraya alınır, ana ekran boşalınca açılır.
                    maybeQueueGiftProNotice(currentUser.uid, doc, isTeacher)
                    // Geliştiricinin test hesabı; alan konsoldan elle yazılır (bkz. setTester).
                    AnalyticsLogger.setTester(doc.getBoolean("isTester") == true)
                    // Kapalı test kırılımları (bkz. setAgeGroup, SorobanLevel): her okumada,
                    // bu sürümden önce kaydolanlarda da dolsun ve hesap değişince yenilensin.
                    AnalyticsLogger.setAgeGroup(doc.getLong("birthYear")?.toInt())
                    SorobanLevel.applyFromUserDoc(applicationContext, currentUser.uid, doc)
                    // Onaylı öğretmenin dersleri ilk seferde açılır; bayrak aynı dokümanda,
                    // ayrı okuma yok.
                    if (role == AuthManager.ROLE_TEACHER && teacherApproved &&
                        doc.getBoolean(GlobalLessonData.FIELD_TEACHER_LESSONS_UNLOCKED) != true
                    ) {
                        GlobalLessonData.unlockLessonsForApprovedTeacherOnce(applicationContext, currentUser.uid)
                    }

                    // Onaysız öğretmende enerji her zaman 0'dır ve sonsuz sayılmaz;
                    // bu yüzden kilit kontrolü sonsuzdan önce gelir.
                    EnergyDisplay.apply(
                        text = binding.energyText,
                        infiniteBadge = binding.energyInfiniteBadge,
                        icon = binding.energyIcon,
                        isInfinite = !energyManager.isEnergyBlocked() && energyManager.isInfiniteEnergy(),
                        isPremium = PlanStatus.isProPlan(energyManager.getUserPlan()),
                        value = if (energyManager.isEnergyBlocked()) {
                            "0/${energyManager.getMaxEnergy()}"
                        } else {
                            "${energyManager.getCurrentEnergy()}/${energyManager.getMaxEnergy()}"
                        },
                    )
                } else {
                    // Firestore'da kayıt yok, normal gösterim
                    updateEnergyDisplay(energyManager.getCurrentEnergy())
                }
            }
            .addOnFailureListener { e ->
                Log.e("MainActivity", "Abonelik durumu kontrol edilemedi", e)
                // Hata durumunda normal gösterim
                updateEnergyDisplay(energyManager.getCurrentEnergy())
            }
    }
    
    fun getEnergyManager(): EnergyManager {
        return energyManager
    }

    fun isInfiniteEnergy(): Boolean {
        return energyManager.isInfiniteEnergy()
    }

    private fun attachSeasonLeaderboardPendingListenerIfLoggedIn() {
        seasonLeaderboardPendingListener?.remove()
        seasonLeaderboardPendingListener = null
        val uid = auth.currentUser?.uid ?: return
        val docRef = firestore.collection("users").document(uid)
            .collection("badgeProgress").document("state")
        seasonLeaderboardPendingListener = docRef.addSnapshotListener { snap, e ->
            if (e != null) return@addSnapshotListener
            if (snap == null || !snap.exists()) {
                val cur = BadgeProgressRepository.getUserBadgeProgress()
                if (cur.pendingLeaderboardRewardSeason != null) {
                    BadgeProgressRepository.update(cur.copy(pendingLeaderboardRewardSeason = null))
                }
                return@addSnapshotListener
            }
            val p = snap.pendingLeaderboardRewardSeasonFromDoc()
            val cur = BadgeProgressRepository.getUserBadgeProgress()
            if (cur.pendingLeaderboardRewardSeason != p) {
                BadgeProgressRepository.update(cur.copy(pendingLeaderboardRewardSeason = p))
            }
            if (p != null) {
                tryShowSeasonLeaderboardRewardGateIfNeeded()
            }
        }
    }

    private fun refreshPendingSeasonLeaderboardRewardFromFirestore() {
        val uid = auth.currentUser?.uid ?: return
        val docRef = firestore.collection("users").document(uid).collection("badgeProgress").document("state")
        fun applySnap(snap: com.google.firebase.firestore.DocumentSnapshot) {
            if (!snap.exists()) return
            val p = snap.pendingLeaderboardRewardSeasonFromDoc()
            val cur = BadgeProgressRepository.getUserBadgeProgress()
            BadgeProgressRepository.update(cur.copy(pendingLeaderboardRewardSeason = p))
            tryShowSeasonLeaderboardRewardGateIfNeeded()
        }
        docRef.get(Source.SERVER)
            .addOnSuccessListener { snap -> applySnap(snap) }
            .addOnFailureListener {
                docRef.get(Source.CACHE).addOnSuccessListener { snap -> applySnap(snap) }
            }
    }

    /** [Fragment.getContainerId] eski classpath'te Kotlin'den görünmeyebilir; yoksa [Fragment.getId] kullanılır. */
    private fun fragmentHostContainerIdForSeasonGateRetry(f: Fragment): Int {
        return try {
            val m = Fragment::class.java.getMethod("getContainerId")
            m.invoke(f) as Int
        } catch (_: Throwable) {
            f.id
        }
    }

    /** Ders/sandık akışı açıkken sezon liderlik ödülü kapısı gösterilmez; akış bitince tekrar denenir. */
    internal fun isBlockingLessonOverlayFragment(f: Fragment?): Boolean =
        fragmentBlocksSeasonLeaderboardGate(f)

    /**
     * Harita kartındaki ilerleme animasyonu şu an oynatılamıyorsa sebebi; null = harita
     * kullanıcının gözü önünde.
     *
     * ## Neden yalnızca ders katmanlarına bakmak yetmiyordu
     * Eskiden yalnızca abacus/result kapları kontrol ediliyordu. Ders bitip bu kaplar
     * kaldırıldığı an animasyon tüketiliyordu, ama harita o anda hâlâ görünmüyordu:
     *   • ders sonrası zemini ([postLessonBackdrop]) rozet/reklam/yeni seri beklenirken
     *     haritayı opak bir perdeyle kapatıyor,
     *   • rozet ekranı, yeni seri sorusu, rating, tanıtım haritanın üstüne açılıyor,
     *   • reklam ayrı bir activity — dönüşte [MapFragment.onResume] çalışıyor ve zemin
     *     hâlâ yukarıdayken tüketiyordu.
     * Animasyon ~2 sn sürdüğü için perde kalktığında bitmiş oluyordu; kullanıcı yalnızca
     * son hâli görüyordu.
     *
     * Rehber paneli BİLEREK listede yok: haritanın içinde, kartları kapatmıyor.
     */
    fun lessonProgressAnimationBlockReason(): String? {
        if (!::binding.isInitialized) return "binding_not_initialized"
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            return "not_resumed"
        }
        // Ders katmanları, rozet, yeni seri, abonelik akışı, rozet Firestore beklemesi,
        // reklam kontrolü ve sezon kapısı orada zaten listeli.
        marathonGuideMapBlockReason()?.let { return it }
        // Kuyruk ekranları arasında haritayı kapatan perde. Sönerken de (200 ms) bekliyoruz;
        // söndüğü an [hidePostLessonBackdrop] haritayı kendisi dürtüyor.
        if (binding.postLessonBackdrop.visibility == View.VISIBLE) return "post_lesson_backdrop"
        if (supportFragmentManager.findFragmentByTag("AdSkip") != null) return "ad_skip_showing"
        if (dialogStillShowing("RatingDialog")) return "rating_showing"
        if (dialogStillShowing("AskQuestionOpen")) return "promo_showing"
        // Tanıtım zemin tutmuyor ([hasPostLessonBackdropWork]), yani harita açıkken gelebilir.
        // Gelecekse beklenmezse animasyon onun altında kalıyor.
        if (pendingLessonTypeReturnForPromo || askQuestionPromoPendingLock) return "promo_pending"
        return null
    }

    internal fun isForcingAbacusOverlayDismiss(): Boolean =
        forcingAbacusOverlayDismissForSeasonGate

    /**
     * Bu fragment `abacusFragmentContainer`/`resultFragmentContainer` üstünde TAM EKRAN
     * duran bir overlay mi.
     *
     * Liste dört ayrı yerde iş görüyor ve dördü de aynı cevabı istiyor:
     *   • sezon kapısı bunlardan biri açıkken gösterilmiyor,
     *   • ders sonrası kuyruğu bunlardan birinin üstüne ekran açmıyor,
     *   • harita ilerleme animasyonları bunlar açıkken tüketilmiyor,
     *   • [purgeAbacusOverlayHosts] haritaya/Tasks'a dönerken bunları KALDIRIYOR.
     *
     * Son maddesi listeyi eksik bırakmanın bedelini anlatıyor: listede olmayan bir
     * fragment kaldırılmıyor, yalnızca kabı gizleniyor. Fragment FragmentManager'da
     * kalıyor ve kap bir sonraki sefer görünür olduğunda -- yeni bir ekran kayarak
     * gelirken -- eski görünüm bir anlığına ortaya çıkıyor. CupPathRoadFragment'te tam
     * olarak bu yaşandı: telefonun orta tuşuyla çıkıp dönünce ekran kapanıyor ama
     * kaldırılmıyordu.
     *
     * Yani buraya eklenmesi gereken ölçüt "ders akışının parçası mı" değil, "o kapta tam
     * ekran duruyor mu". [AbacusPracticeFragment] bilerek dışarıda: kabı açıkken
     * temizlenmemesi için [reconcileAbacusOverlayWhenTasksIsBase] onu ayrıca ayıklıyor.
     */
    private fun fragmentBlocksSeasonLeaderboardGate(f: Fragment?): Boolean = when (f) {
        is TutorialFragment,
        is AbacusFragment,
        is BlindingLessonFragment,
        is LessonResult,
        is LessonResultFalse,
        is ChestResult,
        is MissionChestRewardFragment,
        is ChestFragment,
        is NewChestFragment,
        is RecordFragment,
        is CreateQuestionFragment,
        is CupPathRoadFragment,
        is QuestionPanelFragment,
        is TutorialQuestionPanelFragment,
        -> true
        else -> false
    }

    /** Map/abacus soru akışı: medya seçici, ekran kaydı veya CreateQuestion açıkken sezon kapısı gösterilmez. */
    private fun isQuestionAskFlowBlockingSeasonLeaderboardGate(): Boolean {
        if (!::binding.isInitialized) return false
        if (isQuestionRecordingInProgress) return true
        if (binding.recordingOverlayContainer.visibility == View.VISIBLE) return true
        val picker = supportFragmentManager.findFragmentByTag(QuestionMediaPickerDialogFragment.TAG)
        return picker != null && picker.isAdded
    }

    private fun maybeRequestSeasonGateAfterQuestionFlowStep() {
        if (!::binding.isInitialized) return
        if (supportFragmentManager.findFragmentById(R.id.fragmentContainerID) !is MapFragment) return
        if (isQuestionAskFlowBlockingSeasonLeaderboardGate()) return
        if (isSeasonLeaderboardRewardBlockedByLessonFlow()) return
        requestSeasonLeaderboardRewardGateIfPending()
    }

    private fun isSeasonLeaderboardRewardBlockedByLessonFlow(): Boolean {
        if (!::binding.isInitialized) return false
        if (isQuestionAskFlowBlockingSeasonLeaderboardGate()) return true
        val fm = supportFragmentManager
        val base = fm.findFragmentById(R.id.fragmentContainerID)
        val abacus = liveOverlayIn(R.id.abacusFragmentContainer)
        val result = liveOverlayIn(R.id.resultFragmentContainer)
        val createQuestion = liveOverlayIn(R.id.createQuestionOverlayContainer)
        // Ders overlay'i kapalıyken (GONE) FM'de hayalet Abacus kalabiliyor; haritadayken sezon kapısını kilitleme.
        val abacusHostVisible = binding.abacusFragmentContainer.visibility == View.VISIBLE
        val resultHostVisible = binding.resultFragmentContainer.visibility == View.VISIBLE
        val createQuestionHostVisible = binding.createQuestionOverlayContainer.visibility == View.VISIBLE
        val abacusBlocks = abacusHostVisible && fragmentBlocksSeasonLeaderboardGate(abacus)
        val resultBlocks = resultHostVisible && fragmentBlocksSeasonLeaderboardGate(result)
        val createQuestionBlocks =
            createQuestionHostVisible && createQuestion is CreateQuestionFragment
        val createQuestionInAbacus =
            abacusHostVisible && abacus is CreateQuestionFragment
        // activity_main'de coordinator (harita) result/abacus'tan sonra çiziliyor; sandık akışı bitip
        // haritaya dönünce ChestFragment FM'de result'ta kalabiliyor ama görünmüyor — kapıyı sürekli kilitlemesin.
        if (base is MapFragment) {
            return abacusBlocks || createQuestionBlocks || createQuestionInAbacus
        }
        return abacusBlocks || resultBlocks || createQuestionBlocks || createQuestionInAbacus
    }

    /**
     * [findFragmentById] bazen kapıyı kaçırabiliyor; [findFragmentByTag] ile yedeklenir.
     * Container GONE kalsa bile FM'de instance kalabilir; görünürlük burada kontrol edilmez.
     */
    private fun seasonLeaderboardRewardGateFragmentMatching(pending: Int): SeasonLeaderboardRewardGateFragment? {
        if (!::binding.isInitialized) return null
        val fm = supportFragmentManager
        fm.executePendingTransactions()
        val f = (
            fm.findFragmentById(R.id.seasonLeaderboardRewardGateContainer)
                ?: fm.findFragmentByTag(SeasonLeaderboardRewardGateFragment.TAG)
        ) as? SeasonLeaderboardRewardGateFragment ?: return null
        if (!f.isAdded || f.view == null) return null
        val argSeason = f.arguments?.getInt(SeasonLeaderboardRewardGateFragment.ARG_SEASON) ?: return null
        return if (argSeason == pending) f else null
    }

    private fun isSeasonLeaderboardRewardGateAlreadyShowing(pending: Int): Boolean =
        seasonLeaderboardRewardGateFragmentMatching(pending) != null

    private fun ensureSeasonLeaderboardRewardGateContainerVisible() {
        binding.seasonLeaderboardRewardGateContainer.visibility = View.VISIBLE
        (binding.root as? android.view.ViewGroup)?.bringChildToFront(binding.seasonLeaderboardRewardGateContainer)
    }

    /**
     * Tek runnable içinde [replace] + [commitNowAllowingStateLoss]: eski sezon / yarışlı add+evict döngüsünü kaldırır.
     * [isSeasonLeaderboardRewardGateAlreadyShowing] ile Map onResume + snapshot çift [replace] önlenir.
     */
    private fun commitSeasonLeaderboardRewardGateIfNeededNow() {
        if (isFinishing || !::binding.isInitialized) return
        if (auth.currentUser == null) return
        if (authManager.getCurrentUserType() == AuthManager.ROLE_TEACHER) return
        val pending = BadgeProgressRepository.getUserBadgeProgress().pendingLeaderboardRewardSeason
        if (pending == null) return
        if (isSeasonLeaderboardRewardBlockedByLessonFlow()) return
        if (isSeasonLeaderboardRewardGateAlreadyShowing(pending)) {
            ensureSeasonLeaderboardRewardGateContainerVisible()
            return
        }
        val fm = supportFragmentManager
        fm.executePendingTransactions()
        ensureSeasonLeaderboardRewardGateContainerVisible()
        fm.beginTransaction()
            .replace(
                R.id.seasonLeaderboardRewardGateContainer,
                SeasonLeaderboardRewardGateFragment.newInstance(pending),
                SeasonLeaderboardRewardGateFragment.TAG,
            )
            .commitNowAllowingStateLoss()
    }

    private fun tryShowSeasonLeaderboardRewardGateIfNeeded() {
        if (!::binding.isInitialized) return
        if (auth.currentUser == null) {
            binding.root.removeCallbacks(seasonLeaderboardGateCommitRunnable)
            return
        }
        if (authManager.getCurrentUserType() == AuthManager.ROLE_TEACHER) {
            binding.root.removeCallbacks(seasonLeaderboardGateCommitRunnable)
            return
        }
        val pending = BadgeProgressRepository.getUserBadgeProgress().pendingLeaderboardRewardSeason
        if (pending == null) {
            binding.root.removeCallbacks(seasonLeaderboardGateCommitRunnable)
            return
        }
        if (isSeasonLeaderboardRewardBlockedByLessonFlow()) {
            binding.root.removeCallbacks(seasonLeaderboardGateCommitRunnable)
            return
        }
        if (isSeasonLeaderboardRewardGateAlreadyShowing(pending)) {
            binding.root.removeCallbacks(seasonLeaderboardGateCommitRunnable)
            ensureSeasonLeaderboardRewardGateContainerVisible()
            return
        }
        binding.root.removeCallbacks(seasonLeaderboardGateCommitRunnable)
        binding.root.post(seasonLeaderboardGateCommitRunnable)
    }

    fun requestSeasonLeaderboardRewardGateIfPending() {
        val pending = BadgeProgressRepository.getUserBadgeProgress().pendingLeaderboardRewardSeason
        if (pending != null && isSeasonLeaderboardRewardGateAlreadyShowing(pending)) {
            ensureSeasonLeaderboardRewardGateContainerVisible()
            return
        }
        tryShowSeasonLeaderboardRewardGateIfNeeded()
    }

    /**
     * Harita [fragmentContainerID] üzerindeyken [abacusFragmentContainer] içinde kalan hayalet ders fragment'ı
     * ve üstteki ders [popBackStack] girişlerini sınırlı adımda temizler; host GONE + sezon kapısı dener.
     * ChestResult (skip sandık) ve RecordFragment kapanışında çağrılır.
     */
    /**
     * [abacusFragmentContainer] üzerinde tam ekran overlay (Görevler, ders vb.).
     * Haritadan [reconcileAbacusOverlayWhenMapIsBase] sonrası host GONE kalmış olabilir — her açılışta VISIBLE.
     */
    fun showAbacusOverlayFragment(
        fragment: Fragment,
        configure: (androidx.fragment.app.FragmentTransaction.() -> Unit)? = null,
    ) {
        if (!::binding.isInitialized) return
        practiceOverlayDismissRunnable?.let { binding.root.removeCallbacks(it) }
        practiceOverlayDismissRunnable = null
        forcingAbacusOverlayDismissForSeasonGate = false
        binding.abacusFragmentContainer.visibility = View.VISIBLE
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(
                R.anim.queue_screen_in,
                R.anim.queue_screen_out,
                R.anim.queue_screen_in,
                R.anim.queue_screen_out,
            )
            .replace(R.id.abacusFragmentContainer, fragment)
            .apply { configure?.invoke(this) }
            // addToBackStack yok: harita ders stack'ine pop ile dönülmesin; kapanış → [finishOverlayReturnToTasks].
            .commitAllowingStateLoss()
        logTouchDiag("showAbacusOverlayFragment:${fragment.javaClass.simpleName}")
    }

    /** Quit / overlay kapanmadan önce çağır: popBackStack Abacus'u geri getirmeden host GONE + zorunlu reconcile. */
    fun beginAbacusOverlayDismissForSeasonGate() {
        if (!::binding.isInitialized) return
        forcingAbacusOverlayDismissForSeasonGate = true
        binding.abacusFragmentContainer.visibility = View.GONE
    }

    /** Görevler kartı / günlük soru: [android.R.id.content] üstündeki geçici tam ekran blocker. */
    fun releasePracticeTouchBlocker() {
        findViewById<android.view.ViewGroup>(android.R.id.content)
            ?.findViewWithTag<android.view.View>(PRACTICE_TOUCH_BLOCKER_TAG)
            ?.let { blocker -> (blocker.parent as? android.view.ViewGroup)?.removeView(blocker) }
    }

    /**
     * Görevler pratik abaküs overlay'i: sağa kayarak kapanış ([showAbacusOverlayFragment] girişinin tersi).
     */
    fun finishAbacusPracticeOverlayAnimated(caller: String) {
        finishTasksOverlayAnimated(caller)
    }

    /**
     * Ödev oynatıcısının (Sorularım → Ödevlerim, [showAbacusOverlayFragment] ile açılıyor)
     * kapanışı. [finishTasksOverlayAnimated]'ı KULLANMIYOR: o yol Görevler'e özgü (dönüşte
     * reklam, seri sorusu, Görevler'i yeniden gösterme). Ödevden dönen çocuğa reklam çıkmıyor ve
     * altta Sorularım duruyor; yalnızca katman kayarak kalkıyor.
     *
     * @param showInterstitialAd Sobi testinden çıkış: kayma bitince derslerdeki geçiş reklamı kapısı
     *   ([checkAndShowInterstitialAdIfAllowed]; aralık, Pro ve ilk sandık kuralları aynı). Kullanıcı
     *   kararı 02.11.2026. Test sandıkla bittiyse reklamı sandığın kapanışı soruyor, burası değil.
     */
    fun finishHomeworkOverlay(caller: String, showInterstitialAd: Boolean = false) {
        if (!::binding.isInitialized) return
        val fm = supportFragmentManager
        fm.executePendingTransactions()
        val overlay = liveOverlayIn(R.id.abacusFragmentContainer)
        if (overlay is com.example.app.homework.HomeworkPlayerFragment) {
            fm.beginTransaction()
                .setCustomAnimations(R.anim.slide_in_left, R.anim.slide_out_right)
                .remove(overlay)
                .commitAllowingStateLoss()
        }
        // Host kayma bitince gizleniyor; hemen gizlenseydi kapanış animasyonu görünmezdi.
        binding.root.postDelayed({
            if (!::binding.isInitialized) return@postDelayed
            if (liveOverlayIn(R.id.abacusFragmentContainer) == null) {
                binding.abacusFragmentContainer.visibility = View.GONE
            }
            releasePracticeTouchBlocker()
            ensureChromeUnlockedAfterOverlayDismiss("finishHomeworkOverlay:$caller")
            if (showInterstitialAd) checkAndShowInterstitialAdIfAllowed("finishHomeworkOverlay:$caller")
        }, HOMEWORK_OVERLAY_CLOSE_MS)
    }

    /**
     * Ustalık turunun (harita madalyonu, [showAbacusOverlayFragment] ile açılıyor) kapanışı. Ders sonu
     * harita dönüşünü (prepare/finalizeMapReturnAfterLessonClaim) bilerek KULLANMIYOR: tur ders
     * ilerlemesine dokunmuyor, ardından rozet / sandık / reklam gelmiyor; altta harita duruyor.
     */
    fun finishMasteryOverlay(overlay: Fragment) {
        if (!::binding.isInitialized || isFinishing || isDestroyed) return
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.slide_in_left, R.anim.slide_out_right)
            .remove(overlay)
            .commitAllowingStateLoss()
        // Host kayma bitince gizleniyor; hemen gizlenseydi kapanış animasyonu görünmezdi.
        binding.root.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            if (liveOverlayIn(R.id.abacusFragmentContainer) == null) {
                binding.abacusFragmentContainer.visibility = View.GONE
            }
            releasePracticeTouchBlocker()
            ensureChromeUnlockedAfterOverlayDismiss("finishMasteryOverlay")
        }, HOMEWORK_OVERLAY_CLOSE_MS)
    }

    /**
     * Görevler overlay'i (abaküs pratik, günlük soru / BlindingLesson) sağa kayarak kapatır.
     *
     * @param fromDailyQuestion Kapanan ekran günlük soru. Görevler'e bu dönüşte de yeni seri
     *   sorusu sorulabiliyor; [TasksFragment] kapanışın başladığını ve bittiğini buradan
     *   öğreniyor (bkz. [TasksFragment.onDailyQuestionClosing]).
     */
    fun finishTasksOverlayAnimated(caller: String, fromDailyQuestion: Boolean = false) {
        if (!::binding.isInitialized) return
        practiceOverlayDismissRunnable?.let { binding.root.removeCallbacks(it) }
        practiceOverlayDismissRunnable = null
        val fm = supportFragmentManager
        fm.executePendingTransactions()
        val overlay = liveOverlayIn(R.id.abacusFragmentContainer)
        val tasksFragment = fm.findFragmentById(R.id.fragmentContainerID) as? TasksFragment
        val overlayToRemove = when (overlay) {
            is AbacusPracticeFragment, is BlindingLessonFragment, is FeedbackFragment, is NewChestFragment,
            is CupPathRoadFragment, is BugReportFragment, is BugReportAdminFragment,
            is com.example.app.homework.HomeworkPlayerFragment -> overlay
            else -> null
        }
        if (tasksFragment == null || overlayToRemove == null) {
            finishOverlayReturnToTasks(caller, fromDailyQuestion)
            return
        }
        logTouchDiag("finishTasksOverlayAnimated.BEFORE:$caller")
        // Görevler GÖRÜNMEDEN ÖNCE: kart tazelemesi ve dokunma, dönüşün ilk karesinden
        // itibaren beklemeye alınmış olmalı.
        if (fromDailyQuestion) tasksFragment.onDailyQuestionClosing()
        val tx = fm.beginTransaction()
            .setCustomAnimations(
                R.anim.slide_in_left,
                R.anim.slide_out_right,
                R.anim.slide_in_left,
                R.anim.slide_out_right,
            )
        if (tasksFragment.isHidden) {
            tx.show(tasksFragment)
        }
        tx.remove(overlayToRemove).commitAllowingStateLoss()
        val completeRunnable = Runnable {
            practiceOverlayDismissRunnable = null
            completeTasksOverlayDismiss("finishTasksOverlayAnimated:$caller", fromDailyQuestion)
        }
        practiceOverlayDismissRunnable = completeRunnable
        binding.root.postDelayed(completeRunnable, practiceOverlayExitAnimMs)
    }

    /**
     * Görevler sekmesinden açılan abacus overlay (günlük soru vb.) kapandığında:
     * host GONE, back stack, Tasks show, touch blocker ve chrome kilidi.
     */
    fun finishOverlayReturnToTasks(caller: String, fromDailyQuestion: Boolean = false) {
        if (!::binding.isInitialized) return
        practiceOverlayDismissRunnable?.let { binding.root.removeCallbacks(it) }
        practiceOverlayDismissRunnable = null
        logTouchDiag("finishOverlayReturnToTasks.BEFORE:$caller")
        val fm = supportFragmentManager
        fm.executePendingTransactions()
        beginAbacusOverlayDismissForSeasonGate()
        purgeAbacusOverlayHosts("finishOverlayReturnToTasks:$caller")
        val tasks = fm.findFragmentById(R.id.fragmentContainerID)
        // [finishTasksOverlayAnimated]'daki ile aynı sebep: Görevler görünmeden önce.
        if (fromDailyQuestion) (tasks as? TasksFragment)?.onDailyQuestionClosing()
        if (tasks is TasksFragment && tasks.isHidden) {
            fm.beginTransaction().show(tasks).commitAllowingStateLoss()
            fm.executePendingTransactions()
        }
        binding.abacusFragmentContainer.visibility = View.GONE
        binding.root.post {
            completeTasksOverlayDismiss("finishOverlayReturnToTasks:$caller", fromDailyQuestion)
        }
    }

    private fun completeTasksOverlayDismiss(caller: String, fromDailyQuestion: Boolean = false) {
        checkAndShowInterstitialAdIfAllowed("completeTasksOverlayDismiss") {
            if (!::binding.isInitialized) return@checkAndShowInterstitialAdIfAllowed
            forcingAbacusOverlayDismissForSeasonGate = false
            binding.abacusFragmentContainer.visibility = View.GONE
            dismissMapLessonOverlayChrome()
            releasePracticeTouchBlocker()
            releaseLessonActionTouchBlocker()
            ensureChromeUnlockedAfterOverlayDismiss(caller)
            logTouchDiag("completeTasksOverlayDismiss:$caller")
            // Reklam akışı bitti (ya da hiç reklam yoktu): yeni seri sorusunun sırası.
            // Reklamdan ÖNCE sorulsaydı reklam sorunun üstüne açılırdı.
            if (fromDailyQuestion) {
                // Geri çağrı ders listesi yüklemesinin içinden de gelebiliyor.
                runOnUiThread {
                    (supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? TasksFragment)
                        ?.onDailyQuestionReturnSettled()
                }
            }
        }
    }

    /** [TasksFragment.onResume] için: FM transaction bitince [reconcileAbacusOverlayWhenTasksIsBase] (Map [view.post] ile aynı mantık). */
    fun scheduleReconcileAbacusOverlayWhenTasksIsBase() {
        if (!::binding.isInitialized) return
        binding.root.post {
            reconcileAbacusOverlayWhenTasksIsBase("schedule.tasks")
        }
    }

    /** Görevler tabanındayken boş / hayalet abacus host ve blocker temizliği. */
    fun reconcileAbacusOverlayWhenTasksIsBase(caller: String = "reconcile.tasks") {
        if (!::binding.isInitialized) return
        logTouchDiag("reconcileAbacusOverlayWhenTasksIsBase.BEFORE:$caller")
        val fm = supportFragmentManager
        if (fm.findFragmentById(R.id.fragmentContainerID) !is TasksFragment) return
        fm.executePendingTransactions()
        val active = liveOverlayIn(R.id.abacusFragmentContainer)
        val hostVisible = binding.abacusFragmentContainer.visibility == View.VISIBLE
        // Bu kontrol Görevler'in onResume'unda da çalışıyor, yani ekran bir dış etkinlikten
        // (galeri/Photo Picker) ya da arka plandan dönünce. Kullanıcının açık tuttuğu gerçek
        // ekranlar hayalet sayılmamalı: hata bildirimi ekranı görsel seçilip dönülünce
        // kapanıyordu.
        if (hostVisible && (active is AbacusPracticeFragment || active is BugReportFragment ||
                active is BugReportAdminFragment || active is com.example.app.homework.HomeworkPlayerFragment)
        ) {
            Log.d(MainActivityTouchDiag.LOG_TAG, "[$caller] skip — active ${active.javaClass.simpleName}")
            return
        }
        purgeAbacusOverlayHosts(caller)
        val tasks = fm.findFragmentById(R.id.fragmentContainerID)
        if (tasks is TasksFragment && tasks.isHidden) {
            fm.beginTransaction().show(tasks).commitAllowingStateLoss()
            fm.executePendingTransactions()
        }
        binding.abacusFragmentContainer.visibility = View.GONE
        forcingAbacusOverlayDismissForSeasonGate = false
        dismissMapLessonOverlayChrome()
        releasePracticeTouchBlocker()
        releaseLessonActionTouchBlocker()
        ensureChromeUnlockedAfterOverlayDismiss("reconcile.tasks:$caller")
        logTouchDiag("reconcileAbacusOverlayWhenTasksIsBase.AFTER:$caller")
    }

    private fun ensureChromeUnlockedAfterOverlayDismiss(caller: String) {
        MainActivityChromeBlocker.ensureUnlockedForMapReturn(this, blockingOverlayStillActive = false)
        logChromeBlockerDiagnostic(caller)
    }

    /**
     * Overlay kapanışı: abacus/result host'larını purge eder, harita UI'ını geri yükler.
     * [finalizeMapReturnAfterLessonClaim] ile eşleşir.
     *
     * Çağırmadan önce çağıran overlay fragment kendini FM'den ayırmalı (remove/pop);
     * aksi halde purge sonrası `parentFragmentManager` → IllegalStateException.
     */
    fun prepareMapReturnAfterLessonClaim() {
        if (!::binding.isInitialized) return
        logMapTouchDiag("prepareMapReturn", "ENTER", "forcingDismiss=true host→GONE hedefleniyor")
        // [canConsumePendingLessonProgressAnimations] + [LessonManager.refreshLessonsFromGlobalData] burada
        // çağrılmasın: Chest / MissionChest / LessonResult overlay altında Map RV yenilenince progress animasyonu
        // ekranda görülmeden biter. Tüketim + tam liste yenileme → [MapFragment.notifyVisibleAfterOverlayDismiss]
        // ve [MapFragment.onResume] (finalize → reconcile sonrası).
        activeMapTutorialOverlayFromLesson = false
        claimPathScheduledSeasonGate = true
        beginAbacusOverlayDismissForSeasonGate()
        binding.resultFragmentContainer.visibility = View.GONE
        val base = supportFragmentManager.findFragmentById(R.id.fragmentContainerID)
        if (base is MapFragment || base is PartSelectionFragment) {
            purgeAbacusOverlayHosts("prepareMapReturnAfterLessonClaim")
            restoreMapUiAfterLessonOverlayDismiss()
        }
    }

    /**
     * Asenkron gelen rozet payloads'larını sıraya ekler.
     * Reklam açıksa reklam kapandıktan sonra açar, reklam yoksa anında açar.
     */
    fun enqueuePendingBadgePayloads(
        badgePayloads: List<com.example.app.BadgeLevelUpPayload> = emptyList(),
        badgeStringPayloads: List<String> = emptyList()
    ) {
        if (badgePayloads.isNotEmpty()) pendingBadgePayloadsForAd = badgePayloads
        if (badgeStringPayloads.isNotEmpty()) pendingBadgeStringPayloadsForAd = badgeStringPayloads
        // Eskiden rozet burada DOĞRUDAN açılıyordu ve bu, kuyruktan habersiz ikinci bir
        // yoldu — yeni seri ekranının reklamın altında kalması gibi çakışmaların
        // kaynaklarından biri. Artık yalnızca bayrak yazılıp kuyruk dürtülüyor; açma
        // kararı tek yerde.
        pumpPostLessonQueue("enqueuePendingBadgePayloads")
    }

    /** [prepareMapReturnAfterLessonClaim] sonrası: chrome + sezon reconcile (tek kaynak). */
    fun finalizeMapReturnAfterLessonClaim(
        caller: String,
        badgePayloads: List<com.example.app.BadgeLevelUpPayload> = emptyList(),
        badgeStringPayloads: List<String> = emptyList(),
        // true: bu dönüş türü LESSON olan (chest hariç) bir item'ın claim'inden geliyor —
        // öğretmene sorma tanıtımı yalnızca bu durumda deneniyor.
        isLessonTypeReturn: Boolean = false,
        // false: bu çağrı bir ders/sandık bitişinden DEĞİL, başka bir overlay'in
        // kapanışından geliyor (bkz. RecordFragment). Ayrım şart: bu fonksiyon liderlik
        // tablosu kapatılınca da çağrılıyor ve o zaman "ders bitti" ekranları açılmamalı.
        fromLessonFinish: Boolean = true,
        // false: ders YARIDA BIRAKILDI, ardından hiçbir ödül ekranı gelemez.
        // Tek etkisi zemin kararı; bkz. [postLessonRewardScreensPossible].
        rewardScreensPossible: Boolean = true,
    ) {
        postLessonRewardScreensPossible = rewardScreensPossible
        // Ustalık tanıtım balonu: maratonun bittiği gösterimde değil, sonraki ders dönüşünde çıksın.
        if (fromLessonFinish) com.example.app.mastery.MasteryIntroBubble.onLessonReturn()
        // Devir teslim penceresi burada kapanıyor: artık ne gösterileceği belli (rozet
        // kontrolü başladıysa bayrağı set edilmiş durumda). Bundan sonra zeminin ömrünü
        // normal kural belirliyor: bekleyen iş varsa duruyor, yoksa iniyor.
        postLessonHandoffUntilMs = 0L
        // Yeni tur sorusu burada KUYRUĞA giriyor, açılmıyor. Açma kararı kuyruğun
        // ([pumpPostLessonQueue]) — sırası gelip kapı açıldığı anda.
        //
        // Yarış dersleri (7-8. kısım) istisna: harita yerine kısım seçimi ekranının
        // üstündeki panelden açılıyorlar ve kuyruk harita tabanı istiyor. Soru kuyruğa
        // girseydi kapı hiç açılmaz, soru sırada asılı kalır ve çocuk sonradan bir
        // haritaya girdiğinde alakasız bir anda çıkardı. O dönüşte soru Görevler'deki
        // bağımsız yoldan soruluyor; taban haritayken hiçbir şey değişmiyor.
        val returnsToPartSelection =
            supportFragmentManager.findFragmentById(R.id.fragmentContainerID) is PartSelectionFragment
        if (fromLessonFinish) {
            if (returnsToPartSelection) {
                requestNewStreakPromptOnPartSelection(caller)
            } else if (StreakRepository.needsNewStreakPrompt(this)) {
                newStreakPromptQueued = true
            }
        }
        BadgeDiagnostics.log("MainActivity finalizeMapReturnAfterLessonClaim received payloads: badgePayloads=${badgePayloads.size}, badgeStringPayloads=${badgeStringPayloads.size}")
        logMapTouchDiag("finalizeMapReturn", "BEFORE", "caller=$caller")
        logTouchDiag("finalizeMapReturnAfterLessonClaim.BEFORE:$caller")
        // Öğretmene sorma tanıtımı haritaya bağlı (kapısı harita tabanı istiyor). Yarış
        // dersi dönüşünde bayrak kurulursa kısım seçimi ekranında açılamıyor, bekliyor ve
        // çocuk bir haritaya GİRER GİRMEZ, ortada biten bir ders yokken çıkıyordu (cihazda
        // görüldü). O dönüşte bayrak hiç kurulmuyor.
        val promoReturn = isLessonTypeReturn && !returnsToPartSelection
        // scheduleSeasonGate'in post'u bizim post'umuzdan ÖNCE çalışıp reconcile üzerinden
        // notifyMapVisibleAfterLessonClaim'i parametresiz tetikleyebiliyor; bayrağı burada
        // (senkron) biriktir ki hangi çağrı kazanırsa kazansın kaybolmasın.
        if (promoReturn) {
            pendingLessonTypeReturnForPromo = true
            lockTouchForPendingAskQuestionPromo("finalizeMapReturn:$caller")
        }
        ensureChromeUnlockedAfterMapReturn(caller)
        scheduleSeasonGateAfterAbacusOverlayDismissed()
        // Kuyrukta gösterilecek bir şey varsa harita ERKENDEN kilitleniyor: ekranlar
        // asenkron gecikmelerle (reklam kontrolü, Firestore) geldiği için aradaki boşlukta
        // harita tıklanabilir kalıyordu. Kilidi kuyruk boşalınca bırakıyor
        // (bkz. runPostLessonQueue).
        //
        // Şart önceden yalnızca "rozet ya da rehber var mı" idi; yeni seri ya da rating
        // gösterilecekken kilit hiç uygulanmıyor ve iki pencere arasında harita açık
        // kalıyordu. Burada TEK acquire var — ChromeBlocker sayıcılı, ikinci bir kilit
        // noktası eklemek dengesizlik üretirdi.
        acquirePostLessonQueueTouchLock()
        binding.root.post {
            logMapTouchDiag("finalizeMapReturn", "AFTER_POST", "caller=$caller")
            logTouchDiag("finalizeMapReturnAfterLessonClaim.AFTER:$caller")
            notifyMapVisibleAfterLessonClaim("finalizeMapReturn:$caller", badgePayloads, badgeStringPayloads, promoReturn)
            tryShowPendingMarathonGuideOnMap("finalizeMapReturn:$caller")
        }
    }

    /**
     * Reconcile atlanırsa bile harita listesini ve progress animasyon tüketimini günceller.
     * [MapFragment.notifyVisibleAfterOverlayDismiss] tek kaynak.
     */
    fun notifyMapVisibleAfterLessonClaim(
        caller: String,
        badgePayloads: List<com.example.app.BadgeLevelUpPayload> = emptyList(),
        badgeStringPayloads: List<String> = emptyList(),
        isLessonTypeReturn: Boolean = false,
    ) {
        BadgeDiagnostics.log("notifyMapVisibleAfterLessonClaim CALLED! caller=$caller, badgePayloads=${badgePayloads.size}, badgeStringPayloads=${badgeStringPayloads.size}, adCheckInProgress=$adCheckForBadgeInProgress")
        // Gelen payloads'ları biriktirir — hangi onDone tetiklenirse tetiklensin rozet kaybedilmez.
        if (badgePayloads.isNotEmpty()) pendingBadgePayloadsForAd = badgePayloads
        if (badgeStringPayloads.isNotEmpty()) pendingBadgeStringPayloadsForAd = badgeStringPayloads
        // Aynı gerekçe: erken return'e takılsak bile lesson dönüşü bilgisi kaybolmasın.
        if (isLessonTypeReturn) {
            pendingLessonTypeReturnForPromo = true
            lockTouchForPendingAskQuestionPromo("notifyMapVisible:$caller")
        }
        // Eğer reklam kontrolü zaten uçuştaysa ikinci çağrı sadece payload biriktirir, onDone tekrar tetiklenmez.
        if (adCheckForBadgeInProgress) {
            BadgeDiagnostics.log("notifyMapVisibleAfterLessonClaim SKIPPING checkAndShowInterstitialAdIfAllowed (ad already in progress), caller=$caller")
            return
        }
        adCheckForBadgeInProgress = true
        checkAndShowInterstitialAdIfAllowed("notifyMapVisibleAfterLessonClaim") {
            adCheckForBadgeInProgress = false
            if (!::binding.isInitialized) return@checkAndShowInterstitialAdIfAllowed
            // Bayraklar burada TÜKETİLMİYOR: artık her birini kuyruktaki kendi adımı
            // okuyup siliyor. Burada silinselerdi kuyruk sırası gelince gösterecek bir şey
            // bulamazdı.
            val resolvedBadgePayloads = pendingBadgePayloadsForAd
            val resolvedBadgeStringPayloads = pendingBadgeStringPayloadsForAd
            val resolvedLessonTypeReturn = pendingLessonTypeReturnForPromo
            BadgeDiagnostics.log("notifyMapVisibleAfterLessonClaim onDone: resolvedBadgePayloads=${resolvedBadgePayloads.size}, resolvedStringPayloads=${resolvedBadgeStringPayloads.size}")
            // Promo kilidi: promo HİÇ çalışmayacaksa burada bırakılıyor, yoksa harita
            // kilitli kalır. Eskiden rozet ya da rating varsa da bırakılıyordu çünkü o
            // durumda promo ATLANIYORDU; kuyrukta atlanmıyor, sırasını bekliyor.
            if (!resolvedLessonTypeReturn) {
                releaseAskQuestionPromoLock("noPromoBranch:$caller")
            }
            // Ne gösterileceğine ve hangi sırayla gösterileceğine tek yer karar veriyor.
            pumpPostLessonQueue("notifyMapVisible:$caller")
            val map = supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? MapFragment
            if (map == null || !map.isAdded) {
                LessonProgressDiag.log("MainActivity.notifyMapVisible", "SKIP caller=$caller map=null or not added")
                return@checkAndShowInterstitialAdIfAllowed
            }
            LessonProgressDiag.log("MainActivity.notifyMapVisible", "SCHEDULE caller=$caller")
            val runNotify = Runnable {
                if (!map.isAdded) {
                    LessonProgressDiag.log("MainActivity.notifyMapVisible", "ABORT caller=$caller map detached")
                    return@Runnable
                }
                LessonProgressDiag.log("MainActivity.notifyMapVisible", "RUN caller=$caller")
                map.notifyVisibleAfterOverlayDismiss()
            }
            map.view?.post(runNotify) ?: runNotify.run()
        }
    }

    /**
     * Abonelik akışı ekranda mı: Pro karşılaştırma paneli, plan seçimi ya da Play'in ödeme
     * penceresi (başlatıldı, sonucu henüz gelmedi). Açıksa sebebi, değilse null.
     *
     * ## Neden
     * Reklam sonrası paneldeki "Pro'ya geç" bu akışı açıyor ve panel kendini kapatıyor.
     * Kapılar yalnızca reklam paneline bakıyordu: panel kapandığı an ders sonrası kuyruğu
     * "engel yok" deyip rozet kutlamasını ya da yeni seri sorusunu Pro panelinin ALTINDA
     * açıyordu — kullanıcı abonelikten çıkınca kutlamayı yarısından görüyordu.
     *
     * Rozet, yeni seri, tanıtım, rehber ve Görevler dönüşü bu yüzden akış bitene kadar
     * bekliyor. Kapanan Pro/plan ekranı kuyruğu dürtüyor, ödeme akışının bitişini
     * [BillingManager.onPurchaseFlowEnded] haber veriyor.
     *
     * Pro → plan geçişinde boşluk yok: plan açıldıktan 500 ms SONRA Pro kendini kapatıyor,
     * reklam paneli de Pro'yu açtıktan sonra kapanıyor.
     */
    private fun subscriptionFlowBlockReason(): String? {
        if (dialogStillShowing("ProDiffirent")) return "pro_panel_showing"
        if (dialogStillShowing("Plan")) return "plan_showing"
        // Plan ekranındaki "arkadaşını davet et"ten açılan pencere (09.11.2026): kuyruk onun üstüne açılmasın,
        // kapanınca dürtülüyor (InviteFragment.onDismiss).
        if (dialogStillShowing(InviteFragment.TAG)) return "invite_showing"
        // Başarı anı paneli açıkken geç gelen bir rozet kutlaması onun altına açılmasın; panel kapanınca
        // (ShareMomentDialog.onDismiss) kuyruk dürtülüyor. Panelin kendisi kuyruk boşken açılıyor.
        if (dialogStillShowing(ShareMomentDialog.TAG)) return "share_moment_showing"
        if (::billingManager.isInitialized && billingManager.isPurchaseFlowActive()) {
            return "purchase_flow"
        }
        return null
    }

    /** Harita tabanı görünür; ders/sandık/görev/rozet/sezon kapısı overlay'i yok. */
    fun marathonGuideMapBlockReason(): String? {
        if (!::binding.isInitialized) return "binding_not_initialized"
        val fm = supportFragmentManager
        val base = fm.findFragmentById(R.id.fragmentContainerID)
        if (base !is MapFragment) {
            return "base_not_map:${base?.javaClass?.simpleName ?: "null"}"
        }

        val abacusHostVisible = binding.abacusFragmentContainer.visibility == View.VISIBLE
        val abacus = liveOverlayIn(R.id.abacusFragmentContainer)
        if (abacusHostVisible && abacus != null && isBlockingLessonOverlayFragment(abacus)) {
            return "abacus_overlay:${abacus.javaClass.simpleName} hostVisible=$abacusHostVisible"
        }

        val resultHostVisible = binding.resultFragmentContainer.visibility == View.VISIBLE
        val result = liveOverlayIn(R.id.resultFragmentContainer)
        if (resultHostVisible && result != null && isBlockingLessonOverlayFragment(result)) {
            return "result_overlay:${result.javaClass.simpleName} hostVisible=$resultHostVisible"
        }

        val badge = fm.findFragmentById(R.id.badgeFragmentContainter)
        if (badge != null) {
            return "badge_overlay:${badge.javaClass.simpleName}"
        }

        // Kuyruğun açtığı yeni seri ekranı da burada listeli: listelenmeseydi rehber
        // onun üstüne açılırdı — ilk denemede tam bu oldu.
        if (dialogStillShowing(NewStreakFragment.TAG)) {
            return "new_streak_prompt"
        }

        subscriptionFlowBlockReason()?.let { return it }

        if (GlobalValues.pendingBadgeFirestoreOperation) {
            return "badge_firestore_pending"
        }

        if (adCheckForBadgeInProgress) {
            return "ad_check_in_progress"
        }

        val gateVisible = binding.seasonLeaderboardRewardGateContainer.visibility == View.VISIBLE
        val gate = fm.findFragmentById(R.id.seasonLeaderboardRewardGateContainer)
        if (gateVisible && gate != null) {
            return "season_gate:${gate.javaClass.simpleName} hostVisible=$gateVisible"
        }
        return null
    }

    fun isMapBaseReadyForMarathonGuide(): Boolean {
        val block = marathonGuideMapBlockReason()
        if (block != null) {
            Log.d(MarathonGuideStore.LOG_TAG, "mapNotReady | block=$block")
            return false
        }
        Log.d(MarathonGuideStore.LOG_TAG, "mapReady | ok")
        return true
    }

    /**
     * [marathonGuideMapBlockReason]'a ek olarak, chest akışından (guide/rating/tasks yönlendirmesi)
     * kalan gecikmeli/kuyruktaki durumları da kapsar. null → harita tamamen temiz, AskQuestionOpenFragment
     * güvenle gösterilebilir.
     */
    private fun askQuestionPromoMapBlockReason(): String? {
        marathonGuideMapBlockReason()?.let { return it }
        if (GlobalValues.pendingCupPathRevealPartId != null) return "cup_path_pending"
        if (MarathonGuideStore.isPending(this)) return "guide_pending"
        if (justFinishedChestForRating) return "rating_pending"
        if (supportFragmentManager.findFragmentByTag("AdSkip") != null) return "ad_skip_showing"
        if (supportFragmentManager.findFragmentByTag("AskQuestionOpen") != null) return "already_showing"
        val map = supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? MapFragment
        if (map != null && map.isAdded && map.view != null &&
            map.requireView().findViewById<View>(R.id.guidePanel)?.visibility == View.VISIBLE
        ) {
            return "guide_panel_visible"
        }
        return null
    }

    /**
     * Yalnızca AskQuestionOpen promosunu dener — harita dönüş akışının hiçbir parçasını
     * (rozet, rehber, rating, reklam, sezon kapısı, tasks yönlendirmesi) çalıştırmaz.
     * TutorialFragment → harita gibi, [finalizeMapReturnAfterLessonClaim]'in bilinçli olarak
     * çağrılmadığı yollar için.
     */
    fun tryShowAskQuestionPromoOnly(caller: String) {
        if (!::binding.isInitialized) return
        lockTouchForPendingAskQuestionPromo(caller)
        binding.root.post { maybeShowAskQuestionPromo(caller) }
    }

    /**
     * Pro deneme tanıtımına ([SobiProTrialFragment]) uygun mu: Pro/Premium olmayan, öğretmen
     * olmayan, oturumu açık kullanıcı — VE bu cihaz hoş geldin hediyesini henüz almamış olmalı.
     *
     * Son koşul öğretmen tanıtımından kalma (eskiden vaat danışma kredisiydi); kullanıcı kararıyla
     * (02.11.2026) aynı kişiler korunuyor: hediyeyi daha önce almış cihaz, aynı telefonda ikinci
     * hesapla denemeyi yeniden yaşamaya çalışan kullanıcı demek.
     *
     * Ders dönüşü tanıtımı ve Sobi ekranındaki deneme bağlantısı (MistakeReviewDialog) bu kapıyı
     * paylaşıyor. Öğretmen düğmesinden açılan yol (AskQuestionButtonBinder) bu koşula tabi değil.
     */
    fun isProTrialPromoEligible(): Boolean {
        if (FirebaseAuth.getInstance().currentUser == null) return false
        if (energyManager.getUserRole() == "TEACHER") return false
        // Test anahtarı: plan ve cihaz kredisi kapılarını atlar. Release'de hep false,
        // sebebi [AskQuestionPromoDebug]'da yazıyor.
        if (AskQuestionPromoDebug.forceShow) return true
        val plan = energyManager.getUserPlan()
        if (plan == "Pro" || plan == "Premium") return false
        return WelcomeCreditEligibility.isEligible(applicationContext)
    }

    /**
     * Tanıtımın açılması için gereken LESSON dönüş sayısı.
     *
     * Test anahtarı açıkken 1: her dönüşte açılsın, üç ders çözmek gerekmesin.
     */
    private val askQuestionPromoThreshold: Int
        get() = if (AskQuestionPromoDebug.forceShow) 1
        else ASK_QUESTION_PROMO_LESSON_RETURN_THRESHOLD

    fun isAskQuestionPromoPending(): Boolean = askQuestionPromoPendingLock

    /**
     * Bu lesson dönüşünde promo gösterileceği sayaçtan belliyse haritayı daha reklam kontrolü
     * başlamadan kilitler — rozet/rehberdeki eager lock deseninin aynısı. Promo ekrana gelene
     * (ya da gelmeyeceği netleşene) kadar kilit [releaseAskQuestionPromoLock] ile açılmaz.
     */
    fun lockTouchForPendingAskQuestionPromo(caller: String) {
        if (!::binding.isInitialized || askQuestionPromoPendingLock) return
        if (!isProTrialPromoEligible()) return
        val nextCount = GlobalValues.peekAskQuestionPromoLessonReturnCount(this) + 1
        if (nextCount < askQuestionPromoThreshold) return
        // Günlük sınır dolduysa haritayı boşuna kilitleme; sayaç maybeShow'da sıfırlanacak.
        if (!AskQuestionPromoDebug.forceShow && !GlobalValues.canShowAutoProPromoToday(this)) return

        askQuestionPromoPendingLock = true
        logMapTouchDiag("askQuestionPromo", "LOCK", "caller=$caller nextCount=$nextCount")
        (supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? MapFragment)
            ?.lockTouchForPendingOverlay()
        scheduleAskQuestionPromoLockWatchdog()
    }

    private fun releaseAskQuestionPromoLock(caller: String) {
        if (!askQuestionPromoPendingLock) return
        askQuestionPromoPendingLock = false
        logMapTouchDiag("askQuestionPromo", "UNLOCK", "caller=$caller")
        (supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? MapFragment)
            ?.enableMapTouchRouting()
    }

    private fun scheduleAskQuestionPromoLockWatchdog() {
        binding.root.postDelayed({
            if (!askQuestionPromoPendingLock) return@postDelayed
            // Reklam açıkken kilidi bırakmak, reklam kapanışıyla promo arasında tıklanabilir
            // pencere açar; kontrol bitene kadar bekle.
            if (adCheckForBadgeInProgress) {
                scheduleAskQuestionPromoLockWatchdog()
                return@postDelayed
            }
            releaseAskQuestionPromoLock("watchdog")
        }, ASK_QUESTION_PROMO_LOCK_WATCHDOG_MS)
    }

    /**
     * Pro olmayan/öğretmen olmayan kullanıcıya, türü LESSON olan (chest hariç) bir item'dan haritaya
     * her dönüşte 1 artan sayaç 3'e ulaşınca Sobi'nin Pro deneme tanıtımını ([SobiProTrialFragment];
     * eskiden AskQuestionOpenFragment) otomatik gösterir. Adlardaki "AskQuestionPromo" o günden kalma.
     * Guide/rozet/rating/tasks yönlendirmesiyle üst üste binmesin diye [askQuestionPromoMapBlockReason]
     * ile kapılanır; harita o an temiz değilse sayaç sıfırlanmaz — sonraki lesson dönüşünde tekrar denenir.
     */
    private fun maybeShowAskQuestionPromo(caller: String) {
        if (!::binding.isInitialized) return
        if (!isProTrialPromoEligible()) {
            releaseAskQuestionPromoLock("notEligible:$caller")
            return
        }

        val count = GlobalValues.incrementAskQuestionPromoLessonReturnCount(this)
        if (count < askQuestionPromoThreshold) {
            releaseAskQuestionPromoLock("belowThreshold:$caller")
            return
        }
        // Günlük sınır (en çok 3 otomatik gösterim): doluysa gösterilmiş gibi sayacı sıfırla ki
        // bir sonraki deneme 3 dönüş sonra olsun; her dönüşte yeniden denemesin.
        if (!AskQuestionPromoDebug.forceShow && !GlobalValues.canShowAutoProPromoToday(this)) {
            GlobalValues.resetAskQuestionPromoLessonReturnCount(this)
            logMapTouchDiag("askQuestionPromo", "DAILY_CAP", "caller=$caller count=$count")
            releaseAskQuestionPromoLock("dailyCap:$caller")
            return
        }
        tryShowAskQuestionPromo(caller, count, attempt = 0)
    }

    /**
     * Promoyu göstermeyi dener. Blok sebebi geçici olabileceği için (rozet Firestore kontrolü,
     * reklam kontrolü, görev paneli kapanışı) kısa aralıklarla tekrar denenir; harita temizlenir
     * temizlenmez promo ~[ASK_QUESTION_PROMO_RETRY_INTERVAL_MS] içinde açılır. Her denemede kapı
     * yeniden değerlendirildiği için gerçekten bir overlay açıldıysa (rozet/rehber/rating) promo
     * hiç gösterilmez, sayaç da sıfırlanmaz.
     */
    private fun tryShowAskQuestionPromo(caller: String, count: Int, attempt: Int) {
        if (!::binding.isInitialized) return
        // Gecikmeli denemede activity kapanmış/state kaydedilmiş olabilir; show() o durumda çöker.
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) {
            releaseAskQuestionPromoLock("activityGone:$caller")
            return
        }
        val blockReason = askQuestionPromoMapBlockReason()
        if (blockReason != null) {
            if (attempt >= ASK_QUESTION_PROMO_MAX_ATTEMPTS) {
                logMapTouchDiag("askQuestionPromo", "GIVE_UP", "caller=$caller reason=$blockReason count=$count")
                releaseAskQuestionPromoLock("retriesExhausted:$caller")
                return
            }
            if (attempt == 0) {
                logMapTouchDiag("askQuestionPromo", "WAIT", "caller=$caller reason=$blockReason count=$count")
            }
            binding.root.postDelayed(
                { tryShowAskQuestionPromo(caller, count, attempt + 1) },
                ASK_QUESTION_PROMO_RETRY_INTERVAL_MS,
            )
            return
        }
        GlobalValues.resetAskQuestionPromoLessonReturnCount(this)
        GlobalValues.recordAutoProPromoShown(this)
        logMapTouchDiag("askQuestionPromo", "SHOW", "caller=$caller count=$count attempt=$attempt")
        SobiProTrialFragment
            .newInstance(AnalyticsLogger.PROMO_TRIGGER_SOBI_AUTO)
            .show(supportFragmentManager, SobiProTrialFragment.TAG)
        // Dialog penceresi bir sonraki frame'de öne gelir; kilidi ondan önce bırakma.
        binding.root.post { releaseAskQuestionPromoLock("shown:$caller") }
    }

    /**
     * Eskiden yalnızca maraton rehberini denerdi; artık ders sonrası kuyruğunu dürtüyor.
     *
     * Adı ve imzası korundu: bu fonksiyon DOKUZ ayrı yerden çağrılıyor (MapFragment,
     * BadgeFragment, ChestFragment, ChestResult…) ve hepsi aslında aynı şeyi söylüyor:
     * "bir şeyler yatıştı, sırada ne varsa gösterilebilir". Dokuz çağrı yerini
     * değiştirmek yerine anlamı tek yerde genişletmek hem daha az riskli hem daha doğru.
     */
    fun tryShowPendingMarathonGuideOnMap(caller: String) {
        pumpPostLessonQueue(caller)
    }

    /** LessonResult → ChestFragment: result overlay host'u görünür yap. */
    fun showResultOverlayHost() {
        if (!::binding.isInitialized) return
        binding.resultFragmentContainer.visibility = View.VISIBLE
    }

    /** Quit / ders overlay kapanınca: bir sonraki karede reconcile ve sezon kapısı. [beginAbacusOverlayDismissForSeasonGate] ayrı çağrılır. */
    fun scheduleSeasonGateAfterAbacusOverlayDismissed() {
        if (!::binding.isInitialized) return
        logMapTouchDiag("scheduleSeasonGate", "SCHEDULED", "post→reconcile")
        logChromeBlockerDiagnostic("scheduleSeasonGate.enter")
        pendingSeasonGateReconcileRunnable?.let { binding.root.removeCallbacks(it) }
        val runnable = Runnable {
            pendingSeasonGateReconcileRunnable = null
            try {
                reconcileAbacusOverlayWhenMapIsBase()
                ensureChromeUnlockedAfterMapReturn("scheduleSeasonGate.afterReconcile")
                requestSeasonLeaderboardRewardGateIfPending()
                logMapTouchDiag("scheduleSeasonGate", "POST_DONE", "reconcile bitti")
            } finally {
                forcingAbacusOverlayDismissForSeasonGate = false
                logChromeBlockerDiagnostic("scheduleSeasonGate.post.done")
            }
        }
        pendingSeasonGateReconcileRunnable = runnable
        binding.root.post(runnable)
    }

    /** Bekleyen sezon reconcile'ı iptal et (sheet'ten overlay açılırken çalıştırma — Record'u siler). */
    fun cancelPendingSeasonGateReconcile() {
        pendingSeasonGateReconcileRunnable?.let { binding.root.removeCallbacks(it) }
        pendingSeasonGateReconcileRunnable = null
    }

    /**
     * Bottom sheet'ten Record/Abacus: bekleyen gate iptal, FM boşalınca transaction.
     */
    fun runAbacusOverlayTransaction(caller: String, block: () -> Unit) {
        if (!::binding.isInitialized) {
            block()
            return
        }
        cancelPendingSeasonGateReconcile()
        if (supportFragmentManager.findFragmentById(R.id.fragmentContainerID) is MapFragment) {
            forcingAbacusOverlayDismissForSeasonGate = false
        }
        lessonSheetOverlayNavigationDepth++
        binding.root.post {
            try {
                supportFragmentManager.executePendingTransactions()
                android.util.Log.d("LessonFlowDbg", "[$caller] overlay tx")
                block()
            } finally {
                lessonSheetOverlayNavigationDepth =
                    (lessonSheetOverlayNavigationDepth - 1).coerceAtLeast(0)
            }
        }
    }

    fun logChromeBlockerDiagnostic(caller: String) {
        MainActivityChromeBlocker.logDiagnostic(caller, this)
    }

    /**
     * ChestResult [onDestroyView] → [release] atlanırsa alt bar kilitli kalır; Map tabanında güvenlik ağı.
     */
    fun ensureChromeUnlockedAfterMapReturn(caller: String) {
        if (!::binding.isInitialized) return
        val fm = supportFragmentManager
        val base = fm.findFragmentById(R.id.fragmentContainerID)
        if (base !is MapFragment && base !is PartSelectionFragment) return
        fm.executePendingTransactions()
        val abacus = liveOverlayIn(R.id.abacusFragmentContainer)
        val blockingOverlay =
            binding.abacusFragmentContainer.visibility == View.VISIBLE &&
                abacus != null &&
                fragmentBlocksSeasonLeaderboardGate(abacus)
        MainActivityChromeBlocker.ensureUnlockedForMapReturn(this, blockingOverlay)
    }

    /** Map [onResume]: yalnızca overlay host açık veya abacus'ta fragment varken reconcile (soğuk açılışta Map stack'ine dokunma). */
    fun shouldReconcileAbacusOverlayOnMapResume(): Boolean {
        if (!::binding.isInitialized) return false
        if (firstTutorialOverlayBootstrapActive) return false
        if (supportFragmentManager.findFragmentById(R.id.fragmentContainerID) !is MapFragment) return false
        if (forcingAbacusOverlayDismissForSeasonGate) return true
        val orphan = liveOverlayIn(R.id.abacusFragmentContainer)
        val result = binding.abacusFragmentContainer.visibility == View.VISIBLE ||
            (orphan != null && fragmentBlocksSeasonLeaderboardGate(orphan))
        logFirstTutorial(
            "shouldReconcileOnMapResume",
            "result=$result orphan=${orphan?.javaClass?.simpleName} ${overlaySnapshot("shouldReconcile")}",
        )
        return result
    }

    fun reconcileAbacusOverlayWhenMapIsBase() {
        logMapTouchDiag("reconcile", "ENTER", "forcingDismiss=$forcingAbacusOverlayDismissForSeasonGate")
        logFirstTutorial("reconcile.enter", overlaySnapshot("reconcile.enter"))
        if (!::binding.isInitialized) return
        val fm = supportFragmentManager
        fm.executePendingTransactions()
        if (fm.findFragmentById(R.id.fragmentContainerID) !is MapFragment) {
            logMapTouchDiag("reconcile", "SKIP_NOT_MAP", "")
            logFirstTutorial("reconcile.skip", "base is not MapFragment")
            return
        }
        if (lessonSheetOverlayNavigationDepth > 0) {
            logMapTouchDiag("reconcile", "SKIP_LESSON_SHEET_DEPTH", "depth=$lessonSheetOverlayNavigationDepth")
            logFirstTutorial("reconcile.skip", "lessonSheetOverlayNavigationDepth>0")
            return
        }
        // BUG FIX: LessonResult.claimButton'ın GO_TO_CHEST dalı, ChestFragment'i resultFragmentContainer'a
        // ekleyip LessonResult'ı abacusFragmentContainer'dan kaldırıyor (senkron commit). Bu kaldırma bazen
        // MapFragment.onResume()'u (→ bu fonksiyonu) tetikliyor; o anda abacusFragmentContainer boş olduğu için
        // aşağıdaki activeOverlay kontrolü hiçbir şey yakalamıyordu ve henüz kullanıcı görmeden/tıklamadan
        // resultFragmentContainer (ChestFragment) GONE yapılıp direkt haritaya dönülüyordu — ders ilerlemesi
        // hiç kaydedilmeden. resultFragmentContainer'ı da abacusFragmentContainer ile aynı şekilde kontrol et.
        if (!forcingAbacusOverlayDismissForSeasonGate) {
            val resultOverlay = liveOverlayIn(R.id.resultFragmentContainer)
            val resultHostVisible = binding.resultFragmentContainer.visibility == View.VISIBLE
            if (resultOverlay != null && resultHostVisible && fragmentBlocksSeasonLeaderboardGate(resultOverlay)) {
                logMapTouchDiag(
                    "reconcile",
                    "SKIP_BLOCKING_OVERLAY",
                    "active=${resultOverlay.javaClass.simpleName} (resultFragmentContainer) hostVisible=true → notifyVisible YOK",
                )
                LessonProgressDiag.log(
                    "MainActivity.reconcile",
                    "SKIP_BLOCKING_OVERLAY active=${resultOverlay.javaClass.simpleName} (resultFragmentContainer) forcingDismiss=$forcingAbacusOverlayDismissForSeasonGate",
                )
                tryShowSeasonLeaderboardRewardGateIfNeeded()
                return
            }
        }
        val activeOverlay = liveOverlayIn(R.id.abacusFragmentContainer)
        if (activeOverlay is RecordFragment &&
            binding.abacusFragmentContainer.visibility == View.VISIBLE
        ) {
            return
        }
        // Aktif ders overlay (host görünür) — hayalet TutorialFragment hariç atlama.
        if (!forcingAbacusOverlayDismissForSeasonGate &&
            activeOverlay != null &&
            fragmentBlocksSeasonLeaderboardGate(activeOverlay)
        ) {
            val hostVisible = binding.abacusFragmentContainer.visibility == View.VISIBLE
            val staleTutorial = isStaleTutorialGhostOverlay(activeOverlay)
            if (hostVisible && !staleTutorial) {
                logMapTouchDiag(
                    "reconcile",
                    "SKIP_BLOCKING_OVERLAY",
                    "active=${activeOverlay.javaClass.simpleName} hostVisible=true → notifyVisible YOK",
                )
                LessonProgressDiag.log(
                    "MainActivity.reconcile",
                    "SKIP_BLOCKING_OVERLAY active=${activeOverlay.javaClass.simpleName} forcingDismiss=$forcingAbacusOverlayDismissForSeasonGate",
                )
                logFirstTutorial(
                    "reconcile.skip",
                    "blocking overlay active=${activeOverlay.javaClass.simpleName}",
                )
                tryShowSeasonLeaderboardRewardGateIfNeeded()
                return
            }
            if (!hostVisible && !staleTutorial &&
                (activeOverlay is TutorialFragment || firstTutorialOverlayBootstrapActive)
            ) {
                binding.abacusFragmentContainer.visibility = View.VISIBLE
                logMapTouchDiag(
                    "reconcile",
                    "RESHOW_ABACUS_HOST",
                    "active=${activeOverlay.javaClass.simpleName} → host VISIBLE yapıldı",
                )
                logFirstTutorial(
                    "reconcile.reShowAbacusHost",
                    "active=${activeOverlay.javaClass.simpleName}",
                )
                tryShowSeasonLeaderboardRewardGateIfNeeded()
                return
            }
            if (staleTutorial) {
                logMapTouchDiag(
                    "reconcile",
                    "PURGE_STALE_TUTORIAL",
                    "active=TutorialFragment hostVisible=$hostVisible → purge devam",
                )
                logFirstTutorial("reconcile.purgeStaleTutorial", overlaySnapshot("purgeStaleTutorial"))
            } else {
                logFirstTutorial(
                    "reconcile.staleGhost",
                    "will remove active=${activeOverlay.javaClass.simpleName}",
                )
            }
        }
        logFirstTutorial(
            "reconcile.willRestoreMapUi",
            "activeOverlay=${activeOverlay?.javaClass?.simpleName ?: "null"} abacusVis=VISIBLE=${binding.abacusFragmentContainer.visibility == View.VISIBLE}",
        )
        for (step in 0 until 6) {
            fm.executePendingTransactions()
            val orphan = liveOverlayIn(R.id.abacusFragmentContainer)
            if (orphan == null || !fragmentBlocksSeasonLeaderboardGate(orphan)) break
            fm.beginTransaction().remove(orphan).commitNowAllowingStateLoss()
            fm.executePendingTransactions()
        }
        restoreMapUiAfterLessonOverlayDismiss()
        forcingAbacusOverlayDismissForSeasonGate = false
        ensureChromeUnlockedAfterMapReturn("reconcile.done")
        notifyMapVisibleAfterLessonClaim("reconcile.done")
        logMapTouchDiag("reconcile", "RESTORE_DONE", "purge+notifyVisible tamamlandı")
        tryShowSeasonLeaderboardRewardGateIfNeeded()
    }

    fun hideSeasonLeaderboardRewardGateContainer() {
        if (!::binding.isInitialized) return
        // replace sırasında eski instance onDestroyView'da çağırınca yeni gate zaten container'da olabilir — GONE yapma.
        if (supportFragmentManager.findFragmentById(R.id.seasonLeaderboardRewardGateContainer) != null) {
            return
        }
        binding.seasonLeaderboardRewardGateContainer.visibility = View.GONE
    }

    /** Sezon ödül kapısı: yerel repo boşsa state dokümanını tekrar okur. */
    fun refreshUserBadgeProgressFromFirestore(onComplete: () -> Unit) {
        val uid = auth.currentUser?.uid ?: run {
            onComplete()
            return
        }
        firestore.collection("users").document(uid).collection("badgeProgress").document("state").get()
            .addOnCompleteListener { task ->
                val snap = task.result
                if (snap != null && snap.exists()) {
                    BadgeProgressRepository.update(BadgeProgressFirestore.userBadgeProgressFromStateSnapshot(snap))
                    requestSeasonLeaderboardRewardGateIfPending()
                }
                onComplete()
            }
    }

    /** [BadgeFragment] sezon liderlik kutlama kuyruğu bittiğinde pending alanını siler. */
    fun onSeasonLeaderboardBadgeCelebrationFinished(ackSeason: Int) {
        val uid = auth.currentUser?.uid ?: return
        firestore.collection("users").document(uid).collection("badgeProgress").document("state")
            .update("pendingLeaderboardRewardSeason", FieldValue.delete())
            .addOnSuccessListener {
                val cur = BadgeProgressRepository.getUserBadgeProgress()
                BadgeProgressRepository.update(cur.copy(pendingLeaderboardRewardSeason = null))
            }
    }
    
    /**
     * Her dokunuş ve tuş olayı buradan geçiyor; çalışma süresi sayacı bunu kullanıyor.
     *
     * Ders ekranlarının içine tek tek kanca koymanın alternatifiydi: dört ekranda dört ayrı
     * doğruluk sorusu yerine tek kapı. Ders ekranlarının hepsi bu activity'de yaşıyor
     * (abacusFragmentContainer / resultFragmentContainer / fragmentContainerID), yani başka
     * bir activity'de aynı kancaya ihtiyaç yok.
     */
    override fun onUserInteraction() {
        super.onUserInteraction()
        StudyTimeTracker.onUserInteraction()
    }

    override fun onResume() {
        super.onResume()
        currentActivity = this
        // Arka plandan dönen kullanıcı splash'ten geçmiyor; zorunlu güncelleme burada da bakılır.
        ForceUpdateManager.checkOnResume(this)
        // Güvenlik ağı: kuyruk reklam açıkken (activity duraklatılmışken) dürtüldüyse
        // "not_resumed" deyip durmuş olabilir. Reklam kapanınca buradan devam ediyor.
        pumpPostLessonQueue("MainActivity.onResume")
        // Harita dışı dönüşlerdeki (kupa testi, günlük soru, yarış dersi) yeni seri sorusu
        // da aynı sebeple burada sürüyor.
        pumpOffMapNewStreakPrompt()
        refreshStreakUi()
        // Seri sunucuda tutuluyor (ödüller ona bakıyor). Uygulama öne geldiğinde oradan
        // tazeleniyor: cihaz değişmiş olabilir, ya da seri başka bir cihazda ilerlemiş.
        StreakSyncService.refreshFromServer(this) { runOnUiThread { refreshStreakUi() } }
        // Ders ekranından çıkıldığında çalışma süresi yazılıyor; alev o anda güncellensin.
        StudyTimeTracker.setOnChangedListener { runOnUiThread { refreshStreakUi() } }
        val prefs = getSharedPreferences("AppPrefs", MODE_PRIVATE)
        val loginStartEverShown = prefs.getBoolean("login_start_ever_shown", false)
        val hasExistingLogin = auth.currentUser != null
        if (loginStartEverShown && !hasExistingLogin) {
            Log.d("kesl",loginStartEverShown.toString())
            Log.d("kesl",hasExistingLogin.toString())
            startActivity(Intent(this, LoginStartActivity::class.java))
            finish()
            return
        }
        if (hasExistingLogin) {
            refreshWalletFromFirestore()
            // Sezon saatini sunucuya göre düzelt. Saatte bir defadan sık istek atmıyor,
            // bu yüzden her onResume'da çağırmak serbest.
            SeasonClock.refreshFromServer()
            SessionDeviceManager.requireLoggedInAndSingleDevice(this) {
                SessionDeviceManager.startSessionHeartbeat(this)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    val appPrefs = getSharedPreferences(PREFS_APP, MODE_PRIVATE)
                    val prompted = appPrefs.getBoolean(KEY_NOTIF_PERMISSION_PROMPTED, false)
                    if (!prompted && !notificationPermissionRequestInFlight) {
                        // Mark before launch to avoid duplicate prompts in repeated onResume calls.
                        appPrefs.edit().putBoolean(KEY_NOTIF_PERMISSION_PROMPTED, true).apply()
                        notificationPermissionRequestInFlight = true
                        requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                MyFirebaseMessagingService.saveCurrentTokenToFirestore()
            }
        }

        // Uygulama aktifken süre takibini başlat
        TimeTracker.startTracking()
        // Abonelik durumunu kontrol et (plan değişmiş olabilir)
        checkSubscriptionAndUpdateEnergy()
        attachSeasonLeaderboardPendingListenerIfLoggedIn()
        refreshPendingSeasonLeaderboardRewardFromFirestore()
        maybeAutoOpenWeeklyCard()
        maybeShowReferralReward()
        requestShareMomentCheck()
        // Davetle kurulduysa (Install Referrer'da kod) ve hesap artık varsa davet edene bağla.
        ReferralAttribution.claimIfPending(this)
    }

    override fun onPause() {
        super.onPause()
        SessionDeviceManager.stopSessionHeartbeat()
        currentActivity = null
        // Dinleyici Activity'ye referans tutuyor; ekran arkaya geçerken bırakılıyor.
        StudyTimeTracker.setOnChangedListener(null)
        // Uygulama background'a geçtiğinde süre takibini durdur
        TimeTracker.stopTracking()
    }

    override fun onStop() {
        super.onStop()
        // Arka plana geçerken: bir Ustalık rakibinin seni geçeceği anı sunucuya ipucu olarak bırak.
        com.example.app.mastery.MasteryNudge.refresh(this)
        SessionDeviceManager.releaseActiveSessionIfOwned(this)
        if (binding.recordingOverlayContainer.visibility == View.VISIBLE) {
            startService(Intent(this, ScreenRecordingService::class.java).setAction(ScreenRecordingService.ACTION_STOP_AND_DISCARD))
            hideRecordingOverlay()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Log.d("MainActivity", "onNewIntent extras = ${intent.extras}")
        handleOpenQuestionIdFromIntent()
        handleDebugIntent()
    }

    /**
     * Bildirime dokunulduğunu sunucuya ve Analytics'e bildirir.
     *
     * NEDEN ÖLÇÜLÜYOR
     *   Hangi bildirimin açıldığını bilmeden yeni bildirim eklemek körlemesine gidiyor:
     *   gönderilmiş ama kimsenin dokunmadığı bir bildirim hata üretmiyor, yalnızca
     *   kullanıcıyı yoruyor. Sunucudaki sayaç aynı zamanda karar veriyor — üst üste
     *   açılmayan konu kendiliğinden susuyor (functions/notifications.js).
     *
     *   Sunucu çağrısı sessizce başarısız olabilir; ölçüm hiçbir zaman kullanıcı akışını
     *   bozmamalı.
     */
    private fun recordNotificationOpenIfAny() {
        val topic = intent?.extras?.getString(EXTRA_NOTIFICATION_TOPIC) ?: return
        if (topic.isEmpty()) return
        intent?.removeExtra(EXTRA_NOTIFICATION_TOPIC)

        val variant = intent?.extras?.getString(EXTRA_NOTIFICATION_VARIANT)
        intent?.removeExtra(EXTRA_NOTIFICATION_VARIANT)
        AnalyticsLogger.notificationOpened(topic, variant)
        // Seri hatırlatmasına dokunuldu: o günün hedefi tamamlanınca "tapped" sayılacak.
        StreakReminderTracker.recordTapped(this, topic)
        FirebaseFunctions.getInstance().getHttpsCallable("recordNotificationOpen")
            .call(mapOf("topic" to topic))
            .addOnFailureListener { e ->
                Log.w("MainActivity", "recordNotificationOpen başarısız (topic=$topic)", e)
            }
    }

    /** Opens QuestionChatFragment when launched from FCM notification (EXTRA_OPEN_QUESTION_ID). */
    private fun handleOpenQuestionIdFromIntent() {
        recordNotificationOpenIfAny()

        // Ustalık "seni geçti": harita yatışınca ilgili ünitenin paneli. Alıcı hesap bu değilse
        // (bildirim başka hesaba gelmişse) açılmaz.
        val masteryUnitId = intent?.extras?.getString(EXTRA_OPEN_MASTERY)
        if (!masteryUnitId.isNullOrEmpty()) {
            val recipient = intent?.extras?.getString(EXTRA_NOTIFICATION_RECIPIENT_UID)
            intent?.removeExtra(EXTRA_OPEN_MASTERY)
            intent?.removeExtra(EXTRA_NOTIFICATION_RECIPIENT_UID)
            val currentUid = auth.currentUser?.uid
            if (currentUid != null && (recipient.isNullOrEmpty() || recipient == currentUid)) {
                openMasteryFromNotification(masteryUnitId)
            }
            return
        }

        // Havuz bildirimi: öğretmeni doğrudan Havuz sekmesine götür. Bildirim "havuzda yeni
        // soru var" diyorsa açılan ekranın havuz olması gerekiyor; yalnızca uygulamayı açmak
        // öğretmeni iki dokunuş uzakta bırakıyordu.
        if (intent?.extras?.getBoolean(EXTRA_OPEN_TEACHER_POOL) == true) {
            intent?.removeExtra(EXTRA_OPEN_TEACHER_POOL)
            if (auth.currentUser != null) {
                changeFragment(NotificationFragment.newForTeacherPool())
            }
            return
        }

        // Yeni ödev: öğrenciye Sorularım → Ödevlerim (havuz bildirimindeki yolla aynı). Alt barda
        // Sorularım işaretleniyor; işaretleme dinleyiciyi tetiklemiyor.
        if (intent?.extras?.getBoolean(EXTRA_OPEN_HOMEWORKS) == true) {
            intent?.removeExtra(EXTRA_OPEN_HOMEWORKS)
            if (auth.currentUser != null) {
                changeFragment(NotificationFragment.newForStudentHomework())
                binding.bottomNavigationID.menu.findItem(R.id.notification)?.isChecked = true
            }
            return
        }

        // Öğrenci ödevi bitirdi (öğretmen): ödevin ayrıntısı, geri tuşuyla kapanabilsin diye yığına.
        val teacherHomeworkId = intent?.extras?.getString(EXTRA_OPEN_TEACHER_HOMEWORK)
        if (!teacherHomeworkId.isNullOrEmpty()) {
            val classId = intent?.extras?.getString(EXTRA_OPEN_TEACHER_HOMEWORK_CLASS).orEmpty()
            intent?.removeExtra(EXTRA_OPEN_TEACHER_HOMEWORK)
            intent?.removeExtra(EXTRA_OPEN_TEACHER_HOMEWORK_CLASS)
            if (auth.currentUser != null && classId.isNotEmpty()) {
                supportFragmentManager.beginTransaction()
                    .replace(
                        R.id.fragmentContainerID,
                        com.example.app.homework.TeacherHomeworkDetailFragment.newInstance(teacherHomeworkId, classId),
                    )
                    .addToBackStack(null)
                    .commit()
            }
            return
        }

        // Sınıf daveti: Kurs ekranı geri tuşuyla kapanabilsin diye haritanın ÜSTÜNE ekleniyor
        // (sohbet bildirimiyle aynı), alt menü sekmesi değiştirilmiyor.
        if (intent?.extras?.getBoolean(EXTRA_OPEN_STUDENT_CLASS) == true) {
            intent?.removeExtra(EXTRA_OPEN_STUDENT_CLASS)
            if (auth.currentUser != null) {
                supportFragmentManager.beginTransaction()
                    .replace(R.id.fragmentContainerID, StudentClassFragment())
                    .addToBackStack(null)
                    .commit()
            }
            return
        }

        val extras = intent?.extras
        Log.d("MainActivity", "handleOpenQuestionIdFromIntent extras = $extras")
        val questionId = extras?.getString(EXTRA_OPEN_QUESTION_ID)
        val recipientFromIntent = extras?.getString(EXTRA_NOTIFICATION_RECIPIENT_UID)
        val currentUid = auth.currentUser?.uid
        Log.d(
            "MainActivity",
            "handleOpenQuestionIdFromIntent questionId = $questionId, recipientFromIntent=$recipientFromIntent, currentUid=$currentUid"
        )

        if (questionId.isNullOrEmpty() || recipientFromIntent.isNullOrEmpty() || currentUid.isNullOrEmpty()) {
            clearNotificationExtras()
            return
        }

        if (currentUid != recipientFromIntent) {
            // Bildirim başka bir kullanıcı için üretilmiş; sadece extras'ı temizle, sohbet açma.
            Log.d("MainActivity", "handleOpenQuestionIdFromIntent: current user != recipient, skipping chat open")
            clearNotificationExtras()
            return
        }

        // Bildirimdeki hedef kullanıcı ile mevcut kullanıcı eşleşiyor → sohbeti aç.
        val fragment = QuestionChatFragment.newInstance(questionId)
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainerID, fragment)
            .addToBackStack(null)
            .commit()

        clearNotificationExtras()
    }

    private var pendingMasteryUnitId: String? = null
    private var masteryOpenDeadlineMs = 0L
    private val masteryOpenRunnable = Runnable { tryOpenPendingMastery() }

    /**
     * "Seni geçti" bildirimi (ve debug kancası): ünitenin Ustalık giriş panelini açar. Ders sonu
     * ekranları / seri / sandık zinciri sürerken beklenir ([tryOpenAbacusCustomization] deseni:
     * bütçeli yeniden deneme). Panel mevcut sarmalla açılıyor: çevrimiçi ve girişli olma kontrolü.
     */
    private fun openMasteryFromNotification(unitId: String) {
        if (!::binding.isInitialized) return
        if (com.example.app.mastery.MasteryUnit.byId(unitId) == null) {
            Log.w("MainActivity", "openMasteryFromNotification: bilinmeyen ünite $unitId")
            return
        }
        pendingMasteryUnitId = unitId
        masteryOpenDeadlineMs = android.os.SystemClock.elapsedRealtime() + STREAK_CELEBRATION_RETRY_BUDGET_MS
        binding.root.removeCallbacks(masteryOpenRunnable)
        binding.root.postDelayed(masteryOpenRunnable, STREAK_CELEBRATION_RETRY_MS)
    }

    private fun tryOpenPendingMastery() {
        val unitId = pendingMasteryUnitId ?: return
        if (!::binding.isInitialized || isFinishing || isDestroyed) return
        val busy = isTopLayerScreenOpen() || postLessonQueueBusy() || postLessonHandoffActive() ||
            offMapNewStreakPromptPending || MainActivityChromeBlocker.currentLockDepth() > 0 ||
            supportFragmentManager.isStateSaved
        if (busy) {
            if (android.os.SystemClock.elapsedRealtime() < masteryOpenDeadlineMs) {
                binding.root.postDelayed(masteryOpenRunnable, STREAK_CELEBRATION_RETRY_MS)
            } else {
                pendingMasteryUnitId = null
            }
            return
        }
        pendingMasteryUnitId = null
        val unit = com.example.app.mastery.MasteryUnit.byId(unitId) ?: return
        requireOnlineAndLoggedInOrLogin { com.example.app.mastery.MasteryDialogs.showEntry(this, unit) }
    }

    private fun clearNotificationExtras() {
        intent?.removeExtra(EXTRA_OPEN_QUESTION_ID)
        intent?.removeExtra(EXTRA_NOTIFICATION_RECIPIENT_UID)
    }
    
    override fun onDestroy() {
        // Yeniden yaratılan activity kendi kancasını kurmuş olabilir; yalnızca bizimkini kaldır.
        if (GlobalValues.onAdReturnArmed === adReturnArmedHook) GlobalValues.onAdReturnArmed = null
        supportFragmentManager.unregisterFragmentLifecycleCallbacks(ActiveLessonTime.lifecycleCallbacks)
        // Bekleyen reklam yükleme denemeleri ölü activity'nin bağlamıyla istek atmasın.
        adManager.release()
        seasonLeaderboardGateRetryLifecycleCallbacks?.let {
            supportFragmentManager.unregisterFragmentLifecycleCallbacks(it)
        }
        seasonLeaderboardGateRetryLifecycleCallbacks = null
        seasonLeaderboardPendingListener?.remove()
        walletListenerRegistration?.remove()
        seasonLeaderboardPendingListener = null
        if (::billingManager.isInitialized) billingManager.end()
        if (binding.recordingOverlayContainer.visibility == View.VISIBLE) {
            startService(Intent(this, ScreenRecordingService::class.java).setAction(ScreenRecordingService.ACTION_STOP_AND_DISCARD))
        }
        hideRecordingOverlay()
        super.onDestroy()
        // Uygulama kapanırken süre takibini durdur
        TimeTracker.stopTracking()
        if (::energyManager.isInitialized) {
            energyManager.destroy()
        }
    }
    
    // ── Günlük hedef kutlaması ──────────────────────────────────────────

    /** Şerit ekranda mı; otomatik gizleme zamanlayıcısı bununla birlikte yönetiliyor. */
    private var streakCelebrationShowing = false

    private val streakCelebrationHideRunnable = Runnable { hideStreakCelebration() }

    // ── Ders sonrası ekran kuyruğu ───────────────────────────────────────────
    //
    // NEDEN VAR
    //   Ders bitince haritaya dönüşe kadar sekiz ayrı şey açılabiliyor. Her biri kendi
    //   yolundan, kendi guard'ıyla tetikleniyordu: rozet İKİ ayrı yoldan, rating ÜÇ ayrı
    //   yerden, maraton rehberi DOKUZ ayrı yerden. Kimse kimseden haberdar değildi, yani
    //   hangisinin görüneceği "kim önce yetişirse"ye kalıyordu: ekranlar birbirinin
    //   üstüne biniyor, reklamın altında kalıyor ya da hiç görünmüyordu.
    //
    // NASIL ÇALIŞIYOR
    //   Her ekranın zaten bir "bekliyor" durumu var (rozet payload'ları,
    //   justFinishedChestForRating, MarathonGuideStore.isPending…). Kuyruk bunları okuyup
    //   SIRAYLA tek tek gösteriyor. Bir şey açıkken kapı ([postLessonQueueBlockReason])
    //   kapalı oluyor ve kuyruk bekliyor; o ekran kapanınca kuyruk yeniden dürtülüyor.
    //
    //   Tetikleme noktası ekranların zaten çağırdığı yerler: tryShowPendingMarathonGuideOnMap
    //   dokuz yerden çağrılıyordu ve artık doğrudan kuyruğu dürtüyor. Yani "işler yatıştı"
    //   sinyali bedavaya geldi, dokuz çağrı yerinin hiçbirine dokunulmadı.
    //
    // SIRA (kullanıcının belirlediği)
    //   reklam → sezon kapısı → rozet → yeni seri → öğretmene sorma → rating →
    //   maraton rehberi → kupa yolu/Tasks
    //
    //   İlk ikisi kuyruğun İÇİNDE değil, ÖNÜNDE: reklam kontrolü
    //   (adCheckForBadgeInProgress) ve sezon kapısı zaten kapıda listeli, yani ikisi de
    //   varken kuyruk hiç başlamıyor. Kendi akışları doğru çalışıyordu; sırayı bozmadan
    //   dokunmamak en az riskli yol.

    /** Ders/sandık bitti, serisi olmayan kullanıcıya yeni tur sorulacak. */
    private var newStreakPromptQueued = false

    /**
     * Kuyruk şu an bir şey gösterebilir mi; gösteremiyorsa sebebi.
     *
     * [marathonGuideMapBlockReason] üzerine kuruluyor — ders katmanları, rozet, reklam
     * kontrolü, sezon kapısı ve Firestore beklemesi orada zaten listeli. Üzerine kuyruğun
     * kendi açtığı ekranlar ekleniyor.
     *
     * DİKKAT: burada yalnızca "şu an bir şey GÖRÜNÜYOR" durumları var. "Bekliyor"
     * durumları (rating bekliyor, rehber bekliyor, kupa yolu bekliyor) BURAYA GİRMEZ —
     * onlar kuyruğun göstereceği şeyler; kapıya koysaydık kuyruk kendi işini kendisi
     * engellerdi.
     */
    private fun postLessonQueueBlockReason(): String? {
        if (!::binding.isInitialized) return "binding_not_initialized"
        // Reklam açıkken activity duraklatılıyor; bu kontrol olmadan ekranlar reklamın
        // ALTINDA açılıp reklam kapanınca ortaya çıkıyordu.
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            return "not_resumed"
        }
        if (isFinishing || isDestroyed) return "activity_gone"
        val fm = supportFragmentManager
        if (fm.isStateSaved) return "state_saved"
        marathonGuideMapBlockReason()?.let { return it }
        if (fm.findFragmentByTag("AdSkip") != null) return "ad_skip_showing"
        if (dialogStillShowing("RatingDialog")) return "rating_showing"
        if (dialogStillShowing("AskQuestionOpen")) return "promo_showing"
        val map = fm.findFragmentById(R.id.fragmentContainerID) as? MapFragment
        if (map != null && map.isAdded && map.view != null &&
            map.requireView().findViewById<View>(R.id.guidePanel)?.visibility == View.VISIBLE
        ) {
            return "guide_panel_visible"
        }
        return null
    }

    /**
     * Bu etiketli dialog GERÇEKTEN ekranda mı.
     *
     * `findFragmentByTag != null` yetmiyor: `onDismiss`, fragment'i kaldıran işlem commit
     * EDİLMEDEN ÖNCE çalışıyor. Kapanan ekran kuyruğu dürttüğünde kendisini hâlâ
     * FragmentManager'da buluyor ve "açığım" diyerek sıradakini engelliyordu.
     *
     * Pencerenin kendisine bakılıyor: dialog kapandığı anda `isShowing` false oluyor, yani
     * kare saymaya gerek kalmıyor.
     */
    private fun dialogStillShowing(tag: String): Boolean {
        val fragment = supportFragmentManager.findFragmentByTag(tag) ?: return false
        if (fragment.isRemoving) return false
        val dialog = (fragment as? androidx.fragment.app.DialogFragment)?.dialog ?: return true
        return dialog.isShowing
    }

    /** Bir sonraki karede çalışacak kuyruk turu; bkz. [pumpPostLessonQueue]. */
    private var postLessonQueuePendingCaller = ""
    private val postLessonQueueRunnable = Runnable {
        runPostLessonQueue(postLessonQueuePendingCaller)
    }

    /**
     * Kuyruğu dürter: kapı açıksa sıradaki bekleyen ekranı açar.
     *
     * "Bir şeyler yatıştı" diyen her yerden çağrılabilir; boşa çağrılması zararsız.
     *
     * ## Neden bir sonraki kare
     * Ekranlar kapanırken dürtüyor (onDismiss / onDestroyView) ama o anda FragmentManager
     * kaldırma işlemini HENÜZ yapmamış oluyor — işlem kuyruğa alındı, çalışmadı. Kapı
     * kontrolü de kapanmakta olan o ekranı "açık" sayıp kuyruğu durduruyordu ve bir daha
     * kimse dürtmediği için sıradaki ekran HİÇ gösterilmiyordu (yeni seri ekranından sonra
     * maraton rehberinin kaybolması tam olarak buydu).
     *
     * Bir kare beklemek FragmentManager'ın işlemini bitirmesine yetiyor. Aynı karedeki
     * birden fazla dürtü de tek tura indiriliyor.
     */
    fun pumpPostLessonQueue(caller: String) {
        // Ustalık tanıtım balonu harita kapalı diye ertelendiyse yeniden denensin.
        com.example.app.mastery.MasteryIntroBubble.onMapSettled()
        if (!::binding.isInitialized) return
        postLessonQueuePendingCaller = caller
        binding.root.removeCallbacks(postLessonQueueRunnable)
        binding.root.post(postLessonQueueRunnable)
    }

    private fun runPostLessonQueue(caller: String) {
        // Tek satırda bütün tablo: kim bekliyor, kapı açık mı. Bir ekranın neden
        // çıkmadığı sorusunun cevabı burada — "bekleyen yok" ile "kapı kapalı" apayrı
        // sorunlar ve ikisini ayırt etmeden tahmin yürütmek zaman kaybettiriyor.
        //
        // Bekçi turları saniyede bir geldiği için yalnızca DEĞİŞEN durum yazılıyor: aynı
        // satırın yetmiş kez tekrarı log'u okunmaz hale getiriyor ve asıl olayı gömmüş oluyor.
        val snapshot = "rozet=${pendingBadgePayloadsForAd.size + pendingBadgeStringPayloadsForAd.size} " +
            "yeniSeri=$newStreakPromptQueued " +
            "promo=$pendingLessonTypeReturnForPromo " +
            "rating=$justFinishedChestForRating " +
            "rehber=${MarathonGuideStore.isPending(this)} " +
            "kupaYolu=${GlobalValues.pendingCupPathRevealPartId != null}"
        if (snapshot != lastQueueSnapshot) {
            lastQueueSnapshot = snapshot
            Log.d(TAG_QUEUE, "tur | caller=$caller $snapshot")
        }
        // Kilit kararı KAPIDAN ÖNCE veriliyor.
        //
        // Eskiden kilit yalnızca kuyruk "bos" dalına ulaştığında bırakılıyordu. Son ekran
        // kapanırken kapı onu hâlâ "açık" saydığı için erken dönülüyor, bekleyen iş de
        // kalmadığı için bekçi kendini iptal ediyor ve kilidi bırakacak kimse kalmıyordu —
        // kullanıcı haritaya hiç dokunamıyordu.
        //
        // Kural tek cümle: kilit, bekleyen iş VARKEN duruyor. Kapının ne dediğinden
        // bağımsız.
        // Kilit/zemin her turda yeniden değerlendiriliyor. Yalnızca `finalizeMapReturn`
        // anında karar vermek yetmiyordu: o an boş görünen kuyruğa bir saniye sonra rozet
        // düşüyor ve aradaki boşlukta harita ortaya çıkıyordu.
        if (postLessonQueueBusy()) {
            acquirePostLessonQueueTouchLock()
        } else {
            releasePostLessonQueueTouchLock(caller)
        }

        // Kapı iki aşamalı: önce GÖRÜNEN engeller, sonra AÇILMAKTA olan adım.
        //
        // İkincisi olmadan şu oluyordu: rozet adımı ekranını `post` + `commit` ile açıyor,
        // aradan geçen bir tur ise fragment'i FragmentManager'da henüz bulamadığı için
        // kapıyı açık sanıp sıradaki adımı (yeni seri) da açıyordu. İkisi üst üste
        // biniyordu.
        var block = postLessonQueueBlockReason()
        var settleDelayMs = 0L
        if (block == null) {
            settleDelayMs = postLessonStepSettlingRemainingMs()
            if (settleDelayMs > 0L) block = "step_settling:$postLessonStepLaunchedName"
        }
        if (block != null) {
            // Yarış dersi dönüşü istisnası: taban kısım seçimiyken kapı hep kapalı
            // (harita tabanı istiyor), ama rozet kutlamasının haritaya ihtiyacı yok.
            // Yalnızca o adım, kendi kapısıyla deneniyor; bkz. [showBadgeOnPartSelectionStep].
            if (showBadgeOnPartSelectionStep(caller)) {
                queueLoggedEmpty = false
                return
            }
            if (block != lastQueueBlockReason) {
                lastQueueBlockReason = block
                Log.d(TAG_QUEUE, "bekliyor | caller=$caller block=$block")
            }
            if (settleDelayMs > 0L) {
                // Pencere dolar dolmaz bir tur: bekçinin saniyelik turunu beklemek,
                // açılmayan bir adımdan (ör. uygun olmayan tanıtım) sonra sıradakini
                // gereksiz yere geciktiriyor.
                binding.root.removeCallbacks(postLessonStepSettleRunnable)
                binding.root.postDelayed(postLessonStepSettleRunnable, settleDelayMs)
            }
            schedulePostLessonQueueWatchdog()
            return
        }
        lastQueueBlockReason = null
        // Bir adım çalıştıysa ilerleme var: bekçinin süresi baştan başlasın.
        postLessonQueueWatchdogDeadlineMs = 0L
        // `||` kısa devre yaptığı için sıra aynen korunuyor: ilk true dönen adım
        // gösteriyor, alttakiler o tur hiç denenmiyor.
        val shown = showBadgeStep(caller) ||
            showNewStreakStep(caller) ||
            showAskQuestionPromoStep(caller) ||
            showRatingStep(caller) ||
            showMarathonGuideStep(caller) ||
            showCupPathStep(caller)
        if (shown) {
            queueLoggedEmpty = false
            // Ekran geldi: artık beklemiyoruz, gösterge zeminin üzerinde asılı kalmasın.
            hidePostLessonSpinner()
            return
        }
        // Hiçbir adım açılmadı. Denenen ama açılmayan bir adım (ör. uygunluk kontrolünde
        // elenen rating) pencereyi kurmuş olabilir; açılan ekran yoksa beklenecek bir şey
        // de yok, zemin fazladan asılı kalmasın.
        postLessonStepLaunchedAtMs = 0L
        // Kilit yukarıda bırakıldı (bekleyen iş yoktu), burada yalnızca iz düşüyor.
        if (!queueLoggedEmpty) {
            queueLoggedEmpty = true
            Log.d(TAG_QUEUE, "bos | caller=$caller")
        }
    }

    /** Log tekrarını önleyen son durumlar; teşhis değeri aynı, gürültü yok. */
    private var lastQueueSnapshot = ""
    private var lastQueueBlockReason: String? = null
    private var queueLoggedEmpty = false

    /**
     * Harita dokunma kilidini bırakır ve bekçiyi durdurur.
     *
     * Ölçüt süre değil kuyruğun kendisi: kuyrukta iş varken kilit duruyor, iş bitince
     * bırakılıyor. Boşa çağrılması zararsız — [MapFragment.enableMapTouchRouting] kendi
     * guard'larını da uyguluyor ve ChromeBlocker fazladan release'i yok sayıyor.
     */
    /**
     * Kuyruğun harita kilidi şu anda BİZİM tarafımızdan tutuluyor mu.
     *
     * [MainActivityChromeBlocker] sayıcılı: acquire ve release birebir eşleşmeli. Bu bayrak
     * olmadan kuyruk, başka bir akışın (sandık, görev paneli) kilidini düşürebilirdi —
     * boş bir kuyruk turu her ekran dönüşünde yaşanabiliyor.
     */
    private var postLessonQueueLockHeld = false

    /**
     * Kuyruk meşgul mü — henüz ELDE OLMAYAN ama yolda olanlar dahil.
     *
     * [hasPostLessonQueueWork] yalnızca "şu an gösterilmeyi bekleyen" şeyleri sayar.
     * Rozetler ise asenkron geliyor: `finalizeMapReturn` anında payload'lar henüz boş,
     * Firestore işlemi uçuşta ve rozet bir saniye sonra düşüyor. Zemin kararı yalnızca
     * eldekine bakınca, sandık + rozet olan bir derste zemin hiç açılmıyor ve rozet
     * gelene kadar harita görünüyordu.
     *
     * Reklam kontrolü de burada: reklam kapanıp rozet açılana kadarki boşluk da aynı
     * pencerenin parçası.
     */
    private fun postLessonQueueBusy(): Boolean =
        postLessonHandoffActive() ||
            // Açılmakta olan adım da "elde" sayılıyor: adım bekleyen işi tükettiği an
            // kuyruk boş görünüyor ama ekran henüz gelmemiş oluyor. Zemin o aralıkta
            // inerse harita bir kare görünüp kayboluyor.
            (postLessonStepHoldsBackdrop && postLessonStepSettlingRemainingMs() > 0L) ||
            hasPostLessonBackdropWork() ||
            GlobalValues.pendingBadgeFirestoreOperation ||
            // Reklam kontrolü zemini tutuyor çünkü reklam kapanıp rozet açılana kadarki
            // boşluk da aynı pencerenin parçası — o aralıkta harita görünmemeli.
            //
            // Ama ders YARIDA bırakıldıysa reklamdan sonra gelecek bir şey yok. Kontrol
            // yine de çalışıyor ve bir an sürüyor; zemin ona göre kalkınca kullanıcı
            // haritayı değil önce düz zemini görüyor, zemin sonra iniyordu. Log'daki
            // "block=ad_check_in_progress" satırı tam olarak bu.
            (postLessonRewardScreensPossible && adCheckForBadgeInProgress)

    /**
     * Zeminin kalkmasını gerektiren iş var mı.
     *
     * [hasPostLessonQueueWork]'ten tek farkı öğretmene sorma tanıtımını SAYMAMASI.
     *
     * O tanıtım bir "belki": uygunluk ve sayaç eşiği ancak adım çalışınca belli oluyor ve
     * çoğu dönüşte hiç açılmıyor. Zemin ona göre kalkınca, türü LESSON olan bir dersten
     * çıkan kullanıcı haritayı değil önce düz zemini görüyor, zemin sonra iniyordu —
     * gösterilecek hiçbir şey olmadan. Türü CHEST olanlarda bu yaşanmıyordu çünkü orada
     * tanıtım sıraya hiç girmiyor.
     *
     * Açıldığında zemine ihtiyacı da yok: kendi penceresi olan bir dialog, haritanın
     * üstüne kendi çizimiyle geliyor. Kuyruk sırasında yerini koruyor ([hasPostLessonQueueWork]
     * onu hâlâ sayıyor), yalnızca zemin kararının dışında.
     */
    private fun hasPostLessonBackdropWork(): Boolean =
        pendingBadgePayloadsForAd.isNotEmpty() ||
            pendingBadgeStringPayloadsForAd.isNotEmpty() ||
            newStreakPromptQueued ||
            justFinishedChestForRating ||
            MarathonGuideStore.isPending(this) ||
            GlobalValues.pendingCupPathRevealPartId != null

    /**
     * Zemini ve kilidi ERKEN kaldırır; sandık rozet işlemini başlatırken çağırıyor.
     *
     * Kuyruk zemini `finalizeMapReturn` anında kaldırıyordu ama sandığın kendi ekranı daha
     * ÖNCE görünmez oluyor (bkz. ChestFragment'teki chest_closed dinleyicisi). Aradaki
     * birkaç karede harita açığa çıkıyor ve rozet gelene kadar görünüyordu.
     *
     * İş yolda değilse hiçbir şey yapmıyor, iki kez çağırmak da zararsız.
     */
    fun raisePostLessonQueueOverlayEarly() {
        acquirePostLessonQueueTouchLock()
    }

    /**
     * Ders sonrası bir ekran KAPANMAYA BAŞLARKEN zemini devir teslim olarak kaldırır.
     *
     * ## Neden koşulsuz
     * Kapanış bir kayma animasyonu ve bu sırada arkada bilerek harita gösteriliyordu
     * (bkz. NewChestFragment, LessonResult). O anda kuyrukta henüz hiçbir şey "yolda"
     * görünmüyor — rozet kontrolü daha başlamamış — dolayısıyla koşullu kaldırma işe
     * yaramıyordu.
     *
     * Mantık tersine çevrildi: artık haritayı KAPATMAYA çalışmıyoruz, ne göstereceğimiz
     * belli olana kadar HİÇ AÇMIYORUZ. Gösterilecek bir şey yoksa kuyruk bir sonraki
     * turunda zemini indiriyor ve harita yumuşakça geliyor.
     *
     * ## Ne zaman çağrılmalı
     * Kapanış animasyonu BAŞLAMADAN ÖNCE. Animasyon bittikten sonra çağrılırsa zemin
     * haritanın üstüne GEÇ geliyor: kullanıcı önce haritayı görüyor, sonra zemin kapatıyor,
     * sonra tekrar açılıyor — tamamlanmış bir dersin sonuç ekranında yaşanan buydu.
     *
     * @param caller Log'da görünecek çağrı yeri.
     */
    fun raisePostLessonBackdropForHandoff(caller: String) {
        // Devir teslim penceresi: bu süre boyunca kuyruk "boş" görünse bile zemin inmiyor.
        //
        // Bu olmadan devir teslim kendi kuralımıza takılıyordu: zemin kalkıyor, hemen
        // ardından kuyruk "bekleyen bir şey yok" deyip 12 ms sonra indiriyor, rozet kontrolü
        // ise ancak 300 ms sonra başlıyordu. Aradaki boşlukta harita açığa çıkıyordu.
        //
        // Pencere ne olacağı BELİRLENİNCE kapanıyor ([finalizeMapReturnAfterLessonClaim]);
        // buradaki süre yalnızca o hiç gelmezse (ör. mağaza sandığı) zeminin asılı
        // kalmaması için.
        postLessonHandoffUntilMs =
            android.os.SystemClock.elapsedRealtime() + POST_LESSON_HANDOFF_GRACE_MS
        acquirePostLessonQueueTouchLock(force = true)
        pumpPostLessonQueue(caller)
    }

    /**
     * Bu dönüşün ardından bir ödül ekranı gelebilir mi.
     *
     * Ders yarıda bırakıldığında false: ortada bitmiş bir şey yok, yani rozet de sandık da
     * gelmeyecek. Tek etkisi zemin kararı — [postLessonQueueBusy] içindeki reklam kontrolü
     * terimi buna bakıyor, sebebi orada yazıyor.
     */
    private var postLessonRewardScreensPossible = true

    /** Devir teslim penceresinin bitiş anı (monoton saat); 0 = pencere kapalı. */
    private var postLessonHandoffUntilMs = 0L

    /** Son açılan adımın başlangıç anı (monoton saat); 0 = yerleşme penceresi kapalı. */
    private var postLessonStepLaunchedAtMs = 0L

    /** Son açılan adımın adı; yalnızca log ve teşhis için. */
    private var postLessonStepLaunchedName = ""

    /** Son açılan adım yerleşirken zeminin de durması gerekiyor mu; bkz. [logStepLaunch]. */
    private var postLessonStepHoldsBackdrop = true

    /**
     * Açılmakta olan adımın yerleşmesine kalan süre; 0 = yerleşmiş ya da pencere yok.
     *
     * Durum DEĞİŞTİRMİYOR: hem kapı hem de zemin kararı bunu okuyor ve birinin okuması
     * diğerinin cevabını değiştirmemeli.
     */
    private fun postLessonStepSettlingRemainingMs(): Long {
        if (postLessonStepLaunchedAtMs == 0L) return 0L
        val remaining = postLessonStepLaunchedAtMs + POST_LESSON_STEP_SETTLE_MS -
            android.os.SystemClock.elapsedRealtime()
        return if (remaining > 0L) remaining else 0L
    }

    /**
     * Bir adımın açıldığını log'a yazar ve yerleşme penceresini kurar.
     *
     * @param settles Adımın ekranı bir kare sonra gelecekse true; pencere boyunca kuyruk
     *   sıradakini açmıyor. Rehber ve kupa yolu false: ikisi zemini bilerek indiriyor
     *   (rehber paneli haritanın içinde yaşıyor, kupa yolu ise haritadan çıkıyor), pencere
     *   kurulsaydı zemin onların üstüne geri gelirdi.
     * @param holdsBackdrop Adım yerleşirken zeminin de durması gerekiyor mu. Öğretmene
     *   sorma tanıtımı false: sıra beklemesi gerekiyor (kendi penceresi commit edilene
     *   kadar üstüne başka ekran açılmamalı) ama zemine ihtiyacı yok — kendi çizimiyle
     *   haritanın üstüne geliyor. True olsaydı zemin, hiçbir şey gösterilmeyen dönüşlerde
     *   de bir anlığına kalkardı.
     */
    private fun logStepLaunch(
        step: String,
        caller: String,
        settles: Boolean = true,
        holdsBackdrop: Boolean = true,
    ) {
        postLessonStepLaunchedName = step
        postLessonStepHoldsBackdrop = holdsBackdrop
        postLessonStepLaunchedAtMs =
            if (settles) android.os.SystemClock.elapsedRealtime() else 0L
        Log.d(TAG_QUEUE, "$step | caller=$caller")
    }

    /** Yerleşme penceresi dolduğunda tam zamanında bir tur daha; bkz. [runPostLessonQueue]. */
    private val postLessonStepSettleRunnable = Runnable {
        runPostLessonQueue("stepSettled:$postLessonStepLaunchedName")
    }

    private fun postLessonHandoffActive(): Boolean =
        postLessonHandoffUntilMs > 0L &&
            android.os.SystemClock.elapsedRealtime() < postLessonHandoffUntilMs

    private fun acquirePostLessonQueueTouchLock(force: Boolean = false) {
        if (postLessonQueueLockHeld) return
        if (!force && !postLessonQueueBusy()) return
        val map = supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? MapFragment
            ?: return
        postLessonQueueLockHeld = true
        Log.d(TAG_QUEUE, "kilit aliniyor")
        map.lockTouchForPendingOverlay()
        showPostLessonBackdrop()
    }

    /**
     * Haritanın üzerini kapatan opak zemini açar.
     *
     * Kuyruktaki ekranlar ayrı kaplarda yaşıyor (rozet bu layout'ta, yeni seri ve rating
     * kendi pencerelerinde), dolayısıyla aralarındaki geçişlerde harita görünüp
     * kayboluyordu. Hepsini tek bir kaba taşımak haftalarca süren bir iş; zemin aynı
     * hissi tek bir View ile veriyor.
     *
     * Açılış ANINDA, sönüş yumuşak: geçiş başlarken harita bir kare bile görünmemeli,
     * ama kuyruk bittiğinde haritanın aniden "pat" diye belirmesi de sert duruyor.
     */
    private fun showPostLessonBackdrop() {
        if (!::binding.isInitialized) return
        val view = binding.postLessonBackdrop
        view.animate().cancel()
        view.alpha = 1f
        view.visibility = View.VISIBLE
        // Zeminin GERÇEK durumu. "Gösteriyorum" demek yetmiyor: haritanın görünmesinin
        // iki apayrı sebebi olabilir ve çözümleri de farklı — zemin haritanın ALTINDA
        // kalıyor olabilir (z-sırası) ya da çizilmeden önce harita bir süre görünüyor
        // olabilir (zamanlama). Bu satır ikisini ayırıyor.
        view.post {
            Log.d(
                TAG_QUEUE,
                "zemin | gorunur=${view.isShown} olcu=${view.width}x${view.height} " +
                    "z=${view.elevation} alpha=${view.alpha} " +
                    "ekli=${view.isAttachedToWindow}",
            )
        }
        // Bekleme göstergesi gecikmeli: kuyruk hızlı çözülürse hiç görünmüyor.
        view.removeCallbacks(postLessonSpinnerRunnable)
        view.postDelayed(postLessonSpinnerRunnable, POST_LESSON_SPINNER_DELAY_MS)
    }

    /** Zemin açıkken henüz bir ekran gösterilmediyse beklemeyi görünür kılar. */
    private val postLessonSpinnerRunnable = Runnable {
        if (::binding.isInitialized && postLessonQueueLockHeld) {
            binding.postLessonBackdropSpinner.visibility = View.VISIBLE
        }
    }

    private fun hidePostLessonSpinner() {
        if (!::binding.isInitialized) return
        binding.postLessonBackdrop.removeCallbacks(postLessonSpinnerRunnable)
        binding.postLessonBackdropSpinner.visibility = View.GONE
    }

    private fun hidePostLessonBackdrop() {
        if (!::binding.isInitialized) return
        hidePostLessonSpinner()
        val view = binding.postLessonBackdrop
        if (view.visibility != View.VISIBLE) return
        view.animate().cancel()
        view.animate()
            .alpha(0f)
            .setDuration(POST_LESSON_BACKDROP_FADE_MS)
            .withEndAction {
                view.visibility = View.GONE
                view.alpha = 1f
                // Perde kalktı: bekleyen ilerleme animasyonu artık görülebilir.
                (supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? MapFragment)
                    ?.tryConsumePendingLessonProgress("backdropHidden")
            }
            .start()
    }

    /**
     * Harita dokunma kilidini bırakır ve bekçiyi durdurur.
     *
     * Ölçüt süre değil kuyruğun kendisi: kuyrukta iş varken kilit duruyor, iş bitince
     * bırakılıyor. Yalnızca kendi aldığımız kilit bırakılıyor (bkz.
     * [postLessonQueueLockHeld]).
     */
    private fun releasePostLessonQueueTouchLock(caller: String) {
        if (!::binding.isInitialized) return
        if (!postLessonQueueLockHeld) {
            binding.root.removeCallbacks(postLessonQueueWatchdogRunnable)
            postLessonQueueWatchdogDeadlineMs = 0L
            return
        }
        val map = supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? MapFragment
        if (map == null) {
            Log.d(TAG_QUEUE, "kilit BIRAKILAMADI | caller=$caller reason=map_yok")
            schedulePostLessonQueueWatchdog()
            return
        }
        // Bırakma guard'SİZ ve koşulsuz: çağrı kuyruğun kendi acquire'ıyla birebir
        // eşleşiyor. İki denemem de yanlıştı:
        //
        //   • Guard'lı enableMapTouchRouting bırakmayı reddedince borç ödenmemiş kalıyordu.
        //   • Sayaca bakarak "bırakıldı mı" anlamaya çalışmak da tutmadı:
        //     ensureUnlockedForMapReturn sayacı zorla sıfırlayabiliyor, o zaman fark
        //     oluşmuyor ve bekçi boşa saniyede bir dönüp duruyordu.
        //
        // ChromeBlocker sayıcılı olduğu için tek bir release yalnızca BİZİM kilidi düşürüyor;
        // başka bir akış kilidi hâlâ istiyorsa kendi acquire'ı sayacı ayakta tutuyor.
        postLessonQueueLockHeld = false
        Log.d(TAG_QUEUE, "kilit birakildi | caller=$caller")
        map.releasePostLessonQueueTouchLock()
        hidePostLessonBackdrop()
    }

    /**
     * Kuyrukta gösterilmeyi bekleyen bir şey var mı.
     *
     * Harita dokunma kilidi de buna bakıyor ([MapFragment.enableMapTouchRouting]): kuyrukta
     * iş varken harita tıklanabilir olmamalı, yoksa çocuk sıradaki ekran gelmeden bir derse
     * girebiliyor.
     */
    fun hasPostLessonQueueWork(): Boolean =
        pendingBadgePayloadsForAd.isNotEmpty() ||
            pendingBadgeStringPayloadsForAd.isNotEmpty() ||
            newStreakPromptQueued ||
            pendingLessonTypeReturnForPromo ||
            justFinishedChestForRating ||
            MarathonGuideStore.isPending(this) ||
            GlobalValues.pendingCupPathRevealPartId != null

    private var postLessonQueueWatchdogDeadlineMs = 0L
    private val postLessonQueueWatchdogRunnable =
        Runnable { runPostLessonQueue("watchdog") }

    /**
     * Kapı kapalıyken kuyruğu canlı tutar.
     *
     * ## Neden gerekli
     * Kuyruk, açılan ekranın kapanırken kendisini dürtmesine güveniyor. Bir ekran bunu
     * yapmayı unutursa sıradaki ekran SONSUZA KADAR asılı kalıyor — rating dialog'unda
     * tam olarak bu oldu ve maraton rehberi hiç gösterilmedi. Her ekranın kancasını tek
     * tek doğru kurmak yetmiyor; yarın eklenecek bir ekran aynı hatayı tekrarlar.
     *
     * Bekçi sıralamaya karışmıyor, yalnızca "kuyruk tıkandı mı" diye bakıyor. Bekleyen
     * iş yoksa hiç kurulmuyor; bir adım çalıştığında süresi sıfırlanıyor.
     */
    private fun schedulePostLessonQueueWatchdog() {
        if (!::binding.isInitialized) return
        // Bekçi yalnızca bekleyen ekran için değil, BİRAKILMAMIŞ KİLİT için de çalışıyor:
        // kilit askıda kalırsa kullanıcı haritaya hiç dokunamıyor ve bu, bir ekranın
        // gösterilememesinden daha kötü.
        if (!postLessonQueueBusy() && !postLessonQueueLockHeld) {
            postLessonQueueWatchdogDeadlineMs = 0L
            binding.root.removeCallbacks(postLessonQueueWatchdogRunnable)
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (postLessonQueueWatchdogDeadlineMs == 0L) {
            postLessonQueueWatchdogDeadlineMs = now + QUEUE_WATCHDOG_BUDGET_MS
        }
        if (now >= postLessonQueueWatchdogDeadlineMs) {
            // Pes ederken haritayı kilitli bırakmamak şart: bekleyen ekran hiç açılamadıysa
            // ve kilit de açılmazsa kullanıcı hiçbir yere dokunamayan bir haritada kalır.
            Log.w(TAG_QUEUE, "bekci BIRAKTI | sure doldu, harita kilidi aciliyor")
            if (postLessonQueueLockHeld) {
                postLessonQueueLockHeld = false
                val map =
                    supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? MapFragment
                map?.releasePostLessonQueueTouchLock()
                hidePostLessonBackdrop()
            }
            return
        }
        binding.root.removeCallbacks(postLessonQueueWatchdogRunnable)
        binding.root.postDelayed(postLessonQueueWatchdogRunnable, QUEUE_WATCHDOG_INTERVAL_MS)
    }

    /** B4 — rozet kutlaması. */
    private fun showBadgeStep(caller: String): Boolean {
        val payloads = pendingBadgePayloadsForAd
        val stringPayloads = pendingBadgeStringPayloadsForAd
        if (payloads.isEmpty() && stringPayloads.isEmpty()) return false
        pendingBadgePayloadsForAd = emptyList()
        pendingBadgeStringPayloadsForAd = emptyList()
        logStepLaunch("rozet", caller)
        if (payloads.isNotEmpty()) {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                BadgeProgressFirestore.openBadgeCelebration(supportFragmentManager, payloads)
            }
        } else {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                supportFragmentManager.beginTransaction()
                    // Yeni seri ekranıyla aynı çizimler: kuyruktaki ekranlar art arda
                    // geliyor ve farklı hızda hareket etmeleri akışı koparıyordu.
                    .setCustomAnimations(
                        R.anim.queue_screen_in,
                        R.anim.queue_screen_out,
                        R.anim.queue_screen_in,
                        R.anim.queue_screen_out,
                    )
                    .replace(
                        R.id.badgeFragmentContainter,
                        BadgeFragment.newLevelUpSequenceInstance(stringPayloads, 0),
                    )
                    .commit()
            }
        }
        return true
    }

    /**
     * Yarış dersi (7-8. kısım) dönüşünde rozet kutlaması.
     *
     * Yarış dersleri kısım seçimi ekranının üstündeki panelden açılıyor; kuyruğun kapısı
     * ise harita tabanı istiyor. Rozet yine de kuyruğa düşüyor (aynı dönüş fonksiyonundan
     * geçiyor), kapı hiç açılmadığı için kutlama gösterilmiyor ve çocuk sonradan bir
     * haritaya girdiğinde alakasız bir anda çıkıyordu — cihazda görüldü.
     *
     * Kuyruğun geri kalanı (zemin, harita kilidi, tanıtım, rehber) haritaya özel olduğu
     * için o tabana taşınmadı; yalnızca bu adım, harita istemeyen kapıyla
     * ([offMapNewStreakBlockReason]) çalışıyor. Bekçi kuyruğu saniyede bir dürttüğü için
     * rozet listesi geç gelse de yakalanıyor.
     *
     * Sıra: reklam → yeni seri sorusu → rozet. Haritadaki sıranın (rozet → yeni seri)
     * tersi, kupa testindekinin aynısı: rozet listesi sunucudan geç geliyor, soru onu
     * beklemiyor.
     */
    private fun showBadgeOnPartSelectionStep(caller: String): Boolean {
        if (pendingBadgePayloadsForAd.isEmpty() && pendingBadgeStringPayloadsForAd.isEmpty()) return false
        val base = supportFragmentManager.findFragmentById(R.id.fragmentContainerID)
            as? PartSelectionFragment ?: return false
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return false
        // Soru sıradaysa önce o açılacak; açıkken de kapı (aşağıda) bekletiyor.
        if (offMapNewStreakPromptPending) return false
        if (offMapNewStreakBlockReason(base) != null) return false
        return showBadgeStep(caller)
    }

    /** B9 — seri kırıksa yeni tur sorusu. */
    private fun showNewStreakStep(caller: String): Boolean {
        if (!newStreakPromptQueued) return false
        newStreakPromptQueued = false
        if (!StreakRepository.needsNewStreakPrompt(this)) return false
        logStepLaunch("yeni seri", caller)
        NewStreakFragment().showNow(supportFragmentManager, NewStreakFragment.TAG)
        return true
    }

    /**
     * B8 — öğretmene sorma tanıtımı (yalnızca LESSON türü dönüşlerde).
     *
     * Kendi uygunluk kontrolü ve sayacı var; uygun değilse hiç açılmıyor ve harita
     * kilidini kendisi bırakıyor. Bu yüzden "açıldı mı" bilgisi burada yok: denendikten
     * sonra kuyruk bir kez daha dürtülüyor, açılmışsa kapı kapalı olduğu için zaten
     * duruyor, açılmamışsa sıradakine geçiliyor.
     */
    private fun showAskQuestionPromoStep(caller: String): Boolean {
        if (!pendingLessonTypeReturnForPromo) return false
        pendingLessonTypeReturnForPromo = false
        logStepLaunch("ogretmene sorma", caller, holdsBackdrop = false)
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            maybeShowAskQuestionPromo("queue:$caller")
            pumpPostLessonQueue("afterPromo:$caller")
        }
        return true
    }

    /** B7 — uygulamayı puanlama. Gösterilmediyse kuyruk devam ediyor. */
    private fun showRatingStep(caller: String): Boolean {
        if (!justFinishedChestForRating) return false
        justFinishedChestForRating = false
        logStepLaunch("rating", caller)
        return AppRatingManager.checkAndShowRatingPrompt(this, 1)
    }

    /** B11 — maraton rehberi (yalnızca haritada). */
    private fun showMarathonGuideStep(caller: String): Boolean {
        if (!MarathonGuideStore.isPending(this)) {
            // Bekleyen rehber YOK. Kuyruk onu engellemedi — hiç sıraya girmemiş.
            // Sebebi MarathonGuide etiketindeki "schedule REJECT" satırında yazıyor
            // (rehber tek seferlik ve yalnızca 1. bölümün ilk sandığında).
            return false
        }
        MarathonGuideStore.logPrefsSnapshot(this, "queue:$caller")
        val map = supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? MapFragment
        if (map == null || !map.isAdded) {
            Log.d(TAG_QUEUE, "rehber ATLANDI | caller=$caller reason=map_yok")
            return false
        }
        logStepLaunch("rehber", caller, settles = false)
        // Rehber paneli MapFragment'in İÇİNDE yaşıyor, yani zeminin ALTINDA kalır.
        // Haritada duran adımlar zemini kaldırmak zorunda.
        hidePostLessonBackdrop()
        val show = Runnable {
            if (map.isAdded) map.maybeShowPendingMarathonGuide(caller)
        }
        map.view?.post(show) ?: show.run()
        return true
    }

    /** B6 — kupa yolu açıldıysa Tasks sekmesine geç. Kuyruğun sonu: haritadan çıkıyoruz. */
    private fun showCupPathStep(caller: String): Boolean {
        if (GlobalValues.pendingCupPathRevealPartId == null) return false
        if (!isMapBaseReadyForMarathonGuide()) return false
        logStepLaunch("kupa yolu", caller, settles = false)
        // Tasks sekmesine geçiliyor; zemin kalkmazsa yeni ekranın üzerinde asılı kalır.
        hidePostLessonBackdrop()
        // Geçiş sırasında dokunmaları pencere düzeyinde engelle.
        window.setFlags(
            android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        )
        binding.root.postDelayed({
            binding.bottomNavigationID.selectedItemId = R.id.explore
        }, 500L)
        return true
    }

    /** Yeni tur ekranı kapandı: kuyruğa devam. [NewStreakFragment.onDismiss] çağırıyor. */
    fun onNewStreakPromptClosed() {
        pumpPostLessonQueue("NewStreakFragment.dismiss")
    }

    // ── Harita dışı dönüşlerde yeni seri sorusu (kupa testi, günlük soru, yarış dersi) ──
    //
    // NE
    //   Haritadan açılmayan üç ders var: Görevler ekranındaki kupa yolu testi (kupa modu,
    //   bölüm 9) ile günlük soru, ve kısım seçimi ekranının üstündeki yarış panelinden
    //   açılan yarış dersleri (7-8. kısım). Nasıl kapanırlarsa kapansınlar (doğru, yanlış,
    //   çıkış düğmesi, geri tuşu) serisi olmayan kullanıcıya haritadaki ders dönüşünde
    //   sorulan soru burada da soruluyor. Koşul aynı
    //   ([StreakRepository.needsNewStreakPrompt]): seri yok ve bugün sorulmadı.
    //
    // NEDEN KUYRUĞUN İÇİNDE DEĞİL
    //   Ders sonrası kuyruğu ([pumpPostLessonQueue]) yalnızca HARİTA tabanında çalışıyor:
    //   kapısı [marathonGuideMapBlockReason] ve adımlarının çoğu (zemin, harita kilidi,
    //   rehber, tanıtım) haritaya özel. Bu dersler ise Görevler'e ya da kısım seçimine
    //   dönüyor. Kuyruğa ikinci bir taban öğretmek, uzun uğraşla dengelenmiş o akışın her
    //   adımını yeniden düşünmek demekti. Burada tek bir ekran açılıyor; kendi kapısı ve
    //   kendi bekleyişi var, kuyruğun hiçbir alanına dokunmuyor.
    //
    // YARIŞ DERSİNİN FARKI
    //   Görevler dönüşünde isteği [TasksFragment] gönderiyor ve reklamın bitmesini kendisi
    //   bekliyor. Yarış dersi ise haritadaki derslerle aynı dönüş fonksiyonundan
    //   ([finalizeMapReturnAfterLessonClaim]) geçiyor; reklam kontrolü oradan bir kare sonra
    //   başlıyor. İstek hemen gönderiliyor, reklamı kapı bekliyor
    //   ([offMapNewStreakBlockReason] → `ad_check_in_progress`, `not_resumed`). Ekranı
    //   dokunmaya kapatan da [TasksFragment] değil burası ([offMapNewStreakTouchHold]).
    //
    // SIRA
    //   reklam → (Pro paneli) → yeni seri → dönüşün sonucu.
    //   Sonuç, kupa testinde panel + sayacın akması + rozet kutlaması; günlük soruda kartın
    //   tazelenmesi (ilerleme çubuğu, kırık kalp). Soru ders kapanır kapanmaz açılıyor;
    //   beklediği tek şey reklam akışı (isteği [TasksFragment] reklam bitince gönderiyor).
    //   Sonuç ise SORUYU bekliyor ([isTasksReturnCovered]): hiçbiri bir diğerinin altında
    //   başlamıyor.
    //
    //   Haritadaki sıradan (reklam → rozet → yeni seri) BİLEREK ayrılıyor: kupa testinde
    //   rozet listesi sunucudan geliyor ve soruyu onun arkasına koymak 1,7–3,4 sn
    //   geciktiriyordu. Kullanıcının kararı — gerekçesi TasksFragment'teki dinleyicide.

    /** Harita dışı bir tabana dönüldü, yeni seri sorusu uygun anı bekliyor. */
    private var offMapNewStreakPromptPending = false

    /**
     * Soru hangi taban ekranı için istendi ([TasksFragment] ya da [PartSelectionFragment]).
     *
     * Soru "dersten yeni çıktım" anına ait: taban değişirse başka bir ekranın üstüne
     * açılmasın diye düşürülüyor. Log öneki de buna göre seçiliyor ([offMapNewStreakLabel]).
     */
    private var offMapNewStreakBaseClass: Class<out Fragment> = TasksFragment::class.java

    /** Bu andan önce açılmaz (monoton saat): ders ekranının kaldırılması bitiyor. */
    private var offMapNewStreakNotBeforeMs = 0L

    /** Bu andan sonra vazgeçilir (monoton saat); bkz. [OFF_MAP_NEW_STREAK_BUDGET_MS]. */
    private var offMapNewStreakDeadlineMs = 0L

    private val offMapNewStreakRunnable = Runnable { runOffMapNewStreakPrompt("retry") }

    /**
     * Yarış dönüşünde soru sıradayken ekranı dokunmaya kapalı tutan engel bizde mi.
     *
     * Görevler dönüşünde engelin sahibi [TasksFragment] (bkz. [setTasksReturnTouchBlock]);
     * yarış panelinin ise böyle bir sahibi yok, o yüzden burada tutuluyor. Olmasaydı ders
     * kapandıktan soru açılana kadarki aralıkta panelden yeni bir yarış başlatılabilirdi.
     */
    private var offMapNewStreakTouchHold = false

    /** [offMapNewStreakTouchHold]'un geçerliliğinin bittiği an; bkz. [RACE_TOUCH_HOLD_MAX_MS]. */
    private var offMapNewStreakTouchHoldUntilMs = 0L

    /** Log öneki: sorunun hangi dönüşe ait olduğu satırdan okunabilsin. */
    private fun offMapNewStreakLabel(baseClass: Class<out Fragment> = offMapNewStreakBaseClass): String =
        if (baseClass == PartSelectionFragment::class.java) "yaris" else "gorevler"

    /**
     * Görevler'den açılan bir ders (kupa testi ya da günlük soru) kapandı; koşullar
     * tutuyorsa yeni seri sorusunu sıraya alır.
     *
     * [TasksFragment] çağırıyor — reklam akışı bittikten sonra.
     *
     * @param notBeforeElapsedMs Sorunun en erken açılabileceği an (monoton saat).
     */
    fun requestNewStreakPromptOnTasks(caller: String, notBeforeElapsedMs: Long) {
        requestOffMapNewStreakPrompt(caller, notBeforeElapsedMs, TasksFragment::class.java, holdTouch = false)
    }

    /**
     * Yarış panelinden açılan bir ders (7-8. kısım) kapandı; koşullar tutuyorsa yeni seri
     * sorusunu sıraya alır ve soru gelene kadar ekranı dokunmaya kapatır.
     *
     * [finalizeMapReturnAfterLessonClaim] çağırıyor — taban kısım seçimi ekranıyken.
     */
    private fun requestNewStreakPromptOnPartSelection(caller: String) {
        requestOffMapNewStreakPrompt(
            caller = caller,
            notBeforeElapsedMs = android.os.SystemClock.elapsedRealtime() + RACE_NEW_STREAK_DELAY_MS,
            baseClass = PartSelectionFragment::class.java,
            holdTouch = true,
        )
    }

    private fun requestOffMapNewStreakPrompt(
        caller: String,
        notBeforeElapsedMs: Long,
        baseClass: Class<out Fragment>,
        holdTouch: Boolean,
    ) {
        if (!::binding.isInitialized) return
        val label = offMapNewStreakLabel(baseClass)
        // Test çalışma süresine sayılıyor ve hedef tam bu testte tutmuş olabilir; o zaman
        // seri az önce 1 oldu ve sorulacak bir şey yok. Kayıtlı değer tazelenmeden
        // bakılsaydı "serin başladı" kutlamasıyla "seri başlatalım" sorusu aynı anda çıkardı.
        StreakRepository.refresh(this)
        if (!StreakRepository.needsNewStreakPrompt(this)) {
            Log.d(TAG_QUEUE, "$label yeni seri GEREKMIYOR | caller=$caller (seri var ya da bugun soruldu)")
            return
        }
        offMapNewStreakPromptPending = true
        offMapNewStreakBaseClass = baseClass
        offMapNewStreakNotBeforeMs = notBeforeElapsedMs
        val now = android.os.SystemClock.elapsedRealtime()
        offMapNewStreakDeadlineMs = now + OFF_MAP_NEW_STREAK_BUDGET_MS
        Log.d(TAG_QUEUE, "$label yeni seri SIRADA | caller=$caller bekleme=${(notBeforeElapsedMs - now).coerceAtLeast(0L)}ms")
        if (holdTouch) {
            offMapNewStreakTouchHold = true
            offMapNewStreakTouchHoldUntilMs = now + RACE_TOUCH_HOLD_MAX_MS
            applyReturnTouchBlock()
        }
        binding.root.removeCallbacks(offMapNewStreakRunnable)
        binding.root.postDelayed(offMapNewStreakRunnable, (notBeforeElapsedMs - now).coerceAtLeast(0L))
    }

    /**
     * Yarış dönüşünde tuttuğumuz dokunma engelini bırakır.
     *
     * Bekleyişi bitiren her yol (soru açıldı, düşürüldü, vazgeçildi) buradan geçmeli: engel
     * yalnızca soru sıradayken anlamlı. Görevler dönüşünde engel bizde olmadığı için
     * orada hiçbir şey yapmıyor.
     */
    private fun releaseOffMapNewStreakTouchHold() {
        if (!offMapNewStreakTouchHold) return
        offMapNewStreakTouchHold = false
        applyReturnTouchBlock()
    }

    /**
     * Görevler'e dönüşün sonucu (kupa paneli + sayaç + rozet kutlaması ya da günlük soru
     * kartının tazelenmesi) şu an başlasa bir pencerenin ALTINDA mı kalırdı.
     *
     * [TasksFragment] soruyor ve sonucu bunlar kapanana kadar bekletiyor. Örtenler kendi
     * penceresinde açılan iki şey: reklamdan sonra çıkan Pro paneli ve yeni seri sorusu.
     * Soru SIRADAYKEN de örtüyor sayılıyor — henüz açılmadı ama açılacak; sayılmasaydı
     * sonuç o kısa aralıkta başlar, soru üstüne binerdi.
     */
    fun isTasksReturnCovered(): Boolean =
        offMapNewStreakPromptPending ||
            dialogStillShowing(NewStreakFragment.TAG) ||
            supportFragmentManager.findFragmentByTag("AdSkip") != null ||
            // Reklam panelinden açılan abonelik akışı da örtüyor (bkz. subscriptionFlowBlockReason).
            subscriptionFlowBlockReason() != null

    /**
     * Görevler'e dönüş (kupa testi, günlük soru) sürerken ekranı dokunmaya kapatır ya da açar.
     *
     * [TasksFragment] çağırıyor: ders kapanınca kapatıyor; dönüşün sonucu geldiğinde (kupa
     * paneli, rozet bekleniyorsa kutlama, günlük soruda kartın tazelenmesi) açıyor. Neden
     * gerektiği ve katmanın neden o yükseklikte durduğu `activity_main.xml`'deki
     * `tasksReturnTouchBlocker` açıklamasında.
     *
     * ## Güvenlik ağı
     * Katman açık unutulursa Görevler ekranı VE alt çubuk ölü kalır; çocuk uygulamayı
     * kapatmadan çıkamaz. Kapatan yolların hepsi [TasksFragment]'te; yine de biri atlanırsa
     * diye katman her dokunuşta "hâlâ gerekli miyim" diye soruyor. Gerekmiyorsa kendini
     * kaldırıyor: o dokunuş yutuluyor, bir sonraki alttaki ekrana ulaşıyor.
     *
     * ## İkinci sahip
     * Aynı katmanı yarış dersi dönüşü de kullanıyor ([offMapNewStreakTouchHold]). İki
     * istek ayrı tutuluyor ve katman ikisinden biri istediği sürece açık: Görevler'in
     * "kapat" demesi yarış dönüşünün engelini, yarış dönüşününki de Görevler'inkini
     * düşüremesin.
     */
    fun setTasksReturnTouchBlock(blocked: Boolean) {
        tasksReturnTouchBlockRequested = blocked
        applyReturnTouchBlock()
    }

    /** [TasksFragment]'in son isteği; bkz. [setTasksReturnTouchBlock]. */
    private var tasksReturnTouchBlockRequested = false

    /** Katmanı en son kimin açtığı; kapanış ve "sahipsiz" satırları aynı öneki taşısın diye. */
    private var returnTouchBlockLabel = "gorevler"

    /** Katmanı iki sahibin isteğine göre açar ya da kapatır. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun applyReturnTouchBlock() {
        if (!::binding.isInitialized) return
        val blocked = tasksReturnTouchBlockRequested || offMapNewStreakTouchHold
        val blocker = binding.tasksReturnTouchBlocker
        if (blocked) {
            blocker.setOnTouchListener { view, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN && !returnTouchBlockStillOwned()) {
                    Log.d(TAG_QUEUE, "$returnTouchBlockLabel dokunma engeli SAHIPSIZ, kaldirildi")
                    tasksReturnTouchBlockRequested = false
                    offMapNewStreakTouchHold = false
                    view.visibility = View.GONE
                }
                true
            }
        }
        if ((blocker.visibility == View.VISIBLE) != blocked) {
            if (blocked) {
                returnTouchBlockLabel = if (tasksReturnTouchBlockRequested) "gorevler" else "yaris"
            }
            Log.d(TAG_QUEUE, "$returnTouchBlockLabel dokunma engeli ${if (blocked) "ACIK" else "KAPALI"}")
        }
        blocker.visibility = if (blocked) View.VISIBLE else View.GONE
    }

    /**
     * Katmanın hâlâ bir sahibi var mı; [applyReturnTouchBlock]'taki güvenlik ağı soruyor.
     *
     * Kayıtlı isteklere değil sahiplerin ŞU ANKİ durumuna bakılıyor: güvenlik ağının işi,
     * isteğini geri almayı unutan bir yolu yakalamak.
     */
    private fun returnTouchBlockStillOwned(): Boolean {
        val tasks = supportFragmentManager.findFragmentById(R.id.fragmentContainerID) as? TasksFragment
        if (tasks?.needsTasksReturnTouchBlock() == true) return true
        // Yarış dönüşü: soru sıradayken ve süre dolmadıysa. Süre sınırı, reklam kararı hiç
        // gelmezse ekranın ölü kalmaması için (bkz. [RACE_TOUCH_HOLD_MAX_MS]).
        return offMapNewStreakTouchHold &&
            offMapNewStreakPromptPending &&
            android.os.SystemClock.elapsedRealtime() < offMapNewStreakTouchHoldUntilMs
    }

    /**
     * Bekleyen soru varsa bir sonraki karede yeniden dener.
     *
     * [onResume] çağırıyor: reklam açıkken activity duraklatılıyor ve [runOffMapNewStreakPrompt]
     * o sırada beklemeyi bırakıyor (bkz. oradaki not). Reklam kapanınca buradan sürüyor.
     * Bir sonraki kare, çünkü `onResume` içinde yaşam döngüsü henüz RESUMED değil.
     */
    private fun pumpOffMapNewStreakPrompt() {
        if (!offMapNewStreakPromptPending || !::binding.isInitialized) return
        binding.root.removeCallbacks(offMapNewStreakRunnable)
        binding.root.post(offMapNewStreakRunnable)
    }

    // ── Haftalık ilerleme kartı: haftanın ilk açılışında bir kez (kullanıcı kararı 08.11.2026) ──
    //
    // Ders sonu akışına (kuyruk, harita dönüşü) DOKUNMUYOR: yalnızca harita boşta ve hiçbir panel
    // açık değilken, ayrı bir tam ekran pencere olarak açılıyor. Engeller yeni seri sorusunun kapısıyla
    // aynı ([offMapNewStreakBlockReason]) + ders sonu kuyruğu. Engel [WEEKLY_CARD_WAIT_MS] içinde
    // kalkmazsa o açılışta vazgeçiliyor; hafta işaretlenmediği için bir sonraki uygulama açılışında yeniden.
    // Yalnızca İLERLEME VARSA açılıyor: boş haftayı çocuğun önüne zorla koymanın anlamı yok (kart
    // ilerleme sayfasından yine açılabiliyor).

    /** Süreç başına bir okuma: her onResume'da Firestore'a gidilmesin. */
    private var weeklyCardCheckStarted = false
    private var weeklyCardPending: WeeklyCardRepository.Data? = null
    private var weeklyCardDeadlineMs = 0L
    /** Aynı engel her yoklamada loga yazılmasın diye. */
    private var lastWeeklyCardBlock: String? = null
    private val weeklyCardRunnable = Runnable { tryShowWeeklyCard() }

    private fun weeklyCardPrefKey(): String? = auth.currentUser?.uid?.let { "weekly_card_auto_week_$it" }

    private fun maybeAutoOpenWeeklyCard() {
        if (!::binding.isInitialized) return
        if (weeklyCardPending != null) {
            // Ekran kapalıyken / arka plandayken geçen süre sayılmasın: öne her gelişte yeni süre.
            weeklyCardDeadlineMs = android.os.SystemClock.elapsedRealtime() + WEEKLY_CARD_WAIT_MS
            binding.root.removeCallbacks(weeklyCardRunnable)
            binding.root.postDelayed(weeklyCardRunnable, WEEKLY_CARD_FIRST_DELAY_MS)
            return
        }
        if (weeklyCardCheckStarted) return
        val prefKey = weeklyCardPrefKey() ?: return
        weeklyCardCheckStarted = true
        lifecycleScope.launch {
            val data = runCatching { WeeklyCardRepository.load() }
                .onFailure { Log.w(WeeklyCardFragment.TAG, "otomatik kart okunamadı", it) }
                .getOrNull() ?: return@launch
            val shownWeek = getSharedPreferences(PREFS_APP, MODE_PRIVATE).getString(prefKey, null)
            Log.d(WeeklyCardFragment.TAG, "otomatik: hafta=${data.card.week.week} ilerleme=${data.card.hasProgress} gösterilen=$shownWeek")
            if (!data.card.hasProgress || shownWeek == data.card.week.week) return@launch
            weeklyCardPending = data
            weeklyCardDeadlineMs = android.os.SystemClock.elapsedRealtime() + WEEKLY_CARD_WAIT_MS
            // Harita açılışındaki diğer panellere (seri, puanlama, hediye) önce sıra versin diye kısa pay.
            binding.root.postDelayed(weeklyCardRunnable, WEEKLY_CARD_FIRST_DELAY_MS)
        }
    }

    private fun tryShowWeeklyCard() {
        val data = weeklyCardPending ?: return
        if (isFinishing || isDestroyed || !::binding.isInitialized) return
        if (android.os.SystemClock.elapsedRealtime() > weeklyCardDeadlineMs) {
            weeklyCardPending = null
            // Bir sonraki öne gelişte yeniden okunsun (süreç başına tek okuma kuralını yalnızca burada esnetiyoruz).
            weeklyCardCheckStarted = false
            Log.d(WeeklyCardFragment.TAG, "otomatik: süre doldu, bir sonraki öne gelişte")
            return
        }
        // Duraklatılmışken (reklam, arka plan) beklenmiyor; onResume yeniden dürtüyor.
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        val fm = supportFragmentManager
        val block = homeIdleBlockReason()
        if (block != null) {
            if (block != lastWeeklyCardBlock) {
                lastWeeklyCardBlock = block
                Log.d(WeeklyCardFragment.TAG, "otomatik: bekliyor block=$block")
            }
            binding.root.postDelayed(weeklyCardRunnable, WEEKLY_CARD_RETRY_MS)
            return
        }
        weeklyCardPending = null
        weeklyCardPrefKey()?.let { getSharedPreferences(PREFS_APP, MODE_PRIVATE).edit().putString(it, data.card.week.week).apply() }
        Log.d(WeeklyCardFragment.TAG, "otomatik: açılıyor hafta=${data.card.week.week}")
        WeeklyCardFragment.showAuto(fm, data)
    }

    /**
     * Ana ekran (harita ya da bölüm seçimi) boşta mı; değilse engelin adı. Haftalık kartın ve davet ödülü
     * panelinin ortak kapısı: ders sonu kuyruğu, seri soruları/kutlaması, reklam, abonelik, sezon kapısı ve
     * birbirleri açıkken açılmıyorlar (ders sonu akışına dokunmadan, yalnızca bekleyerek).
     */
    private fun homeIdleBlockReason(): String? {
        val fm = supportFragmentManager
        val base = fm.findFragmentById(R.id.fragmentContainerID)
        return when {
            // Uygulama açılışta bölüm seçiminde (PartSelectionFragment) başlıyor, harita ondan sonra;
            // ikisi de "boşta ana ekran" (08.11.2026 cihazda: yalnızca harita beklenince kart hiç açılmadı).
            base !is MapFragment && base !is PartSelectionFragment -> "ana_ekran_degil:${base?.javaClass?.simpleName}"
            postLessonQueueBusy() || postLessonHandoffActive() -> "ders_sonu_kuyrugu"
            offMapNewStreakPromptPending -> "yeni_seri_bekliyor"
            streakCelebrationShowing -> "seri_kutlamasi"
            fm.findFragmentByTag(WeeklyCardFragment.TAG) != null -> "haftalik_kart_acik"
            referralRewardDialogShowing -> "davet_odulu_acik"
            giftProNoticeShowing -> "hediye_pro_uyarisi_acik"
            fm.findFragmentByTag(ShareMomentDialog.TAG) != null -> "paylasim_ani_acik"
            else -> offMapNewStreakBlockReason(base)
        }
    }

    // ── Başarı anı paylaşım paneli (ShareMoments; kullanıcı kararı 09.11.2026) ──
    //
    // An kaydedilince ve öne her gelişte denenir; ana ekran boşalana kadar (ders sonu zinciri, seri şeridi,
    // haftalık kart, ödül paneli…) bekler. Ders sonu zinciri uzun sürebildiği için bekleme süresi daha uzun.
    private var shareMomentDeadlineMs = 0L
    /** Aynı engel her yoklamada loga yazılmasın (adb logcat -s ShareMoment). */
    private var lastShareMomentBlock: String? = null
    private val shareMomentRunnable = Runnable { tryShowShareMoment() }

    fun requestShareMomentCheck() = runOnUiThread {
        if (!::binding.isInitialized || auth.currentUser == null) return@runOnUiThread
        val pending = ShareMoments.pendingToShow(this) ?: return@runOnUiThread
        Log.d(ShareMomentDialog.TAG, "deneniyor an=${pending.key}")
        lastShareMomentBlock = null
        shareMomentDeadlineMs = android.os.SystemClock.elapsedRealtime() + SHARE_MOMENT_WAIT_MS
        binding.root.removeCallbacks(shareMomentRunnable)
        binding.root.postDelayed(shareMomentRunnable, WEEKLY_CARD_FIRST_DELAY_MS)
    }

    private fun tryShowShareMoment() {
        if (isFinishing || isDestroyed || !::binding.isInitialized) return
        val m = ShareMoments.pendingToShow(this) ?: return
        if (android.os.SystemClock.elapsedRealtime() > shareMomentDeadlineMs) return
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        val block = homeIdleBlockReason() ?: if (streakCelebrationShowing) "seri_seridi" else null
        if (block != null) {
            if (block != lastShareMomentBlock) {
                lastShareMomentBlock = block
                Log.d(ShareMomentDialog.TAG, "bekliyor block=$block an=${m.key}")
            }
            binding.root.postDelayed(shareMomentRunnable, WEEKLY_CARD_RETRY_MS)
            return
        }
        Log.d(ShareMomentDialog.TAG, "açılıyor an=${m.key}")
        ShareMoments.markShown(this, m)
        ShareMomentDialog.show(supportFragmentManager, m)
    }

    // ── Hediye Pro bitiş uyarısı (06.12.2026; kurallar GiftProExpiryRules) ──
    //
    // Plan okunduğunda (checkSubscriptionAndUpdateEnergy: açılış, öne geliş, plan değişimi) karar verilir;
    // gösterilecekse davet ödülü paneliyle aynı yoldan bekler: [homeIdleBlockReason] boşalınca (ders sonu
    // kuyruğu, seri, haftalık kart, davet ödülü, paylaşım bitmeden açılmaz) ve haritadaki ustalık tanıtım
    // balonu yeni çıkıp madalyonu parlatıyorsa (birkaç sn) onu bekler. Açıkken diğerleri ve balon da bekler. İlk deneme diğer harita
    // açılış panellerinden (2,5 sn) biraz önce: süreli bir haber olduğu için önce o.
    // [WEEKLY_CARD_WAIT_MS] içinde fırsat çıkmazsa bırakılır; "görüldü" yazılmadığı için sonraki öne gelişte yeniden.
    private var giftProNoticeShowing = false
    private var giftProNoticePending: Pair<String, Long>? = null
    private var giftProNoticeKind: GiftProExpiryRules.Notice? = null
    private var giftProNoticeDeadlineMs = 0L
    private var lastGiftProNoticeBlock: String? = null
    private val giftProNoticeRunnable = Runnable { tryShowGiftProNotice() }

    /** Haritadaki ustalık balonu bunu soruyor: uyarı açıkken balon çıkmasın. */
    fun isGiftProNoticeShowing(): Boolean = giftProNoticeShowing

    private fun maybeQueueGiftProNotice(uid: String, doc: com.google.firebase.firestore.DocumentSnapshot, isTeacher: Boolean) {
        if (!::binding.isInitialized || giftProNoticeShowing) return
        val until = doc.getLong(PlanStatus.FIELD_GIFT_PRO_UNTIL) ?: return
        val now = System.currentTimeMillis()
        val tz = java.util.TimeZone.getDefault()
        val notice = GiftProExpiryRules.decide(
            giftUntil = until,
            giftSource = doc.getString(PlanStatus.FIELD_GIFT_PRO_SOURCE),
            hasPaidSubscription = PlanStatus.hasPaidSubscription(doc),
            isTeacher = isTeacher,
            nowMs = now,
            nowOffsetMs = tz.getOffset(now).toLong(),
            untilOffsetMs = tz.getOffset(until).toLong(),
            lastShownDay = GiftProExpiryStore.lastShownDay(this, uid),
            endedSeenUntil = GiftProExpiryStore.endedSeenUntil(this, uid),
        ) ?: return
        giftProNoticePending = uid to until
        giftProNoticeKind = notice
        lastGiftProNoticeBlock = null
        giftProNoticeDeadlineMs = android.os.SystemClock.elapsedRealtime() + WEEKLY_CARD_WAIT_MS
        Log.d(TAG_GIFT_PRO, "sıraya alındı ${GiftProExpiryRules.outcome(notice)}")
        binding.root.removeCallbacks(giftProNoticeRunnable)
        binding.root.postDelayed(giftProNoticeRunnable, GIFT_PRO_NOTICE_FIRST_DELAY_MS)
    }

    private fun tryShowGiftProNotice() {
        val (uid, until) = giftProNoticePending ?: return
        val notice = giftProNoticeKind ?: return
        if (isFinishing || isDestroyed || !::binding.isInitialized) return
        if (android.os.SystemClock.elapsedRealtime() > giftProNoticeDeadlineMs || auth.currentUser?.uid != uid) {
            giftProNoticePending = null
            giftProNoticeKind = null
            return
        }
        // Duraklatılmışken (reklam, arka plan) beklenmiyor; onResume plan okumasıyla yeniden sıraya alıyor.
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        val block = homeIdleBlockReason()
            ?: if (com.example.app.mastery.MasteryIntroBubble.isGlowing) "ustalik_balonu" else null
        if (block != null) {
            if (block != lastGiftProNoticeBlock) {
                lastGiftProNoticeBlock = block
                Log.d(TAG_GIFT_PRO, "bekliyor block=$block")
            }
            binding.root.postDelayed(giftProNoticeRunnable, WEEKLY_CARD_RETRY_MS)
            return
        }
        giftProNoticePending = null
        giftProNoticeKind = null
        val now = System.currentTimeMillis()
        val today = GiftProExpiryRules.epochDay(now, java.util.TimeZone.getDefault().getOffset(now).toLong())
        GiftProExpiryStore.markShown(this, uid, today, notice, until)
        AnalyticsLogger.logGiftProExpiryNoticeShown(GiftProExpiryRules.outcome(notice))
        Log.d(TAG_GIFT_PRO, "açılıyor ${GiftProExpiryRules.outcome(notice)}")

        val title: String
        val lead: String
        when (notice) {
            is GiftProExpiryRules.Notice.Ending -> {
                title = appString(R.string.ui_hediye_pro_bitiyor_baslik)
                lead = when (notice.daysLeft) {
                    0 -> appString(R.string.ui_hediye_pro_bugun_bitiyor)
                    1 -> appString(R.string.ui_hediye_pro_yarin_bitiyor)
                    else -> appPlural(R.plurals.ui_hediye_pro_x_gun_sonra_bitiyor, notice.daysLeft, notice.daysLeft)
                } + "\n\n" + appString(R.string.ui_hediye_pro_sonra_can)
            }
            GiftProExpiryRules.Notice.Ended -> {
                title = appString(R.string.ui_hediye_pro_bitti_baslik)
                lead = appString(R.string.ui_hediye_pro_bitti_can)
            }
        }
        giftProNoticeShowing = true
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(lead + "\n\n" + appString(R.string.ui_hediye_pro_veli_notu))
            .setPositiveButton(appString(R.string.ui_hediye_pro_tamam), null)
            .setOnDismissListener {
                giftProNoticeShowing = false
                // Bekletilen ustalık balonu ve ders sonu kuyruğu yeniden denensin.
                pumpPostLessonQueue("gift_pro_notice")
            }
            .show()
    }

    // ── Davet ödülü paneli: "1 hafta Pro kazandın" (kullanıcı kararı 09.11.2026) ──
    //
    // Sunucu ödülü verince users/{uid}.referralRewardNotice = {role, days, atMs} yazıyor (referrals.js).
    // Görülen atMs cihazda saklanıyor; aynı ödül iki kez gösterilmiyor. Okuma, öne her gelişte değil en çok
    // REFERRAL_NOTICE_CHECK_MS'de bir (bir kullanıcı belgesi okuması).
    private var referralNoticeLastCheckMs = 0L
    private var referralRewardDialogShowing = false
    private var referralNoticePending: Map<*, *>? = null
    private var referralNoticeDeadlineMs = 0L
    private val referralNoticeRunnable = Runnable { tryShowReferralReward() }

    /**
     * 2. ders bitince (LessonMilestones) çağrılıyor: sunucu ödülü birkaç saniye içinde yazıyor; 30 dakikalık
     * okuma aralığını sıfırlayıp iki kez bakılıyor (tetikleyici gecikirse ikincisi yakalar). Panel yine
     * [homeIdleBlockReason] boşalınca açılıyor: ders sonu ekranları bitmeden araya girmiyor.
     */
    fun requestReferralRewardCheck() = runOnUiThread {
        if (!::binding.isInitialized) return@runOnUiThread
        for (delay in longArrayOf(REFERRAL_NOTICE_RECHECK_1_MS, REFERRAL_NOTICE_RECHECK_2_MS)) {
            binding.root.postDelayed({
                if (referralNoticePending == null) referralNoticeLastCheckMs = 0L
                maybeShowReferralReward()
            }, delay)
        }
    }

    private fun maybeShowReferralReward() {
        val uid = auth.currentUser?.uid ?: return
        if (!::binding.isInitialized) return
        if (referralNoticePending != null) {
            referralNoticeDeadlineMs = android.os.SystemClock.elapsedRealtime() + WEEKLY_CARD_WAIT_MS
            binding.root.removeCallbacks(referralNoticeRunnable)
            binding.root.postDelayed(referralNoticeRunnable, WEEKLY_CARD_FIRST_DELAY_MS)
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (referralNoticeLastCheckMs != 0L && now - referralNoticeLastCheckMs < REFERRAL_NOTICE_CHECK_MS) return
        referralNoticeLastCheckMs = now
        com.google.firebase.firestore.FirebaseFirestore.getInstance().collection("users").document(uid).get()
            .addOnSuccessListener { doc ->
                val n = doc.get("referralRewardNotice") as? Map<*, *> ?: return@addOnSuccessListener
                val at = (n["atMs"] as? Number)?.toLong() ?: return@addOnSuccessListener
                val localSeen = getSharedPreferences(PREFS_APP, MODE_PRIVATE).getLong("referral_reward_seen_$uid", 0L)
                val accountSeen = doc.getLong(FIELD_REFERRAL_SEEN) ?: 0L
                if (at <= maxOf(localSeen, accountSeen)) {
                    // Bu cihazda görülmüş ama hesaba yazılmamış (eski sürüm): hesaba da işle.
                    if (at > accountSeen) markReferralRewardSeen(uid, at)
                    return@addOnSuccessListener
                }
                // Hediye süresi çoktan bitmiş bir "kazandın" paneli yanıltıcı: göstermeden kapat.
                val days = (n["days"] as? Number)?.toLong() ?: 7L
                if (System.currentTimeMillis() - at > java.util.concurrent.TimeUnit.DAYS.toMillis(days)) {
                    markReferralRewardSeen(uid, at)
                    return@addOnSuccessListener
                }
                referralNoticePending = n
                referralNoticeDeadlineMs = android.os.SystemClock.elapsedRealtime() + WEEKLY_CARD_WAIT_MS
                binding.root.postDelayed(referralNoticeRunnable, WEEKLY_CARD_FIRST_DELAY_MS)
            }
    }

    /**
     * Ödül panelini "görüldü" diye hem cihaza hem hesaba yazar. Yalnızca cihazda tutulurken
     * uygulama silinip kurulunca ya da hesaba başka cihazdan girilince panel yeniden çıkıyordu.
     */
    private fun markReferralRewardSeen(uid: String, atMs: Long) {
        getSharedPreferences(PREFS_APP, MODE_PRIVATE).edit().putLong("referral_reward_seen_$uid", atMs).apply()
        com.google.firebase.firestore.FirebaseFirestore.getInstance().collection("users").document(uid)
            .update(FIELD_REFERRAL_SEEN, atMs)
            .addOnFailureListener { e -> Log.w("MainActivity", "davet ödülü görüldü kaydı yazılamadı", e) }
    }

    private fun tryShowReferralReward() {
        val n = referralNoticePending ?: return
        val uid = auth.currentUser?.uid ?: return
        if (isFinishing || isDestroyed || !::binding.isInitialized) return
        if (android.os.SystemClock.elapsedRealtime() > referralNoticeDeadlineMs) {
            referralNoticePending = null
            referralNoticeLastCheckMs = 0L
            return
        }
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        if (homeIdleBlockReason() != null) {
            binding.root.postDelayed(referralNoticeRunnable, WEEKLY_CARD_RETRY_MS)
            return
        }
        referralNoticePending = null
        val at = (n["atMs"] as? Number)?.toLong() ?: 0L
        markReferralRewardSeen(uid, at)
        AnalyticsLogger.logSimpleEvent("referral_reward_shown")
        referralRewardDialogShowing = true
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(appString(R.string.referral_reward_title))
            .setMessage(appString(if (n["role"] == "referrer") R.string.referral_reward_referrer else R.string.referral_reward_invitee))
            .setPositiveButton(appString(R.string.referral_reward_ok), null)
            .setOnDismissListener {
                referralRewardDialogShowing = false
                // Pro rozeti / can paneli hemen güncellensin (hediye giftProUntil ile geldi).
                checkSubscriptionAndUpdateEnergy()
            }
            .show()
    }

    private fun runOffMapNewStreakPrompt(caller: String) {
        if (!offMapNewStreakPromptPending || !::binding.isInitialized) return
        binding.root.removeCallbacks(offMapNewStreakRunnable)

        val label = offMapNewStreakLabel()

        fun drop(reason: String) {
            offMapNewStreakPromptPending = false
            releaseOffMapNewStreakTouchHold()
            Log.d(TAG_QUEUE, "$label yeni seri DUSURULDU | caller=$caller neden=$reason")
        }

        if (isFinishing || isDestroyed) return drop("activity_gone")
        val now = android.os.SystemClock.elapsedRealtime()
        if (now >= offMapNewStreakDeadlineMs) return drop("sure_doldu")
        // Kullanıcı sorunun istendiği ekrandan (Görevler ya da kısım seçimi) ayrıldı: soru
        // "dersten yeni çıktım" anına ait, başka bir ekranın üstüne açılmamalı. Koşullar
        // sürdükçe bir sonraki dönüşte yeniden sorulur.
        val base = supportFragmentManager.findFragmentById(R.id.fragmentContainerID)
        if (base == null || base.javaClass != offMapNewStreakBaseClass) {
            val left = if (label == "yaris") "kisim_seciminden_ayrildi" else "gorevlerden_ayrildi"
            return drop("$left:${base?.javaClass?.simpleName}")
        }

        // Duraklatılmışken (reklam açık ya da uygulama arkada) zamanlayıcı kurulmuyor:
        // reklam dakikalarca sürebilir ve o sırada yoklamanın anlamı yok. [onResume] dürtüyor.
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            Log.d(TAG_QUEUE, "$label yeni seri bekliyor | caller=$caller block=not_resumed")
            return
        }

        // Zamanlayıcı bir iki milisaniye erken dönebiliyor. Bu aşağıdaki kapıya bir "engel"
        // olarak girseydi yoklama aralığı (400 ms) kadar boşuna beklenirdi; kalan süre
        // kadar bekleniyor.
        val waitMs = offMapNewStreakNotBeforeMs - now
        if (waitMs > 0L) {
            binding.root.postDelayed(offMapNewStreakRunnable, waitMs)
            return
        }

        val block = offMapNewStreakBlockReason(base)
        if (block != null) {
            if (block != lastOffMapNewStreakBlock) {
                lastOffMapNewStreakBlock = block
                Log.d(TAG_QUEUE, "$label yeni seri bekliyor | caller=$caller block=$block")
            }
            // Bu engellerin hepsi kapanırken haber vermiyor (Pro paneli, rozet kutlaması);
            // kutlama şeridindeki gibi bütçeli yoklama, hangisi kapanırsa kapansın çalışıyor.
            binding.root.postDelayed(offMapNewStreakRunnable, OFF_MAP_NEW_STREAK_RETRY_MS)
            return
        }
        lastOffMapNewStreakBlock = null
        offMapNewStreakPromptPending = false

        // Beklerken koşul değişmiş olabilir: seri başka bir yoldan başlamış ya da soru
        // haritadaki kuyruktan sorulmuş olabilir.
        StreakRepository.refresh(this)
        if (!StreakRepository.needsNewStreakPrompt(this)) {
            releaseOffMapNewStreakTouchHold()
            Log.d(TAG_QUEUE, "$label yeni seri VAZGECILDI | caller=$caller (beklerken kosul degisti)")
            return
        }
        Log.d(TAG_QUEUE, "$label yeni seri ACILIYOR | caller=$caller")
        NewStreakFragment().showNow(supportFragmentManager, NewStreakFragment.TAG)
        // Önce pencere, sonra engel: soru penceresi gelmeden bırakılsaydı alttaki yarış
        // paneli bir kare dokunulabilir kalırdı.
        releaseOffMapNewStreakTouchHold()
    }

    /** Log tekrarını önleyen son engel; yoklama 400 ms'de bir dönüyor. */
    private var lastOffMapNewStreakBlock: String? = null

    /**
     * Harita dışı dönüşteki soru şu an açılamıyorsa sebebi; açılabiliyorsa null.
     *
     * [marathonGuideMapBlockReason] ile aynı şeylere bakıyor ama harita tabanı istemiyor.
     * Yalnızca "şu an bir şey GÖRÜNÜYOR" durumları var; hepsi kendiliğinden kapanan şeyler.
     *
     * @param base Sorunun istendiği taban ekranı ([TasksFragment] ya da [PartSelectionFragment]).
     */
    private fun offMapNewStreakBlockReason(base: Fragment): String? {
        val fm = supportFragmentManager
        if (fm.isStateSaved) return "state_saved"
        // Taban başka bir tam ekranın altında gizlenmiş (ayarlar, kupa yolu haritası…).
        // Sebep adı Görevler'den kalma; loglarda ve notlarda bu adla geçtiği için duruyor.
        if (!base.isAdded || base.isHidden) return "gorevler_gizli"
        // Yarış dersi haritadaki derslerle aynı reklam kontrolünden geçiyor ve o kontrol
        // dönüşten sonra başlıyor; soru onu beklemezse reklam sorunun üstüne açılır.
        // Görevler dönüşünde bakılmıyor: orada isteği [TasksFragment] zaten reklam bitince
        // gönderiyor ve bu bayrak başka bir akışa (harita dönüşü) ait.
        if (base is PartSelectionFragment && adCheckForBadgeInProgress) return "ad_check_in_progress"

        val abacus = liveOverlayIn(R.id.abacusFragmentContainer)
        if (binding.abacusFragmentContainer.visibility == View.VISIBLE &&
            abacus != null && isBlockingLessonOverlayFragment(abacus)
        ) {
            // Çocuk hemen yeni bir teste girdi; soru onun bitişini bekliyor.
            return "abacus_overlay:${abacus.javaClass.simpleName}"
        }
        val result = liveOverlayIn(R.id.resultFragmentContainer)
        if (binding.resultFragmentContainer.visibility == View.VISIBLE &&
            result != null && isBlockingLessonOverlayFragment(result)
        ) {
            return "result_overlay:${result.javaClass.simpleName}"
        }
        fm.findFragmentById(R.id.badgeFragmentContainter)?.let {
            return "badge_overlay:${it.javaClass.simpleName}"
        }
        if (dialogStillShowing(NewStreakFragment.TAG)) return "new_streak_prompt"
        if (fm.findFragmentByTag("AdSkip") != null) return "ad_skip_showing"
        subscriptionFlowBlockReason()?.let { return it }
        if (dialogStillShowing("RatingDialog")) return "rating_showing"
        if (dialogStillShowing("AskQuestionOpen")) return "promo_showing"
        val gate = fm.findFragmentById(R.id.seasonLeaderboardRewardGateContainer)
        if (binding.seasonLeaderboardRewardGateContainer.visibility == View.VISIBLE && gate != null) {
            return "season_gate:${gate.javaClass.simpleName}"
        }
        return null
    }

    /** Kapı kapalıyken yeniden deneme; bkz. [scheduleStreakCelebrationRetry]. */
    private val streakCelebrationRetryRunnable =
        Runnable { maybeShowStreakCelebration(fromRetry = true) }

    /** Yeniden denemenin biteceği an (monoton saat); 0 = deneme sürmüyor. */
    private var streakCelebrationDeadlineMs = 0L

    /**
     * Hedef tutturulduysa kutlama şeridini uygun anda gösterir.
     *
     * Kutlama ders ekranındayken hak ediliyor ama orada gösterilmiyor: soru çözen çocuğun
     * önünü kesmek, kutlamayı ödül olmaktan çıkarıp engel yapardı. Bunun yerine
     * [StreakRepository] kuyruğa alıyor, burası güvenli bir ekrana dönüldüğünde açıyor.
     */
    /**
     * @param fromRetry Yeniden deneme zamanlayıcısından geldiyse true; süre bütçesi
     *   yalnızca yeni bir tetiklemede sıfırlanmalı.
     */
    private fun maybeShowStreakCelebration(fromRetry: Boolean = false) {
        if (!::binding.isInitialized) return
        if (!fromRetry) streakCelebrationDeadlineMs = 0L

        val blocked = streakCelebrationBlockReason() != null
        if (streakCelebrationShowing) {
            // Şerit açıkken üstüne bir ders/rozet ekranı geldiyse çekilsin.
            if (blocked) hideStreakCelebration()
            return
        }
        if (blocked) {
            scheduleStreakCelebrationRetry()
            return
        }
        streakCelebrationDeadlineMs = 0L
        binding.streakCelebration.removeCallbacks(streakCelebrationRetryRunnable)

        val streak = StreakRepository.pendingCelebration(this)
        if (streak <= 0) return
        StreakRepository.clearPendingCelebration(this)
        showStreakCelebration(streak)
    }

    /**
     * Kapı kapalıyken kısa aralıklarla yeniden dener.
     *
     * ## Neden gerekli
     * Kutlama ders ekranında hak ediliyor ve dönüşte gösteriliyor. Ama ders katmanlarının
     * kapanması EŞZAMANSIZ: geri yığını değiştiğinde ders/sonuç kapları hâlâ görünür
     * oluyor, kapı kapalı kalıyor ve bir daha denenmiyordu. Kutlama ancak kullanıcı başka
     * bir ekrana gidip dönünce — yani tesadüfen yeni bir tetikleme olunca — çıkıyordu.
     *
     * ## Neden zamanlayıcı, kanca değil
     * Katmanların kapanışı tek bir yerden akmıyor (ders, sandık, rozet, sezon kapısı
     * kendi yollarından kapanıyor). Hepsine kanca takmak, yarın eklenecek bir katmanı
     * unutmak demekti. Bütçeli yeniden deneme hangi yoldan gelinirse gelinsin çalışıyor
     * ve bekleyen kutlama yoksa hiç kurulmuyor.
     */
    private fun scheduleStreakCelebrationRetry() {
        if (StreakRepository.pendingCelebration(this) <= 0) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (streakCelebrationDeadlineMs == 0L) {
            streakCelebrationDeadlineMs = now + STREAK_CELEBRATION_RETRY_BUDGET_MS
        }
        if (now >= streakCelebrationDeadlineMs) return
        binding.streakCelebration.removeCallbacks(streakCelebrationRetryRunnable)
        binding.streakCelebration.postDelayed(
            streakCelebrationRetryRunnable,
            STREAK_CELEBRATION_RETRY_MS,
        )
    }

    /**
     * Kutlamanın şu an gösterilememe sebebi; gösterilebiliyorsa null.
     *
     * İlk koşul listeyi büyük ölçüde gereksiz kılıyor: `currencyPanel` yalnızca harita,
     * bölüm seçimi, görevler ve misyonlar ekranlarında görünüyor — yani kullanıcının
     * "ev"inde. Yine de ders ve kutlama katmanları ayrıca eleniyor, çünkü bunlar taban
     * ekranın ÜSTÜNDE açılıyor ve tabanı değiştirmiyor.
     */
    private fun streakCelebrationBlockReason(): String? {
        val fm = supportFragmentManager
        if (binding.currencyPanel.visibility != View.VISIBLE) return "not_home_screen"
        if (binding.abacusFragmentContainer.visibility == View.VISIBLE) return "lesson_overlay"
        if (binding.resultFragmentContainer.visibility == View.VISIBLE) return "result_overlay"
        if (fm.findFragmentById(R.id.badgeFragmentContainter) != null) return "badge_overlay"
        if (binding.seasonLeaderboardRewardGateContainer.visibility == View.VISIBLE) return "season_gate"
        if (binding.createQuestionOverlayContainer.visibility == View.VISIBLE) return "create_question"
        return null
    }

    private fun showStreakCelebration(streak: Int) {
        // 7/30/100 gün: paylaşım anı kaydı (ShareMoments); panel şerit ve ders sonu zinciri bitince.
        ShareMoments.recordStreak(this, streak)
        val view = binding.streakCelebration
        streakCelebrationShowing = true
        binding.streakCelebrationTitle.text = appString(R.string.ui_bugunku_hedefini_tamamladin)
        binding.streakCelebrationSub.text = when {
            // 1. gün: yarına somut bir sebep ("🔥2 + boncuklu sandık"). Çocukların ~%78'i hiç
            // 2 ardışık güne varamıyordu. Sandık 7 günlük beklemedeyse söz verilmiyor.
            StreakMilestones.showTomorrowBeadChestTeaser(
                streak, StreakRepository.beadChestAt(this), System.currentTimeMillis(),
            ) -> appString(R.string.ui_yarin_gelirsen_boncuklu_sandik)
            streak <= 1 -> appString(R.string.ui_serin_basladi)
            else -> appString(R.string.ui_x_gunluk_seri, streak)
        }
        binding.streakCelebrationLottie.playAnimation()

        view.setOnClickListener {
            hideStreakCelebration()
            openStreakFragment()
        }

        view.animate().cancel()
        view.alpha = 0f
        view.translationY = -40f * resources.displayMetrics.density
        view.visibility = View.VISIBLE
        view.animate().alpha(1f).translationY(0f).setDuration(260).start()

        view.removeCallbacks(streakCelebrationHideRunnable)
        view.postDelayed(streakCelebrationHideRunnable, STREAK_CELEBRATION_MS)

        // 2. gün: çocuk serinin değerini az önce gördü, "yarın da hatırlat" sormak için en
        // bağlamlı an. Şerit kapandıktan sonra soruluyor ki üst üste binmesin.
        if (streak == 2) {
            view.postDelayed({ maybeAskDay2NotificationPermission() }, STREAK_CELEBRATION_MS + 500L)
        }
    }

    /**
     * 2. gün seri kutlamasının ardından BİR KEZ "Sobi yarın da hatırlatsın mı?" sorusu.
     *
     * Kimlere: bildirim izni olmayan (onboarding'de "Şimdi değil" diyen ya da reddeden)
     * Android 13+ kullanıcılarına. Sistem penceresi kalıcı reddedildiyse ya da soru daha
     * önce gösterildiyse sorulmaz; ekran o an uygun değilse (ders vb.) sessizce atlanır ve
     * hak harcanmaz.
     */
    private fun maybeAskDay2NotificationPermission() {
        if (isFinishing || isDestroyed || !::binding.isInitialized) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences(PREFS_APP, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DAY2_NOTIF_ASK_SHOWN, false)) return
        if (prefs.getInt(KEY_NOTIF_PERMISSION_DENIALS, 0) >= 2) return
        if (auth.currentUser == null || notificationPermissionRequestInFlight) return
        if (streakCelebrationShowing || streakCelebrationBlockReason() != null) return

        prefs.edit().putBoolean(KEY_DAY2_NOTIF_ASK_SHOWN, true).apply()
        showDay2NotificationPanel(debugPreview = false)
    }

    /**
     * "Sobi yarın da hatırlatsın mı?" paneli: seri ekranı pencereleriyle aynı koyu zemin,
     * çalar saatli Sobi, mavi "Evet, hatırlat" düğmesi ve bağlantı görünümlü "Şimdi değil".
     *
     * Dışarı dokunmak / geri tuşu eskiden olduğu gibi ölçüm göndermiyor (yalnızca "Şimdi değil"
     * düğmesi "later" yazıyor). [debugPreview]: yalnızca debug önizlemesi; ölçüm ve izin
     * isteği yok.
     */
    private fun showDay2NotificationPanel(debugPreview: Boolean) {
        val view = layoutInflater.inflate(R.layout.dialog_day2_notif, null)
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this).setView(view).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setCancelable(true)

        view.findViewById<TextView>(R.id.day2NotifTitle).text = appString(R.string.streak_day2_notif_title)
        view.findViewById<TextView>(R.id.day2NotifMessage).text = appString(R.string.streak_day2_notif_message)
        view.findViewById<BunnyMascotView>(R.id.day2NotifMascot).play(BunnyMascotView.Emote.ALARM)
        view.findViewById<com.google.android.material.button.MaterialButton>(R.id.day2NotifYes).apply {
            text = appString(R.string.ui_evet_hatirlat)
            setOnClickListener {
                dialog.dismiss()
                if (!debugPreview) {
                    day2NotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
        view.findViewById<TextView>(R.id.day2NotifLater).apply {
            text = appString(R.string.fragment_user_info_btn_later)
            setOnClickListener {
                dialog.dismiss()
                if (!debugPreview) {
                    AnalyticsLogger.logStreakReminderSet(
                        StreakRepository.reminderHour(this@MainActivity),
                        AnalyticsLogger.STREAK_SOURCE_DAY2,
                        AnalyticsLogger.REMINDER_CHOICE_LATER,
                        AnalyticsLogger.NOTIF_PERMISSION_NOT_ASKED,
                    )
                }
            }
        }
        dialog.show()
    }

    /**
     * Yalnızca debug: `adb shell am start -n com.numigo.app/com.example.app.MainActivity
     * -f 0x20000000 --ez debug_show_day2_notif_panel true` ile paneli koşulları atlayıp
     * ölçüm göndermeden açar. BuildConfig.DEBUG derleme sabiti olduğundan release'te çalışmaz
     * (MainActivity'nin dışa açılması da yalnızca src/debug manifestinde).
     */
    private fun handleDebugIntent() {
        if (!BuildConfig.DEBUG) return
        // `--ez debug_open_mastery true --es debug_mastery_unit <unitId>`: "seni geçti" bildiriminin
        // deep link yolunu bildirimsiz tetikler (unitId yoksa ilk ünite).
        if (intent?.getBooleanExtra("debug_open_mastery", false) == true) {
            val unitId = intent.getStringExtra("debug_mastery_unit")
                ?: com.example.app.mastery.MasteryUnit.all.first().id
            intent.removeExtra("debug_open_mastery")
            intent.removeExtra("debug_mastery_unit")
            Log.d("MasteryNudge", "debug: deep link tetiklendi, unit=$unitId")
            openMasteryFromNotification(unitId)
            return
        }
        if (intent?.getBooleanExtra("debug_show_day2_notif_panel", false) != true) return
        intent.removeExtra("debug_show_day2_notif_panel")
        showDay2NotificationPanel(debugPreview = true)
    }

    private fun hideStreakCelebration() {
        if (!::binding.isInitialized) return
        val view = binding.streakCelebration
        view.removeCallbacks(streakCelebrationHideRunnable)
        if (!streakCelebrationShowing) return
        streakCelebrationShowing = false
        view.animate()
            .alpha(0f)
            .translationY(-40f * resources.displayMetrics.density)
            .setDuration(200)
            .withEndAction {
                // Gizlenme animasyonu biterken şerit yeniden açılmış olabilir; o durumda
                // burada gizlemek az önce gösterilen şeridi kapatırdı.
                if (!streakCelebrationShowing) {
                    view.visibility = View.GONE
                    binding.streakCelebrationLottie.cancelAnimation()
                }
            }
            .start()
    }

    // ── Sandıktan çıkan boncuk → "Abaküsünü süsle" ──────────────────────
    //
    // Sandık ders sonu zincirinin ortasında da açılıyor (rozet, yeni seri sorusu ardından
    // geliyor). Düğmeye basılınca sekme hemen değiştirilseydi zincir yarıda kalırdı; seri
    // kutlamasındaki gibi bütçeli yeniden deneme: ekran boşalınca özelleştirme sekmesi açılıyor.
    private var customizationRequestDeadlineMs = 0L
    private val customizationRequestRunnable = Runnable { tryOpenAbacusCustomization() }

    /** Sandık ekranındaki "Abaküsünü süsle": uygun ilk anda özelleştirme sekmesini açar. */
    fun requestAbacusCustomization() {
        if (!::binding.isInitialized) return
        customizationRequestDeadlineMs =
            android.os.SystemClock.elapsedRealtime() + STREAK_CELEBRATION_RETRY_BUDGET_MS
        binding.root.removeCallbacks(customizationRequestRunnable)
        binding.root.postDelayed(customizationRequestRunnable, STREAK_CELEBRATION_RETRY_MS)
    }

    private fun tryOpenAbacusCustomization() {
        if (!::binding.isInitialized || isFinishing) return
        val busy = isTopLayerScreenOpen() || postLessonQueueBusy() || postLessonHandoffActive() ||
            offMapNewStreakPromptPending || MainActivityChromeBlocker.currentLockDepth() > 0 ||
            supportFragmentManager.isStateSaved
        if (busy) {
            if (android.os.SystemClock.elapsedRealtime() < customizationRequestDeadlineMs) {
                binding.root.postDelayed(customizationRequestRunnable, STREAK_CELEBRATION_RETRY_MS)
            }
            return
        }
        customizationRequestDeadlineMs = 0L
        val base = supportFragmentManager.findFragmentById(R.id.fragmentContainerID)
        if (base is AbacusCustomizationFragment) return
        // Sekme zaten seçiliyse (ör. seri ekranı onun üstünde açıktı) seçmek dinleyiciyi tetiklemez.
        if (binding.bottomNavigationID.selectedItemId == R.id.shop) {
            changeFragment(AbacusCustomizationFragment())
        } else {
            binding.bottomNavigationID.selectedItemId = R.id.shop
        }
    }

    /**
     * Günlük seri ekranını açar.
     *
     * Mağaza ile aynı yol: üstüne ekleniyor (altındaki ekran canlı kalsın) ve geri yığınına
     * giriyor, böylece telefonun geri tuşu doğal olarak kapatıyor.
     */
    fun openStreakFragment() {
        if (MainActivityChromeBlocker.currentLockDepth() > 0) return
        val current = supportFragmentManager.findFragmentById(R.id.fragmentContainerID)
        if (current is StreakFragment) return

        dismissMapLessonOverlayChrome()

        supportFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.slide_down, R.anim.slide_up, R.anim.slide_down, R.anim.slide_up)
            .add(R.id.fragmentContainerID, StreakFragment())
            .addToBackStack(null)
            .commit()
        binding.fragmentContainerID.post { updateCurrencyPanelVisibility() }
    }

    /**
     * @param focusStreakFreeze true ise mağaza seri dondurma kartında açılır; seri
     *   ekranındaki "Seri dondurma: Yok" satırı böyle çağırıyor.
     * @param entrySource Mağazayı ne açtı ([ShopFunnel] `ENTRY_*`); yalnızca ölçüm. Mağaza zaten
     *   açıksa yeni açılış sayılmaz (shop_opened gitmez).
     * @return mağaza açıldıysa (ya da zaten açıksa) true; kilit ya da öğretmen engeli varsa false.
     */
    fun openShopFragment(
        focusStreakFreeze: Boolean = false,
        focusSobiCredits: Boolean = false,
        entrySource: String = ShopFunnel.ENTRY_OTHER,
    ): Boolean {
        val overTopLayer = isTopLayerScreenOpen()
        // Kilit ders sürerken alt menü / üst panel ile ekrandan kaçılmasın diye; mağazayı da
        // haritadaki yerine açtırmıyor. Ders açıkken mağaza dersin ÜSTÜNE açıldığı (ve kapanınca
        // derse dönüldüğü) için orada kilit engel değil: eskiden Sobi'deki "Kredi al" sessizce
        // hiçbir şey yapmıyordu.
        if (!overTopLayer && MainActivityChromeBlocker.currentLockDepth() > 0) return false
        // Öğretmenin satın alacağı bir şey yok (bkz. TeacherApprovalGate.blockPurchasesForTeacher).
        // Mağazanın her girişi (üst panel, kupa yolu canı, özelleştirme) buradan geçiyor.
        if (TeacherApprovalGate.blockPurchasesForTeacher(this)) return false

        if (overTopLayer) {
            // fragmentContainerID üst katmandaki ekranların ALTINDA; mağaza oraya eklenirse
            // arkada kalıyordu (öğretici, abaküs, flaş, kupa yolu). Alttaki ekrana dokunulmuyor:
            // öğreticinin adımı, dersin sorusu olduğu gibi bekliyor.
            if (isShopOpen()) return true
            binding.shopOverlayContainer.visibility = View.VISIBLE
            supportFragmentManager.beginTransaction()
                .setCustomAnimations(R.anim.slide_down, R.anim.slide_up, R.anim.slide_down, R.anim.slide_up)
                .add(R.id.shopOverlayContainer, ShopFragment.newInstance(focusStreakFreeze, focusSobiCredits, entrySource))
                .addToBackStack(null)
                .commit()
            return true
        }

        val current = supportFragmentManager.findFragmentById(R.id.fragmentContainerID)
        if (current is ShopFragment) return true

        dismissMapLessonOverlayChrome()

        supportFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.slide_down, R.anim.slide_up, R.anim.slide_down, R.anim.slide_up)
            .add(R.id.fragmentContainerID, ShopFragment.newInstance(focusStreakFreeze, focusSobiCredits, entrySource))
            .addToBackStack(null)
            .commit()
        binding.fragmentContainerID.post { updateCurrencyPanelVisibility() }
        return true
    }

    /**
     * fragmentContainerID'nin üstündeki kaplardan birinde canlı bir ekran görünüyor mu
     * (ders, öğretici, flaş, kupa yolu, sonuç, rozet, menü, soru oluşturma).
     * Görünürlük de şart: boş ya da gizli kapta kalmış bir fragment ekranı kapatmıyor.
     */
    private fun isTopLayerScreenOpen(): Boolean {
        if (!::binding.isInitialized) return false
        return listOf(
            binding.abacusFragmentContainer,
            binding.resultFragmentContainer,
            binding.badgeFragmentContainter,
            binding.menuFragmentContainer,
            binding.createQuestionOverlayContainer,
        ).any { it.visibility == View.VISIBLE && liveOverlayIn(it.id) != null }
    }

    /**
     * Mağaza hangi kapta olursa olsun açık mı. findFragmentById değil: mağazanın üstünde reklam
     * sandığı açıkken kabın en üstteki fragment'i sandık oluyor.
     */
    private fun isShopOpen(): Boolean = supportFragmentManager.fragments.any { it is ShopFragment }

    /** [action]'ı mağaza kapanınca bir kez çalıştırır (mağaza [openShopFragment] ile açılmış olmalı). */
    fun doAfterShopClosed(action: () -> Unit) {
        val fm = supportFragmentManager
        fm.addOnBackStackChangedListener(object : FragmentManager.OnBackStackChangedListener {
            private var done = false
            override fun onBackStackChanged() {
                // İlk tetiklenme mağazanın eklenmesi; sandık gibi mağaza içi girişler de buraya düşer.
                if (done || isShopOpen()) return
                done = true
                // Dinleyici listesi dolaşılırken çıkarmak sıradaki dinleyiciyi atlatabiliyor; sonraki karede.
                binding.root.post { fm.removeOnBackStackChangedListener(this) }
                action()
            }
        })
    }

}
