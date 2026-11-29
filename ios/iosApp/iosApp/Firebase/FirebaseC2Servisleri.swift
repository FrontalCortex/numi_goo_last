import FirebaseAuth
import FirebaseFirestore
import Foundation
import Shared

// Firebase kipinin (`-ortam firebase`) Aşama C2 servisleri: Aşama C'den sonra bellekte kalan işlemlerin gerçeğe
// bağlanması (ios/docs/FIREBASE_BAGLANTI_PLANI.md bölüm 7; ios/README.md "Firebase"). Kalıp Aşama C ile aynı: ekranlar
// bugünkü protokolleri kullanır, gerçek çağrılar girişte sahte servislere takılır (FirebaseOrtam.yazanlariBagla).
//
//   Rozet sayaçları  FirebaseRozetYazici          users/{uid}/badgeProgress/state transaction + merge
//                                                  (Android BadgeProgressFirestore.incrementBadgeProgressAndDetectLevelUp:249-500,
//                                                  sync{Dino,…}ProgressAndDetectLevelUp:524-837; rules :275-378 istemciye açık)
//   Kupa geçmişi     FirebaseKupaGecmisDeposu     users/{uid}/cupHistory R (Android CupHistoryRepository; rules :446-450)
//   Lider tablosu    FirebaseLiderlikDeposu       lessonLeaderboards/{id}/entries L + publicProfiles whereIn R
//                                                  (Android LessonLeaderboardRepository.listenLeaderboard:186-259; rules :724-734)
//   Günlük soru      FirebaseGunlukSoruDeposu     users/{uid}/dailyQuestion/current R/W, successRate/dailyQuestionSuccessRate/… R/W
//                                                  (Android DailyQuestionRepository; rules :238-245 catch-all, :791)
//   Can              FirebaseCanSatinAlma         `buyEnergyWithKeys` (Android ServerEnergy:81-103; functions/index.js:8006)
//   Seri             FirebaseSeriCagrisi          `buyStreakFreeze` (index.js:7248), `claimStreakReward` (index.js:7319)
//   Ders sonu        FirebaseDersSonuKayitlari    öğrenme süresi görevi, applyPendingLearningMinutes, tekrar oynanan sandık
//                    (uzantı)                     (rekor/yıldız görevi + rozet), lessonMilestones.chest
//
// Otomatik açılış kuralı: DEBUG test senaryosu (`-testSenaryo …`) açılışında bu dosyanın YAZAN yollarının hiçbiri
// çalışmaz (FirebaseC2.senaryodaKapali); yazımlar yalnızca kullanıcı eylemiyle olur. Okuyan yollar serbesttir.
// Tek istisna `-testSenaryo yaz2`: o senaryonun çalışan adımının adı (ör. "dailyQuestion oluşturma") yalnızca adım
// sürerken açılır (FirebaseTestSenaryosu.yaz2AdimiAcik).
// Günlüğe değer yazılmaz: yol kalıbı (uid yerine "{uid}"), alan adları, sayılar, hata kodu, süre.

// MARK: - Ortak

enum FirebaseC2 {
    /// DEBUG test senaryosu açılışında C2'nin yazan yolları kapalı (günlüğe "atlandı" yazılır). Release'de hep false.
    static func senaryodaKapali(_ ad: String) -> Bool {
        #if DEBUG
        if let senaryo = FirebaseTestSenaryosu.istenen {
            // `-testSenaryo yaz2`: yalnızca o an çalışan adımın yazımı açık (Firebase/FirebaseTestSenaryosu.swift).
            if FirebaseTestSenaryosu.yaz2AdimiAcik(ad) {
                FirebaseVeri.yaz("\(ad) açık: test senaryosu yaz2 adımı")
                return false
            }
            FirebaseVeri.yaz("\(ad) atlandı: test senaryosu (\(senaryo)) açılışında C2 yazımları kapalı")
            return true
        }
        #endif
        return false
    }

    static func simdiMs() -> Int64 {
        return Int64(Date().timeIntervalSince1970 * 1000.0)
    }
}

/// Kapanışlar arasında paylaşılan değişken (yakalanan `var` yerine; geri çağrılar hep ana kuyrukta çalışır).
final class FirebaseKutu<Deger> {
    var deger: Deger

    init(_ deger: Deger) {
        self.deger = deger
    }
}

extension FirebaseVeri {
    /// Functions hata kodunun adı (Android FirebaseFunctionsException.Code; StreakScreenLogic.errorText bunu bekler).
    /// Functions dışı hata nil.
    static func cagriKodu(_ hata: Error) -> String? {
        let ns: NSError = hata as NSError
        guard ns.domain == "com.firebase.functions" else { return nil }
        switch ns.code {
        case 1: return "cancelled"
        case 3: return "invalid-argument"
        case 4: return "deadline-exceeded"
        case 5: return "not-found"
        case 6: return "already-exists"
        case 7: return "permission-denied"
        case 8: return "resource-exhausted"
        case 9: return "failed-precondition"
        case 10: return "aborted"
        case 11: return "out-of-range"
        case 12: return "unimplemented"
        case 13: return "internal"
        case 14: return "unavailable"
        case 15: return "data-loss"
        case 16: return "unauthenticated"
        default: return "unknown"
        }
    }
}

// MARK: - Rozet sayaçları (users/{uid}/badgeProgress/state)

/// İşlem içinde hesaplanan sonuç (transaction bloğundan tamamlanma bloğuna taşınır).
private final class FirebaseRozetIslemi {
    let onceki: [String: Any]?
    let yazilan: [String: Any]
    let artis: BadgeIncrementTransactionResult?
    let kupa: CupBadgeSyncResult?

    init(onceki: [String: Any]?, yazilan: [String: Any], artis: BadgeIncrementTransactionResult?, kupa: CupBadgeSyncResult?) {
        self.onceki = onceki
        self.yazilan = yazilan
        self.artis = artis
        self.kupa = kupa
    }
}

/// Android BadgeProgressFirestore'un iki transaction'ı. Hesap ortak kodda (computeIncrementBadgeProgressTransaction /
/// finishIncrementBadgeProgress, computeCupBadgeProgressSync / resolveCupBadgeLevelUpChain); burada yalnızca
/// `runTransaction` → `set(updateMap, merge)`. Değerler Android gibi mutlak sayı (FieldValue.increment yok); kurallar
/// (rules :298 COUNTER_MAX_STEP, kupa sayaçları `max_*` tepe değerini aşamaz) aynı yazımı kabul eder. Başarıdan sonra
/// bellekteki rozet belgesi (Rozetler ekranı) yazılanla güncellenir.
enum FirebaseRozetYazici {
    private static func belge(_ uid: String) -> DocumentReference {
        return Firestore.firestore().document(BadgeProgressFirestore.shared.badgeStateDocumentPath(uid: uid))
    }

    /// Android `MissionsProgressStore.calendarDayId()` (roket rozetinin günlük sayacı).
    private static func gunKimligi() -> String {
        let dilim: Kotlinx_datetimeTimeZone = Kotlinx_datetimeTimeZone.companion.currentSystemDefault()
        return KupaZamanKt.kupaCalendarDayId(nowMs: KupaZamanKt.kupaNowMs(), timeZone: dilim)
    }

    /// ChestFragment.claim / ChestResult (tekrar) / TasksFragment (günlük soru ödülü) → incrementBadgeProgressAndDetectLevelUp.
    static func sayaclariArtir(_ girdi: RozetKazanimGirdisi, tamam: @escaping ([String]) -> Void) {
        guard let uid = Auth.auth().currentUser?.uid else {
            tamam([])
            return
        }
        if FirebaseC2.senaryodaKapali("badgeProgress sayaç") {
            tamam([])
            return
        }
        let ref: DocumentReference = belge(uid)
        let kalip: String = FirebaseVeri.yolKalibi(ref.path)
        let periyot: String = FishingStreakPeriod.shared.currentPeriodKey(nowMs: FirebaseC2.simdiMs())
        let bugun: String = gunKimligi()
        let baslangic: Date = Date()
        Firestore.firestore().runTransaction({ (islem, hataIsaretcisi) -> Any? in
            do {
                let anlik: DocumentSnapshot = try islem.getDocument(ref)
                let onceki: [String: Any]? = anlik.exists ? FirebaseVeri.duzlestir(anlik.data() ?? [:]) : nil
                let sonuc: BadgeIncrementTransactionResult = BadgeProgressFirestore.shared.computeIncrementBadgeProgressTransaction(
                    snapshot: onceki,
                    incrementDart: girdi.dart,
                    incrementBowlingBy: Int32(girdi.bowlingAdedi),
                    incrementKarate: girdi.karate,
                    incrementRocketDailyLessons: girdi.roketGunlukDers,
                    incrementGolf: girdi.golf,
                    incrementFishing: girdi.olta,
                    incrementTornado: girdi.kasirga,
                    incrementVolcano: girdi.yanardag,
                    dailyQuestionPeriodKey: girdi.gunlukSoruPeriyodu,
                    today: bugun,
                    currentPeriodKey: periyot
                )
                let alanlar: [String: Any] = FirebaseVeri.yazimIcin(sonuc.updateMap, zamanAlanlari: [])
                islem.setData(alanlar, forDocument: ref, merge: true)
                return FirebaseRozetIslemi(onceki: onceki, yazilan: alanlar, artis: sonuc, kupa: nil)
            } catch {
                hataIsaretcisi?.pointee = error as NSError
                return nil
            }
        }) { (deger: Any?, hata: Error?) in
            DispatchQueue.main.async {
                guard hata == nil, let islem = deger as? FirebaseRozetIslemi, let sonuc = islem.artis else {
                    let kod: String = hata.map { FirebaseVeri.hataKodu($0, ayrinti: true) } ?? "sonuç yok"
                    FirebaseVeri.yaz("badgeProgress sayaç HATA \(kalip) \(kod)")
                    tamam([])
                    return
                }
                FirebaseVeri.yaz("badgeProgress sayaç yazıldı \(kalip) (merge) alanlar: \(FirebaseVeri.yazilanAlanlar(islem.yazilan)) \(FirebaseVeri.ms(baslangic)) ms")
                // Android: bellek durumu (BadgeProgressRepository) belgeden kurulu; sonra kutlama listesi.
                KupaEkranKoprusu.shared.rozetDurumunuYukle(doc: islem.onceki)
                let yukler: [BadgeLevelUpPayload] = BadgeProgressFirestore.shared.finishIncrementBadgeProgress(
                    result: sonuc,
                    incrementDart: girdi.dart,
                    incrementBowlingBy: Int32(girdi.bowlingAdedi),
                    incrementKarate: girdi.karate,
                    incrementGolf: girdi.golf,
                    incrementFishing: girdi.olta,
                    incrementTornado: girdi.kasirga,
                    incrementVolcano: girdi.yanardag
                )
                belleginiGuncelle(onceki: islem.onceki, yazilan: islem.yazilan)
                tamam(yukler.map { BadgeProgressFirestore.shared.payloadToQueueItem(payload: $0) })
            }
        }
    }

    /// Kupa dersi sonrası (Android BadgePrecalcHelper.executeCupDeltaUpdateAsync → sync<X>ProgressAndDetectLevelUp):
    /// `submitCupResult`'ın yeni puanı kayıtlı tepe değerden büyükse alan yazılır.
    static func kupaRozetiniEsitle(mod: BadgeAnimMode, yeniSkor: Int, tamam: @escaping ([String]) -> Void) {
        let firestore = BadgeProgressFirestore.shared
        guard let uid = Auth.auth().currentUser?.uid, let alan: String = firestore.cupBadgeProgressField(mode: mod) else {
            tamam([])
            return
        }
        if FirebaseC2.senaryodaKapali("badgeProgress kupa eşitlemesi") {
            tamam([])
            return
        }
        let ref: DocumentReference = belge(uid)
        let kalip: String = FirebaseVeri.yolKalibi(ref.path)
        let skor: Int32 = Int32(max(0, yeniSkor))
        Firestore.firestore().runTransaction({ (islem, hataIsaretcisi) -> Any? in
            do {
                let anlik: DocumentSnapshot = try islem.getDocument(ref)
                let onceki: [String: Any]? = anlik.exists ? FirebaseVeri.duzlestir(anlik.data() ?? [:]) : nil
                let sonuc: CupBadgeSyncResult = firestore.computeCupBadgeProgressSync(field: alan, snapshot: onceki, newCupScore: skor)
                var alanlar: [String: Any] = [:]
                if let yazilacak = sonuc.updateMap {
                    alanlar = FirebaseVeri.yazimIcin(yazilacak, zamanAlanlari: [])
                    islem.setData(alanlar, forDocument: ref, merge: true)
                }
                return FirebaseRozetIslemi(onceki: onceki, yazilan: alanlar, artis: nil, kupa: sonuc)
            } catch {
                hataIsaretcisi?.pointee = error as NSError
                return nil
            }
        }) { (deger: Any?, hata: Error?) in
            DispatchQueue.main.async {
                guard hata == nil, let islem = deger as? FirebaseRozetIslemi, let sonuc = islem.kupa else {
                    let kod: String = hata.map { FirebaseVeri.hataKodu($0, ayrinti: true) } ?? "sonuç yok"
                    FirebaseVeri.yaz("badgeProgress kupa eşitlemesi HATA \(kalip) \(kod)")
                    tamam([])
                    return
                }
                if islem.yazilan.isEmpty {
                    FirebaseVeri.yaz("badgeProgress kupa eşitlemesi: değişiklik yok (\(alan))")
                } else {
                    FirebaseVeri.yaz("badgeProgress kupa eşitlemesi yazıldı \(kalip) (merge) alanlar: \(FirebaseVeri.yazilanAlanlar(islem.yazilan))")
                    belleginiGuncelle(onceki: islem.onceki, yazilan: islem.yazilan)
                }
                let yukler: [BadgeLevelUpPayload] = firestore.resolveCupBadgeLevelUpChain(mode: mod, before: sonuc.before, after: sonuc.after)
                tamam(yukler.map { firestore.payloadToQueueItem(payload: $0) })
            }
        }
    }

    /// Rozetler ekranının okuduğu bellek belgesi (SahteOrtam.rozetDeposu) yazılanla birleşir.
    private static func belleginiGuncelle(onceki: [String: Any]?, yazilan: [String: Any]) {
        guard let depo = SahteOrtam.ortak.rozetDeposu else { return }
        var yeni: [String: Any] = onceki ?? (depo.dokuman ?? [:])
        for (alan, deger) in yazilan {
            yeni[alan] = deger
        }
        depo.dokuman = yeni
    }
}

// MARK: - Kupa geçmişi (users/{uid}/cupHistory)

/// Android CupHistoryRepository.fetchHistory / fetchHistorySince: `cupHistory` koleksiyonu (sıralama ve sınır yok),
/// başlangıç verilirse `documentId() >= başlangıç`; alanı sayı olan belgeler `(id, değer)` olur, kimliğe göre sıralanır
/// (mapSnapshot). Güncel skor `cupWayProgress/progress` belgesinden; okuma hatasında hiç çağrılmaz (Android böyle).
final class FirebaseKupaGecmisDeposu: KupaGecmisDeposu {
    func gecmisiGetir(
        kullaniciKimligi: String,
        alan: String,
        baslangicKimligi: String,
        tamam: @escaping ([KupaGecmisKaydi]) -> Void
    ) {
        guard !kullaniciKimligi.isEmpty else {
            tamam([])
            return
        }
        let yol: String = CupHistoryRepository.shared.historyCollectionPath(uid: kullaniciKimligi)
        var sorgu: Query = Firestore.firestore().collection(yol)
        if !baslangicKimligi.isEmpty {
            sorgu = sorgu.whereField(FieldPath.documentID(), isGreaterThanOrEqualTo: baslangicKimligi)
        }
        let kalip: String = FirebaseVeri.yolKalibi(yol)
        let baslangic: Date = Date()
        sorgu.getDocuments { anlik, hata in
            DispatchQueue.main.async {
                guard hata == nil, let anlik = anlik else {
                    FirebaseVeri.yaz("cupHistory okuma HATA \(kalip) \(hata.map { FirebaseVeri.hataKodu($0, ayrinti: true) } ?? "")")
                    tamam([])
                    return
                }
                var kayitlar: [KupaGecmisKaydi] = []
                for belge in anlik.documents {
                    if let sayi = belge.data()[alan] as? NSNumber {
                        kayitlar.append(KupaGecmisKaydi(tarihKimligi: belge.documentID, deger: sayi.intValue))
                    }
                }
                kayitlar.sort { $0.tarihKimligi < $1.tarihKimligi }
                FirebaseVeri.yaz("cupHistory okundu \(kalip): \(anlik.documents.count) belge, \(kayitlar.count) gün (\(alan)) \(FirebaseVeri.ms(baslangic)) ms")
                tamam(kayitlar)
            }
        }
    }

    func guncelSkoruGetir(kullaniciKimligi: String, alan: String, tamam: @escaping (Int?) -> Void) {
        guard !kullaniciKimligi.isEmpty else { return }
        let ref: DocumentReference = Firestore.firestore()
            .collection(AuthRules.shared.COLLECTION_USERS)
            .document(kullaniciKimligi)
            .collection("cupWayProgress")
            .document("progress")
        ref.getDocument { anlik, hata in
            DispatchQueue.main.async {
                guard hata == nil, let anlik = anlik else {
                    FirebaseVeri.yaz("cupWayProgress okuma HATA \(hata.map { FirebaseVeri.hataKodu($0, ayrinti: true) } ?? "")")
                    return
                }
                let deger: Int? = anlik.exists ? (anlik.data()?[alan] as? NSNumber)?.intValue : nil
                tamam(deger)
            }
        }
    }
}

// MARK: - Ders lider tablosu (yalnızca okuma)

/// Android LessonLeaderboardRepository.listenLeaderboard: `entries` `orderBy(recordScore, DESC).limit(100)` canlı
/// dinlenir; avatarı önbellekte olmayan uid'ler 30'luk parçalarla `publicProfiles` `whereIn(documentId)` ile okunur
/// (alan `avatarConfig`; belge yoksa ""). Skor gönderimi (`submitLeaderboardScore`) burada YOK ve kapalı kalır
/// (FirebaseAyar.liderTablosuGonder).
final class FirebaseLiderlikDeposu: KupaLiderlikDeposu {
    private var avatarOnbellegi: [String: String] = [:]

    var oturumKimligi: String {
        return Auth.auth().currentUser?.uid ?? ""
    }

    func dinle(
        partId: Int,
        dersAnahtari: String,
        sezon: Int,
        guncelle: @escaping ([KupaLiderKaydi]) -> Void,
        hata: @escaping (String, Bool) -> Void
    ) -> KupaDinlemeTutamagi {
        let depo = LessonLeaderboardRepository.shared
        let yol: String = depo.entriesCollectionPath(partId: Int32(partId), lessonKey: dersAnahtari, season: Int32(sezon))
        let sorgu: Query = Firestore.firestore()
            .collection(yol)
            .order(by: depo.F_SCORE, descending: true)
            .limit(to: Int(depo.LEADERBOARD_LIST_QUERY_LIMIT))
        let baslangic: Date = Date()
        let ilk: FirebaseKutu<Bool> = FirebaseKutu(false)
        let kayit: ListenerRegistration = sorgu.addSnapshotListener { [weak self] anlik, hataNesnesi in
            DispatchQueue.main.async {
                if let h = hataNesnesi {
                    let ns: NSError = h as NSError
                    FirebaseVeri.yaz("lider tablosu dinleyici HATA \(FirebaseVeri.hataKodu(h, ayrinti: true))")
                    let yetki: Bool = ns.domain == "FIRFirestoreErrorDomain" && ns.code == 7
                    hata(ns.localizedDescription, yetki)
                    return
                }
                guard let self = self, let anlik = anlik else { return }
                var belgeler: [(String, [String: Any])] = []
                for belge in anlik.documents {
                    belgeler.append((belge.documentID, FirebaseVeri.duzlestir(belge.data())))
                }
                if !ilk.deger {
                    ilk.deger = true
                    let alanlar: String = belgeler.first.map { FirebaseVeri.alanAdlari($0.1) } ?? "-"
                    FirebaseVeri.yaz("lider tablosu ilk değer: \(belgeler.count) satır, ilk satır \(alanlar) \(FirebaseVeri.ms(baslangic)) ms")
                }
                guncelle(self.kayitlar(belgeler))
                self.eksikAvatarlariOku(belgeler.map { $0.0 }) { [weak self] in
                    guard let self = self else { return }
                    guncelle(self.kayitlar(belgeler))
                }
            }
        }
        return KupaDinlemeTutamagi(iptal: { kayit.remove() })
    }

    private func kayitlar(_ belgeler: [(String, [String: Any])]) -> [KupaLiderKaydi] {
        let depo = LessonLeaderboardRepository.shared
        return belgeler.map { (kimlik: String, veri: [String: Any]) -> KupaLiderKaydi in
            KupaLiderKaydi(
                kullaniciKimligi: kimlik,
                puan: Int(depo.rankingScore(recordScoreValue: veri[depo.F_SCORE])),
                ad: (veri[depo.F_NAME] as? String) ?? "",
                rekorEtiketi: (veri[depo.F_LABEL] as? String) ?? "",
                avatarConfig: avatarOnbellegi[kimlik] ?? ""
            )
        }
    }

    /// Önbellekte olmayanlar (LessonLeaderboardRepository.missingAvatarChunks, 30'luk parçalar). Hepsi bitince `bitti`.
    private func eksikAvatarlariOku(_ uidler: [String], bitti: @escaping () -> Void) {
        let parcalar: [[String]] = LessonLeaderboardRepository.shared.missingAvatarChunks(
            uids: uidler, avatarCache: avatarOnbellegi, ownUid: nil, ownAvatarConfig: nil
        )
        if parcalar.isEmpty { return }
        let kalan: FirebaseKutu<Int> = FirebaseKutu(parcalar.count)
        for parca in parcalar {
            Firestore.firestore()
                .collection(LessonLeaderboardRepository.shared.PUBLIC_PROFILES_COLLECTION)
                .whereField(FieldPath.documentID(), in: parca)
                .getDocuments { [weak self] anlik, hata in
                    DispatchQueue.main.async {
                        guard let self = self else { return }
                        if hata == nil, let anlik = anlik {
                            for kimlik in parca {
                                self.avatarOnbellegi[kimlik] = ""
                            }
                            for belge in anlik.documents {
                                self.avatarOnbellegi[belge.documentID] = (belge.data()[AvatarRules.shared.FIRESTORE_FIELD] as? String) ?? ""
                            }
                        } else if let h = hata {
                            FirebaseVeri.yaz("lider tablosu publicProfiles HATA \(FirebaseVeri.hataKodu(h, ayrinti: true))")
                        }
                        kalan.deger -= 1
                        if kalan.deger == 0 {
                            bitti()
                        }
                    }
                }
        }
    }
}

// MARK: - Günlük soru (users/{uid}/dailyQuestion/current)

/// Android DailyQuestionRepository'nin Firestore akışı (kurallar ortak koddaki DailyQuestionRepository /
/// DailyQuestionPoolBuilder; sahte kipteki BellekIciGunlukSoruDeposu'nun gerçek karşılığı):
///   - loadOrCreateChallenge: `current` okunur; dönemi ve soru sayısı uygunsa kullanılır, değilse yeni meydan okuma
///     kurulur ve `set` (merge'süz) yazılır. Okuma hatasında son meydan okuma (Android: yerel önbellek), oluşturma yok.
///   - loadChallengeForCard: + oynanacak sorunun küresel başarı oranı (`successRate/…/{ünite}.<zorluk>_rate`).
///   - markRewardClaimed: `{rewardClaimed: true}` merge; clearPendingDiamondContinue: `pendingContinueSlotIndex` silinir.
///   - soru sonucu: doğruda incrementSolvedCount (transaction, `solvedCount` + bekleyen devamın silinmesi), yanlışta
///     markPendingDiamondContinue (merge); ikisinde de recordQuestionResult (başarı oranı belgesi, transaction).
/// Soru havuzu kısım 1–3'ün buluttan okunan ders listelerinden (Android loadDailyQuestionSources).
/// Kırık kalp ve kart animasyonu Android'de de cihazda (SharedPreferences); burada hesap başına bellekte.
final class FirebaseGunlukSoruDeposu: GunlukSoruDeposu {
    static let ortak: FirebaseGunlukSoruDeposu = FirebaseGunlukSoruDeposu()

    private let havuz: DailyQuestionPoolBuilder = GorevGunlukSoruKopruleriKt.gunlukSoruHavuzuVarsayilan()
    private var sonMeydanOkumalar: [String: DailyQuestionChallenge] = [:]
    private var kalpler: [String: DailyQuestionBrokenHeartStore] = [:]
    private var animler: [String: DailyQuestionCardProgressAnimStore] = [:]

    private var uid: String? {
        return Auth.auth().currentUser?.uid
    }

    var kalpDeposu: DailyQuestionBrokenHeartStore {
        let anahtar: String = uid ?? "misafir"
        if let mevcut = kalpler[anahtar] {
            return mevcut
        }
        let yeni: DailyQuestionBrokenHeartStore = GorevGunlukSoruKopruleriKt.bellekIciKalpDeposuKur(uid: uid)
        kalpler[anahtar] = yeni
        return yeni
    }

    var animDeposu: DailyQuestionCardProgressAnimStore {
        let anahtar: String = uid ?? "misafir"
        if let mevcut = animler[anahtar] {
            return mevcut
        }
        let yeni: DailyQuestionCardProgressAnimStore = GorevGunlukSoruKopruleriKt.bellekIciKartAnimDeposuKur(uid: uid)
        animler[anahtar] = yeni
        return yeni
    }

    private func belge(_ kimlik: String) -> DocumentReference {
        return Firestore.firestore().document(DailyQuestionRepository.shared.challengeDocPath(uid: kimlik))
    }

    /// TasksFragment.loadDailyQuestionSources: kısım 1, 2, 3 (bulut listesi yoksa şablon).
    private func kaynaklar() -> [DailyQuestionSource] {
        let veri = GlobalLessonData.shared
        let ilerleme: YonetimIlerlemeDeposu? = FirebaseOrtam.ortak.ilerlemeDeposu
        let p1: [LessonItem] = veri.loadLessonItemsForPart(partId: 1, cloudItems: ilerleme?.bulutOgeleri(partId: 1))
        let p2: [LessonItem] = veri.loadLessonItemsForPart(partId: 2, cloudItems: ilerleme?.bulutOgeleri(partId: 2))
        let p3: [LessonItem] = veri.loadLessonItemsForPart(partId: 3, cloudItems: ilerleme?.bulutOgeleri(partId: 3))
        return GorevGunlukSoruKopruleriKt.gunlukSoruKaynaklari(builder: havuz, part1Items: p1, part2Items: p2, part3Items: p3)
    }

    /// Belge okunur; geçerliyse döner, değilse (ve `olusturabilir` ise) yeni meydan okuma yazılır.
    private func yukleVeyaOlustur(
        kimlik: String,
        kaynak: [DailyQuestionSource],
        olusturabilir: Bool,
        tamam: @escaping (DailyQuestionChallenge?) -> Void
    ) {
        let periyot: String = GunlukSoruMantik.guncelPeriyot()
        let ref: DocumentReference = belge(kimlik)
        let kalip: String = FirebaseVeri.yolKalibi(ref.path)
        let baslangic: Date = Date()
        ref.getDocument { [weak self] anlik, hata in
            DispatchQueue.main.async {
                guard let self = self else { return }
                guard hata == nil, let anlik = anlik else {
                    FirebaseVeri.yaz("dailyQuestion okuma HATA \(kalip) \(hata.map { FirebaseVeri.hataKodu($0, ayrinti: true) } ?? "")")
                    let onceki: DailyQuestionChallenge? = self.sonMeydanOkumalar[kimlik]
                    tamam(onceki?.periodKey == periyot ? onceki : nil)
                    return
                }
                let veri: [String: Any]? = anlik.exists ? FirebaseVeri.duzlestir(anlik.data() ?? [:]) : nil
                if let cozulen = DailyQuestionRepository.shared.resolveLoadedChallenge(
                    docExists: anlik.exists, data: veri, periodKey: periyot
                ) {
                    FirebaseVeri.yaz("dailyQuestion okundu: var, çözüldü \(FirebaseVeri.ms(baslangic)) ms")
                    self.sonMeydanOkumalar[kimlik] = cozulen
                    tamam(cozulen)
                    return
                }
                FirebaseVeri.yaz("dailyQuestion okundu: \(anlik.exists ? "eski dönem/geçersiz" : "yok") \(FirebaseVeri.ms(baslangic)) ms")
                if !olusturabilir || FirebaseC2.senaryodaKapali("dailyQuestion oluşturma") {
                    tamam(nil)
                    return
                }
                guard let yeni = self.havuz.buildChallenge(periodKey: periyot, uidKey: kimlik, sources: kaynak) else {
                    tamam(nil)
                    return
                }
                self.sonMeydanOkumalar[kimlik] = yeni
                let alanlar: [String: Any] = FirebaseVeri.yazimIcin(
                    DailyQuestionRepository.shared.challengeToFirestoreMap(challenge: yeni), zamanAlanlari: []
                )
                ref.setData(alanlar) { yazimHatasi in
                    if let h = yazimHatasi {
                        FirebaseVeri.yaz("dailyQuestion yazım HATA \(kalip) \(FirebaseVeri.hataKodu(h, ayrinti: true))")
                    } else {
                        FirebaseVeri.yaz("dailyQuestion yazıldı \(kalip) (set) alanlar: \(FirebaseVeri.yazilanAlanlar(alanlar))")
                    }
                }
                tamam(yeni)
            }
        }
    }

    func kartiYukle(tamam: @escaping (DailyQuestionCardUiState) -> Void) {
        let kaynak: [DailyQuestionSource] = kaynaklar()
        let havuzVar: Bool = !kaynak.isEmpty
        let periyot: String = GunlukSoruMantik.guncelPeriyot()
        guard let kimlik = uid else {
            DispatchQueue.main.async {
                tamam(DailyQuestionRepository.shared.cardUiStateWithoutChallenge(periodKey: periyot, poolAvailable: havuzVar))
            }
            return
        }
        yukleVeyaOlustur(kimlik: kimlik, kaynak: kaynak, olusturabilir: true) { meydanOkuma in
            guard let bulunan = meydanOkuma else {
                tamam(DailyQuestionRepository.shared.cardUiStateWithoutChallenge(periodKey: periyot, poolAvailable: havuzVar))
                return
            }
            let durum: DailyQuestionCardUiState = DailyQuestionRepository.shared.toCardUiState(challenge: bulunan, poolAvailable: havuzVar)
            guard let yuva = bulunan.slotForPlay(),
                  let zorluk = DailyQuestionRepository.shared.difficultyKey(difficulty: yuva.difficulty) else {
                tamam(durum)
                return
            }
            FirebaseGunlukSoruDeposu.basariOraniniOku(yuva: yuva, zorluk: zorluk) { oran in
                let kutulu: KotlinInt? = oran.map { KotlinInt(int: Int32($0)) }
                tamam(GorevGunlukSoruKopruleriKt.gunlukSoruKartiBasariOraniyla(state: durum, globalSuccessRate: kutulu))
            }
        }
    }

    func meydanOkumayiYukle(tamam: @escaping (GunlukSoruYukleme) -> Void) {
        let kaynak: [DailyQuestionSource] = kaynaklar()
        guard let kimlik = uid, !kaynak.isEmpty else {
            DispatchQueue.main.async {
                tamam(.havuzBos)
            }
            return
        }
        yukleVeyaOlustur(kimlik: kimlik, kaynak: kaynak, olusturabilir: true) { meydanOkuma in
            if let bulunan = meydanOkuma {
                tamam(.hazir(bulunan))
            } else {
                tamam(.havuzBos)
            }
        }
    }

    /// Okuma yalnızca (DEBUG `-testSenaryo oku2`): belge varsa çözülür, hiçbir şey yazılmaz.
    func durumuOku(tamam: @escaping (DailyQuestionChallenge?) -> Void) {
        guard let kimlik = uid else {
            tamam(nil)
            return
        }
        yukleVeyaOlustur(kimlik: kimlik, kaynak: [], olusturabilir: false, tamam: tamam)
    }

    func odulAlindiIsaretle(periodKey: String) {
        guard let kimlik = uid else { return }
        let ref: DocumentReference = belge(kimlik)
        let alanlar: [String: Any] = [DailyQuestionRepository.shared.FIELD_REWARD_CLAIMED: true]
        yaz(ref, alanlar, birlestir: true, ad: "markRewardClaimed")
    }

    func devamBeklemesiniKaldir(periodKey: String, tamam: @escaping () -> Void) {
        guard let kimlik = uid else {
            DispatchQueue.main.async { tamam() }
            return
        }
        let ref: DocumentReference = belge(kimlik)
        let kalip: String = FirebaseVeri.yolKalibi(ref.path)
        ref.updateData([DailyQuestionRepository.shared.FIELD_PENDING_CONTINUE_SLOT: FieldValue.delete()]) { hata in
            if let h = hata {
                FirebaseVeri.yaz("dailyQuestion clearPendingDiamondContinue HATA \(kalip) \(FirebaseVeri.hataKodu(h, ayrinti: true))")
            } else {
                FirebaseVeri.yaz("dailyQuestion clearPendingDiamondContinue \(kalip)")
            }
        }
        // Yerel önbellek (Firestore gecikme telafisi) yazımı hemen gösterir; sunucu onayı beklenmez.
        DispatchQueue.main.async { tamam() }
    }

    /// Android BlindingLessonFragment.handleDailyQuestionWrongAnswer / handleDailyQuestionLessonComplete
    /// (ortak koddaki gunlukSoruSonucunuIsle sırası): dönem geçtiyse hiçbir şey yazılmaz.
    func soruSonucunuYaz(periodKey: String, slotIndex: Int, dogru: Bool, tamam: @escaping () -> Void) {
        guard let kimlik = uid, !periodKey.isEmpty, periodKey == GunlukSoruMantik.guncelPeriyot() else {
            DispatchQueue.main.async { tamam() }
            return
        }
        let ref: DocumentReference = belge(kimlik)
        let kurallar = DailyQuestionRepository.shared
        if let meydanOkuma = sonMeydanOkumalar[kimlik], slotIndex >= 0, slotIndex < meydanOkuma.questions.count {
            FirebaseGunlukSoruDeposu.basariOraniniYaz(yuva: meydanOkuma.questions[slotIndex], dogru: dogru)
        }
        if dogru {
            let kalip: String = FirebaseVeri.yolKalibi(ref.path)
            Firestore.firestore().runTransaction({ (islem, hataIsaretcisi) -> Any? in
                do {
                    let anlik: DocumentSnapshot = try islem.getDocument(ref)
                    guard anlik.exists else { return "belge yok" }
                    let mevcut: KotlinLong? = (anlik.get(kurallar.FIELD_SOLVED_COUNT) as? NSNumber).map { KotlinLong(longLong: $0.int64Value) }
                    let yeni: Int32 = kurallar.nextSolvedCount(currentSolvedCount: mevcut)
                    islem.updateData([
                        kurallar.FIELD_SOLVED_COUNT: Int(yeni),
                        kurallar.FIELD_PENDING_CONTINUE_SLOT: FieldValue.delete()
                    ], forDocument: ref)
                    return "solvedCount \(yeni)"
                } catch {
                    hataIsaretcisi?.pointee = error as NSError
                    return nil
                }
            }) { (deger: Any?, hata: Error?) in
                if let h = hata {
                    FirebaseVeri.yaz("dailyQuestion incrementSolvedCount HATA \(kalip) \(FirebaseVeri.hataKodu(h, ayrinti: true))")
                } else {
                    FirebaseVeri.yaz("dailyQuestion incrementSolvedCount \(kalip): \((deger as? String) ?? "")")
                }
            }
            kalpDeposu.clearBrokenHold116(periodKey: periodKey)
        } else {
            let yuva: Int = Int(kurallar.safePendingContinueSlot(slotIndex: Int32(slotIndex)))
            yaz(ref, [kurallar.FIELD_PENDING_CONTINUE_SLOT: yuva], birlestir: true, ad: "markPendingDiamondContinue")
            kalpDeposu.requestPlayOnNextBind(periodKey: periodKey)
        }
        DispatchQueue.main.async { tamam() }
    }

    private func yaz(_ ref: DocumentReference, _ alanlar: [String: Any], birlestir: Bool, ad: String) {
        let kalip: String = FirebaseVeri.yolKalibi(ref.path)
        ref.setData(alanlar, merge: birlestir) { hata in
            if let h = hata {
                FirebaseVeri.yaz("dailyQuestion \(ad) HATA \(kalip) \(FirebaseVeri.hataKodu(h, ayrinti: true))")
            } else {
                FirebaseVeri.yaz("dailyQuestion \(ad) \(kalip) alanlar: \(FirebaseVeri.yazilanAlanlar(alanlar))")
            }
        }
    }

    /// Android DailyQuestionRepository (:97): `get` → `getLong("<zorluk>_rate")`; belge/alan yoksa ya da hata: nil.
    static func basariOraniniOku(yuva: DailyQuestionSlot, zorluk: String, tamam: @escaping (Int?) -> Void) {
        let kurallar = DailyQuestionRepository.shared
        Firestore.firestore().document(kurallar.successRateDocPath(slot: yuva)).getDocument { anlik, hata in
            DispatchQueue.main.async {
                if let h = hata {
                    FirebaseVeri.yaz("dailyQuestion başarı oranı HATA \(FirebaseVeri.hataKodu(h, ayrinti: true))")
                    tamam(nil)
                    return
                }
                tamam((anlik?.data()?[kurallar.rateField(difficultyKey: zorluk)] as? NSNumber)?.intValue)
            }
        }
    }

    /// Android recordQuestionResult (:223-266): transaction → `{<z>_total, <z>_success, <z>_rate}` merge.
    private static func basariOraniniYaz(yuva: DailyQuestionSlot, dogru: Bool) {
        let kurallar = DailyQuestionRepository.shared
        guard let zorluk = kurallar.difficultyKey(difficulty: yuva.difficulty) else { return }
        let ref: DocumentReference = Firestore.firestore().document(kurallar.successRateDocPath(slot: yuva))
        Firestore.firestore().runTransaction({ (islem, hataIsaretcisi) -> Any? in
            do {
                let anlik: DocumentSnapshot = try islem.getDocument(ref)
                let toplam: KotlinLong? = (anlik.get(kurallar.totalField(difficultyKey: zorluk)) as? NSNumber).map { KotlinLong(longLong: $0.int64Value) }
                let basari: KotlinLong? = (anlik.get(kurallar.successField(difficultyKey: zorluk)) as? NSNumber).map { KotlinLong(longLong: $0.int64Value) }
                let yama: [String: Any] = kurallar.successRateUpdates(
                    difficultyKey: zorluk, currentTotal: toplam, currentSuccess: basari, isSuccess: dogru
                )
                let alanlar: [String: Any] = FirebaseVeri.yazimIcin(yama, zamanAlanlari: [])
                islem.setData(alanlar, forDocument: ref, merge: true)
                return FirebaseVeri.yazilanAlanlar(alanlar)
            } catch {
                hataIsaretcisi?.pointee = error as NSError
                return nil
            }
        }) { (deger: Any?, hata: Error?) in
            if let h = hata {
                FirebaseVeri.yaz("dailyQuestion recordQuestionResult HATA \(FirebaseVeri.hataKodu(h, ayrinti: true))")
            } else {
                FirebaseVeri.yaz("dailyQuestion recordQuestionResult yazıldı alanlar: \((deger as? String) ?? "")")
            }
        }
    }
}

// MARK: - Anahtarla can (buyEnergyWithKeys)

/// Android ServerEnergy.buyWithKeys (:81-103) + ShopFragment (:250-290): gövde boş; yanıttaki `energyFullTime`
/// EnergyManager.adoptServerFullTime ile, `keys` cüzdana. `energyFullTime` ya da `keys` yoksa hata.
/// RESOURCE_EXHAUSTED → günlük sınır (sunucu ENERGY_KEY_BUY_DAILY_LIMIT); diğerleri (yetersiz anahtar dahil) → hata.
enum FirebaseCanSatinAlma {
    static func anahtarlaCanAl(tamam: @escaping (MagazaAnahtarCanSonucu) -> Void) {
        let enerji = ServerEnergy.shared
        Task { @MainActor in
            do {
                let yanit: [String: Any] = try await FirebaseCagri.cagir(enerji.FUNCTION_BUY_ENERGY_WITH_KEYS, enerji.buyWithKeysPayload())
                guard let sonuc = enerji.parseBuyWithKeysResult(data: yanit) else {
                    FirebaseVeri.yaz("buyEnergyWithKeys geçersiz yanıt (energyFullTime/keys yok)")
                    tamam(.hata)
                    return
                }
                let ortam: SahteOrtam = SahteOrtam.ortak
                ortam.enerji.sunucuDolumunuBenimse(sonuc.fullTime)
                var yeni: MagazaCuzdan = ortam.cuzdan.cuzdan
                yeni.anahtar = Int(sonuc.keys)
                ortam.cuzdan.hesabinCuzdaniniYukle(yeni)
                tamam(.verildi(kalanAnahtar: Int(sonuc.keys)))
            } catch {
                tamam(FirebaseVeri.cagriKodu(error) == "resource-exhausted" ? .gunlukSinir : .hata)
            }
        }
    }
}

// MARK: - Seri çağrıları (buyStreakFreeze, claimStreakReward)

/// SahteSeriServisi.gercekCagirici: callable sonucu ya da (Functions hata kodu adı, sunucu iletisi).
enum FirebaseSeriCagrisi {
    static func cagir(_ ad: String, _ govde: [String: Any], tamam: @escaping ([String: Any]?, String?, String?) -> Void) {
        Task { @MainActor in
            do {
                let yanit: [String: Any] = try await FirebaseCagri.cagir(ad, govde)
                tamam(yanit, nil, nil)
            } catch {
                tamam(nil, FirebaseVeri.cagriKodu(error), (error as NSError).localizedDescription)
            }
        }
    }
}

// MARK: - Ders sonu (Aşama C2 ekleri)

extension FirebaseDersSonuKayitlari {
    /// Android Abacus/Blinding/TutorialFragment onPause → MissionsProgressStore.recordLearningDurationMs(elapsedMs).
    static func ogrenmeSuresi(_ gecenMs: Int64) {
        if FirebaseC2.senaryodaKapali("missionProgress öğrenme süresi") { return }
        FirebaseOrtam.ortak.gorevler.kaydet("öğrenme süresi \(gecenMs / 1000) sn") { $0.recordLearningDurationMs(elapsedMs: gecenMs) }
    }

    /// Android ChestFragment.kt:218 ve ChestResult.kt:154: biriken öğrenme süresi dakikaya çevrilir (görev sayacı).
    static func bekleyenOgrenmeDakikalari() {
        if FirebaseC2.senaryodaKapali("missionProgress öğrenme dakikası") { return }
        FirebaseOrtam.ortak.gorevler.kaydet("öğrenme dakikası") { $0.applyPendingLearningMinutes() }
    }

    /// Android ChestResult continue, tekrar oynama dalı (ChestResult.kt:~118-255): applyPendingLearningMinutes, rekor
    /// kırıldıysa recordChestRecordBreakProgress, yıldız kazancı varsa recordChestStarGainProgress, sonra
    /// incrementBadgeProgressAndDetectLevelUp(karate, kasırga = kısım 4, yanardağ = kısım 8) — üçü de yoksa çağrı yok.
    /// Sandık açılmaz, callable yok. Ders ilerlemesi yazımı ortak koddan (LessonManager.updateLessonItem → sink).
    static func tekrarSandigi(partId: Int32, rekorKirildi: Bool, sonuc: ChestResultLogic.ReplayResult, yonetici: UygulamaYoneticisi?) {
        bekleyenOgrenmeDakikalari()
        if !FirebaseC2.senaryodaKapali("missionProgress tekrar sandığı") {
            let gorevler: FirebaseGorevlerVeriKaynagi = FirebaseOrtam.ortak.gorevler
            if rekorKirildi {
                gorevler.kaydet("sandık rekoru") { $0.recordChestRecordBreakProgress() }
            }
            if sonuc.gainedStars > 0 {
                gorevler.kaydet("sandık yıldızı \(sonuc.gainedStars)") { $0.recordChestStarGainProgress(amount: sonuc.gainedStars) }
            }
        }
        var girdi = RozetKazanimGirdisi()
        girdi.karate = sonuc.shouldIncrementKarate
        girdi.kasirga = ChestResultLogic.shared.shouldIncrementTornadoOnReplay(globalPartId: partId)
        girdi.yanardag = partId == 8
        yonetici?.rozetSayaclariniArtir(girdi)
    }

    /// Android LessonMilestones.recordChestRun (:108-137): kısım 1–6, süre okunabilmiş ve başarı ≥ %80 ise transaction
    /// içinde önceki `chest` okunur; ortak kural (LessonMilestoneRules.chestUpdate) değişiklik verirse
    /// `{partId, stableId, chest: {firstSec, firstAtMs, bestSec, bestAtMs}}` merge ile yazılır.
    static func sandikKosusu(partId: Int32, stableId: String, basariOrani: Float, sure: String) {
        let kurallar = LessonMilestoneRules.shared
        guard kurallar.isTrackedPart(partId: partId), !stableId.isEmpty else { return }
        let saniye: KotlinInt? = ChestResultLogic.shared.parseTimeToSeconds(value: sure)
        guard kurallar.isCountableRun(timeSec: saniye, successPct: basariOrani), let sureSn = saniye?.int32Value else { return }
        guard let uid = Auth.auth().currentUser?.uid else { return }
        if FirebaseC2.senaryodaKapali("lessonMilestones sandık süresi") { return }
        let ref: DocumentReference = Firestore.firestore()
            .collection(AuthRules.shared.COLLECTION_USERS).document(uid)
            .collection(kurallar.COLLECTION).document(kurallar.documentId(partId: partId, stableId: stableId))
        let kalip: String = FirebaseVeri.yolKalibi(ref.path)
        let simdi: Int64 = FirebaseC2.simdiMs()
        Firestore.firestore().runTransaction({ (islem, hataIsaretcisi) -> Any? in
            do {
                let anlik: DocumentSnapshot = try islem.getDocument(ref)
                let ham: [String: Any]? = anlik.get(kurallar.FIELD_CHEST) as? [String: Any]
                let onceki: LessonMilestoneRules.ChestTimes? = LessonMilestoneRules.ChestTimes.companion.fromMap(m: ham)
                guard let sonraki = kurallar.chestUpdate(prev: onceki, timeSec: sureSn, successPct: basariOrani, nowMs: simdi) else {
                    return "değişiklik yok"
                }
                let yama: [String: Any] = FirebaseVeri.yazimIcin(
                    kurallar.chestPatch(partId: partId, stableId: stableId, next: sonraki), zamanAlanlari: []
                )
                islem.setData(yama, forDocument: ref, merge: true)
                return "yazıldı (merge) alanlar: \(FirebaseVeri.yazilanAlanlar(yama)), en iyi \(sonraki.bestSec) sn"
            } catch {
                hataIsaretcisi?.pointee = error as NSError
                return nil
            }
        }) { (deger: Any?, hata: Error?) in
            if let h = hata {
                FirebaseVeri.yaz("lessonMilestones sandık süresi HATA \(kalip) \(FirebaseVeri.hataKodu(h, ayrinti: true))")
            } else {
                FirebaseVeri.yaz("lessonMilestones sandık süresi \(kalip): \((deger as? String) ?? "")")
            }
        }
    }
}
