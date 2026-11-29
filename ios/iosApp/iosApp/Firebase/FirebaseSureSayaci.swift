import FirebaseAuth
import FirebaseFirestore
import Foundation
import Shared

// Kullanım süresi sayacı (Android app/src/main/java/com/example/app/TimeTracker.kt). Kural ortak kodda
// (ios/shared/.../oyun/TimeTracker.kt: biriktirme, çökme kurtarması, eşitleme kararı, gün anahtarı); burada yalnızca
// zamanlayıcı, UserDefaults ve Firestore yazımı.
//
//   Android                                   iOS
//   MainActivity.onCreate → initialize        kabuğa her girişte initialize (UygulamaYoneticisi.sureSayaciniGuncelle)
//   MainActivity.onResume → startTracking     kabuk + scenePhase .active
//   MainActivity.onPause/onDestroy → stop     scenePhase .active dışı ya da kabuktan çıkış (giriş akışı)
//   10 sn ScheduledExecutor                    Timer (ana iş parçacığı)
//   SharedPreferences "time_tracker_prefs"    UserDefaults suite "time_tracker_prefs" (cihaz geneli, Android gibi)
//
// Canlıya yazılan (TimeTracker.syncToFirestore:145-152, tek `update`):
//   users/{uid}.totalTimeSpent             FieldValue.increment(saniye)
//   users/{uid}.dailyTimeSpent.<yyyyMMdd>  FieldValue.increment(saniye)   (bugün, cihazın yerel saat dilimi)
//   users/{uid}.dailyTimeSpent.<bugün-14>  FieldValue.delete()
// Kurallar: users update (firestore.rules:195-204) kendi belgesinde sunucu alanları dışını serbest bırakır; bu iki alan
// sunucu alanı değildir. Sunucu yalnızca okur (weeklyStats.js:144,171; publicProfiles aynası index.js:1611).
//
// Yalnızca Firebase kipinde çalışır; sahte kip ve ekran galerisi hiçbir şey saymaz ve yazmaz. DEBUG test senaryosu
// (`-testSenaryo …`) açılışında sayaç hiç kurulmaz (FirebaseC2.senaryodaKapali): ne sayar ne yazar, önceki
// açılıştan kalan bekleyen süre de o açılışta gönderilmez.
// Oturum yoksa (misafir) süre yerelde birikir ve bir sonraki eşitlemede o an oturumu açık hesaba yazılır (Android gibi).
// Günlüğe yalnızca alan adları, gün anahtarı ve saniye yazılır.

/// Ortak koddaki `TimeTrackerPlatform`'un gerçek uygulaması.
final class FirebaseSurePlatformu: NSObject, TimeTrackerPlatform {
    /// Zamanlayıcı tıkı (sayaç bağlar; ana iş parçacığında çağrılır).
    var tik: (() -> Void)? = nil
    private var zamanlayici: Timer? = nil

    func currentUid() -> String? {
        return Auth.auth().currentUser?.uid
    }

    /// Android syncToFirestore: `totalTimeSpent` + günün anahtarı artırılır, 14 gün öncesinin anahtarı silinir (tek update).
    /// Yerel sayaç ortak kodda yazım BAŞLARKEN sıfırlanır; hata olursa geri yüklenmez (Android de çevrimdışı kuyruğa güvenir).
    func incrementTotalTimeSpent(uid: String, seconds: Int64) {
        guard UygulamaOrtami.secili == .firebase else { return }
        if FirebaseC2.senaryodaKapali("totalTimeSpent süre") { return }
        let dilim: Kotlinx_datetimeTimeZone = Kotlinx_datetimeTimeZone.companion.currentSystemDefault()
        let yazim = TimeTracker.companion.buildSyncWrite(unsyncedSeconds: seconds, nowMs: FirebaseC2.simdiMs(), timeZone: dilim)
        let toplamAlani: String = TimeTracker.companion.FIELD_TOTAL_TIME_SPENT
        let gunAlani: String = yazim.dailyFieldPath.joined(separator: ".")
        let eskiAlan: String = yazim.expiredFieldPath.joined(separator: ".")
        var alanlar: [AnyHashable: Any] = [:]
        alanlar[AnyHashable(toplamAlani)] = FieldValue.increment(yazim.totalIncrement)
        alanlar[AnyHashable(FieldPath(yazim.dailyFieldPath))] = FieldValue.increment(yazim.dailyIncrement)
        alanlar[AnyHashable(FieldPath(yazim.expiredFieldPath))] = FieldValue.delete()
        let ref: DocumentReference = Firestore.firestore().collection(AuthRules.shared.COLLECTION_USERS).document(uid)
        ref.updateData(alanlar) { hata in
            if let hata = hata {
                FirebaseVeri.yaz("süre yazımı HATA \(FirebaseVeri.hataKodu(hata, ayrinti: true))")
            } else {
                FirebaseVeri.yaz("süre yazıldı (update): \(toplamAlani) +\(yazim.totalIncrement) sn, \(gunAlani) +\(yazim.dailyIncrement), \(eskiAlan) silindi")
            }
        }
    }

    /// Android TimeTracker.reset (`totalTimeSpent = değer`). Android'de çağıran yok; iOS'ta da çağrılmaz.
    func setTotalTimeSpent(uid: String, value: Int64) {
        guard UygulamaOrtami.secili == .firebase else { return }
        if FirebaseC2.senaryodaKapali("totalTimeSpent sıfırlama") { return }
        let toplamAlani: String = TimeTracker.companion.FIELD_TOTAL_TIME_SPENT
        let ref: DocumentReference = Firestore.firestore().collection(AuthRules.shared.COLLECTION_USERS).document(uid)
        ref.updateData([toplamAlani: value]) { hata in
            if let hata = hata {
                FirebaseVeri.yaz("süre sıfırlama HATA \(FirebaseVeri.hataKodu(hata, ayrinti: true))")
            } else {
                FirebaseVeri.yaz("süre sıfırlandı (update): \(toplamAlani) = \(value)")
            }
        }
    }

    /// Android scheduleAtFixedRate(10, 10 sn): ilk tık bir aralık sonra.
    func startPeriodicTick(intervalSeconds: Int64) {
        zamanlayici?.invalidate()
        let aralik: TimeInterval = TimeInterval(intervalSeconds)
        zamanlayici = Timer.scheduledTimer(withTimeInterval: aralik, repeats: true) { [weak self] _ in
            self?.tik?()
        }
    }

    func stopPeriodicTick() {
        zamanlayici?.invalidate()
        zamanlayici = nil
    }
}

/// Uygulamanın tek süre sayacı. Yalnızca ana iş parçacığından kullanılır (scenePhase ve yönetici çağrıları).
final class FirebaseSureSayaci {
    static let ortak: FirebaseSureSayaci = FirebaseSureSayaci()

    private var izleyici: TimeTracker? = nil
    /// Bu açılışta sayaç kurulmayacak (Firebase kipi değil ya da DEBUG test senaryosu).
    private var kapali: Bool = false
    /// Son çağrıda kabuk açık mıydı (kabuğa her girişte initialize; Android MainActivity.onCreate).
    private var kabuktaydi: Bool = false
    private var izliyor: Bool = false

    private init() {}

    /// Android `unsyncedTimeFlow.value`: henüz Firestore'a yazılmamış süre (saniye). Sayaç yoksa 0.
    var bekleyenSn: Int64 {
        return izleyici?.unsyncedTime ?? 0
    }

    /// - Parameters:
    ///   - kabukta: ana kabuk açık (giriş akışı ve bekleme ekranı sayılmaz; Android'de bunlar MainActivity dışında).
    ///   - onde: scenePhase `.active`.
    func guncelle(kabukta: Bool, onde: Bool) {
        guard let sayac = hazirla() else { return }
        if kabukta && !kabuktaydi {
            // Durmuşken: önceki çökmeden kalan süre (1 saatten azsa) eklenir, bekleyen süre oturum varsa yazılır.
            // Ortak `initialize()` ile aynı (Swift'te NSObject +initialize ile ad çakışmasın diye bu ad).
            sayac.acilistaHazirla()
            FirebaseVeri.yaz("süre sayacı hazır, bekleyen \(sayac.unsyncedTime) sn")
        }
        kabuktaydi = kabukta
        let calismali: Bool = kabukta && onde
        if calismali == izliyor { return }
        izliyor = calismali
        if calismali {
            sayac.startTracking()
        } else {
            // Kalan süre eklenir ve (oturum varsa) tek seferlik eşitlenir.
            sayac.stopTracking()
        }
    }

    private func hazirla() -> TimeTracker? {
        if let mevcut = izleyici {
            return mevcut
        }
        if kapali {
            return nil
        }
        guard UygulamaOrtami.secili == .firebase else {
            kapali = true
            return nil
        }
        if FirebaseC2.senaryodaKapali("süre sayacı (totalTimeSpent)") {
            kapali = true
            return nil
        }
        let platform: FirebaseSurePlatformu = FirebaseSurePlatformu()
        let depo: OgreticiKaliciDepo = OgreticiKaliciDepo(ad: TimeTracker.companion.PREFS_NAME)
        let yeni: TimeTracker = TimeTracker(
            prefs: depo,
            platform: platform,
            nowMs: { () -> KotlinLong in
                return KotlinLong(longLong: FirebaseC2.simdiMs())
            }
        )
        platform.tik = { [weak self] in
            self?.izleyici?.onPeriodicTick()
        }
        izleyici = yeni
        return yeni
    }
}
