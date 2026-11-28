import FirebaseAuth
import FirebaseFirestore
import Foundation
import Shared

// Firebase kipinin oyun servisleri, Aşama C (ios/docs/FIREBASE_BAGLANTI_PLANI.md, bölüm 3 ve 7).
// Ekranlar bugünkü protokolleri (ve SahteOrtam'ın bellek modellerini) kullanmaya devam eder; bu dosyadaki
// nesneler o protokollerin gerçek uygulamaları ya da sahte servislere takılan gerçek çağrılardır.
//
//   Can            FirebaseEnerjiPlatformu      `spendEnergy` + users/{uid}.energy_full_time (Android EnergyManager)
//   Sandık         FirebaseSandikServisi        `openChest`, `claimCupPathChest` (Android ServerRewards)
//   Görevler       FirebaseGorevlerVeriKaynagi  users/{uid}/missionProgress/state (Android MissionsProgressStore)
//   Özelleştirme   FirebaseSahiplikServisi      haveBead / haveFrame / abacusCustomization (Android *Firestore)
//   Cüzdan         FirebaseCuzdanYazici         `updateUserWallet` (Android UserWalletFirestore.applyDelta)
//   Kupa           FirebaseKupaGonderici        `submitCupResult` (Android CupScoreService.submitResult)
//   Seri           FirebaseSeriGonderici        `submitStreakDay` (Android StreakSyncService.syncPendingDays)

// MARK: - Can

/// Ortak koddaki `EnergyPlatform`'un gerçek uygulaması (Android EnergyManager.requestSpendOnServer:344-358,
/// syncFromFirestore:372-409). Sahte can servisinin platformuna takılır (MagazaSahteEnerjiPlatformu.gercek).
/// Zamanlayıcı yok: üst çubuk ve mağaza kendi saatleriyle `durum()` okur (sahte kipteki gibi).
final class FirebaseEnerjiPlatformu: NSObject, EnergyPlatform {
    private let uid: String
    private weak var servis: MagazaSahteEnerjiServisi?

    init(uid: String, servis: MagazaSahteEnerjiServisi) {
        self.uid = uid
        self.servis = servis
        super.init()
    }

    func isSignedIn() -> Bool {
        return Auth.auth().currentUser?.uid == uid
    }

    /// `spendEnergy {amount}` (functions/index.js:7969). Pro/sonsuz canda ortak kod bunu hiç çağırmaz.
    func callSpendEnergy(payload: [String: Any]) {
        Task { @MainActor [weak self] in
            do {
                let yanit: [String: Any] = try await FirebaseCagri.cagir("spendEnergy", payload)
                self?.servis?.sunucuHarcamaYaniti(yanit)
            } catch {
                self?.servis?.sunucuHarcamaHatasi()
            }
        }
    }

    /// `users/{uid}` okuması: energy_full_time (yoksa eski `energy` + `last_energy_update`).
    func loadUserDoc() {
        let ref: DocumentReference = Firestore.firestore().collection("users").document(uid)
        ref.getDocument { [weak self] anlik, hata in
            guard let servis = self?.servis else { return }
            if hata != nil {
                servis.kullaniciBelgesiOkunamadi()
                return
            }
            guard let anlik = anlik, anlik.exists else {
                servis.kullaniciBelgesiOkundu(belgeVar: false, dolum: nil, eskiCan: nil, eskiZaman: nil)
                return
            }
            FirebaseEnerjiPlatformu.belgeyiUygula(FirebaseVeri.duzlestir(anlik.data() ?? [:]), servis: servis)
        }
    }

    /// Belge alanlarını can kuralına verir (cüzdan dinleyicisinin ilk değeri de buradan geçer).
    static func belgeyiUygula(_ veri: [String: Any], servis: MagazaSahteEnerjiServisi) {
        let alan: String = EnergyManager.companion.FIELD_ENERGY_FULL_TIME
        let eskiCanAlani: String = EnergyManager.companion.LEGACY_FIELD_ENERGY
        let eskiZamanAlani: String = EnergyManager.companion.LEGACY_FIELD_LAST_UPDATE
        servis.kullaniciBelgesiOkundu(
            belgeVar: true,
            dolum: FirebaseVeri.uzunSayi(veri[alan]),
            eskiCan: FirebaseVeri.tamSayi(veri[eskiCanAlani]),
            eskiZaman: FirebaseVeri.uzunSayi(veri[eskiZamanAlani])
        )
        FirebaseVeri.yaz("can belgeden okundu: \(alan) \(veri[alan] != nil ? "var" : "yok")")
    }

    func cancelTick() {}

    func scheduleTick(delayMs: Int64) {}
}

// MARK: - Sandık

/// Sandık ekranının gerçek sunucusu (Android ServerRewards.openChest:111-160, claimCupPathChest:176-203).
/// Ödül sunucuda bakiyeye yazılır; cüzdan `users/{uid}` dinleyicisiyle güncellenir. Reklam sandığı Firebase
/// kipinde bellekte açıldığı için (SandikGirdisi.bellekte) Android'in `adNonce` yeniden deneme döngüsü burada yok.
final class FirebaseSandikServisi: SandikOdulServisi {
    func sandikAc(
        baslangicNadirligi: String,
        reklamNonce: String?,
        tamamla: @escaping (Result<SandikSunucuSonucu, Error>) -> Void
    ) {
        let govde: [String: Any] = ServerRewards.shared.openChestPayload(startRarity: baslangicNadirligi, adNonce: reklamNonce)
        Task { @MainActor in
            do {
                let yanit: [String: Any] = try await FirebaseCagri.cagir(ServerRewards.shared.FUNCTION_OPEN_CHEST, govde)
                guard let sonuc = ServerRewards.shared.parseChestOutcome(data: yanit, startRarity: baslangicNadirligi) else {
                    tamamla(.failure(SahteSandikHatasi(mesaj: ServerRewards.shared.ERROR_OPEN_CHEST_EMPTY)))
                    return
                }
                FirebaseVeri.yaz("openChest sonuç: başlangıç \(baslangicNadirligi), son \(sonuc.finalRarity), ödül \(sonuc.rewardType) \(sonuc.rewardAmount)")
                tamamla(.success(FirebaseSandikServisi.cevir(sonuc)))
            } catch {
                tamamla(.failure(error))
            }
        }
    }

    func kupaYoluSandiginiAc(
        kupaAlani: String,
        esik: Int,
        tamamla: @escaping (Result<SandikSunucuSonucu, Error>) -> Void
    ) {
        let govde: [String: Any] = ServerRewards.shared.claimCupPathChestPayload(cupField: kupaAlani, milestone: Int32(esik))
        Task { @MainActor in
            do {
                let yanit: [String: Any] = try await FirebaseCagri.cagir(ServerRewards.shared.FUNCTION_CLAIM_CUP_PATH_CHEST, govde)
                guard let sonuc = ServerRewards.shared.parseCupPathChestOutcome(data: yanit) else {
                    tamamla(.failure(SahteSandikHatasi(mesaj: ServerRewards.shared.ERROR_CLAIM_CUP_PATH_CHEST_EMPTY)))
                    return
                }
                tamamla(.success(FirebaseSandikServisi.cevir(sonuc)))
                // Defteri sunucu yazdı (cupPathRewards/progress); bellekteki kopya tazelenir.
                await FirebaseOrtam.ortak.kupaYoluDefteriniTazele()
            } catch {
                tamamla(.failure(error))
            }
        }
    }

    private static func cevir(_ sonuc: ServerRewards.ChestOutcome) -> SandikSunucuSonucu {
        return SandikSunucuSonucu(
            nadirlikYolu: sonuc.rarityPath,
            sonNadirlik: sonuc.finalRarity,
            odulTuru: sonuc.rewardType,
            odulMiktari: Int(sonuc.rewardAmount)
        )
    }
}

// MARK: - Görevler (users/{uid}/missionProgress/state)

/// Ortak koddaki `MissionCloudGateway`'in gerçek uygulaması (Android MissionsProgressStore.stateDoc).
///
/// `fetchStateBlocking`: Swift Firestore'da engelleyen okuma yok ve ortak koda istisna fırlatılamaz; nil "belge
/// yok" demektir ve ortak kod o durumda yerel (boş) durumu BULUTA YAZAR. Bu yüzden ağ geçidi yalnızca belge girişte
/// bir kez başarıyla okunduktan sonra kurulur ve bu çağrı o okumanın (ve dinleyicinin son değerinin) kopyasını
/// döndürür. Okuma başarısızsa ağ geçidi hiç kurulmaz: görev yazımı yapılmaz.
final class FirebaseGorevBulutu: NSObject, MissionCloudGateway {
    private let uid: String
    private var sonBelge: [String: Any]?

    init(uid: String, ilkBelge: [String: Any]?) {
        self.uid = uid
        self.sonBelge = ilkBelge
        super.init()
    }

    private func ref(_ kimlik: String) -> DocumentReference {
        return Firestore.firestore().document(MissionsProgressStore.companion.stateDocPath(uid: kimlik))
    }

    func currentUid() -> String? {
        return Auth.auth().currentUser?.uid == uid ? uid : nil
    }

    func fetchState(uid: String, onSuccess: @escaping ([String: Any]?) -> Void, onFailure: @escaping () -> Void) {
        ref(uid).getDocument { [weak self] anlik, hata in
            if hata != nil {
                onFailure()
                return
            }
            let veri: [String: Any]? = (anlik?.exists ?? false) ? FirebaseVeri.duzlestir(anlik?.data() ?? [:]) : nil
            self?.sonBelge = veri
            onSuccess(veri)
        }
    }

    func fetchStateBlocking(uid: String) -> [String: Any]? {
        return sonBelge
    }

    /// Android `stateDoc(uid).set(payload)` — tüm belge (merge değil).
    func setState(uid: String, payload: [String: Any]) {
        let veri: [String: Any] = FirebaseVeri.yazimIcin(payload, zamanAlanlari: [])
        sonBelge = veri
        let hedef: DocumentReference = ref(uid)
        let kalip: String = FirebaseVeri.yolKalibi(hedef.path)
        let baslangic: Date = Date()
        hedef.setData(veri) { hata in
            if let hata = hata {
                FirebaseVeri.yaz("missionProgress yazım HATA \(kalip) \(FirebaseVeri.hataKodu(hata, ayrinti: true))")
            } else {
                FirebaseVeri.yaz("missionProgress yazıldı \(kalip) (set) \(veri.count) alan \(FirebaseVeri.ms(baslangic)) ms")
            }
        }
    }

    /// Önbellekten gelen "belge yok" görüntüsü yok sayılır: ortak kod onu boş durumu buluta yazma nedeni sayardı.
    func listenState(uid: String, onSnapshot: @escaping ([String: Any]?) -> Void) -> () -> Void {
        let kayit: ListenerRegistration = ref(uid).addSnapshotListener { [weak self] anlik, hata in
            if hata != nil { return }
            guard let anlik = anlik else { return }
            if !anlik.exists && anlik.metadata.isFromCache { return }
            let veri: [String: Any]? = anlik.exists ? FirebaseVeri.duzlestir(anlik.data() ?? [:]) : nil
            self?.sonBelge = veri
            onSnapshot(veri)
        }
        return {
            kayit.remove()
        }
    }
}

/// Görevler ekranının Firebase kaynağı ve ders sonu görev sayaçları (Android MissionsProgressStore; kurallar ortak
/// koddaki aynı sınıfta). Giriş sonrası `hazirla` belgeyi okuyana dek ekran boş sayaçlı bellek deposunu gösterir ve
/// hiçbir sayaç yazılmaz.
final class FirebaseGorevlerVeriKaynagi: GorevlerVeriKaynagi {
    private var depo: MissionsProgressStore? = nil
    private var bulut: FirebaseGorevBulutu? = nil
    private var bagliUid: String? = nil
    /// Hazır değilken ekranın okuduğu boş depo (hiçbir yere yazmaz).
    private let bosDepo: MissionsProgressStore = GorevGunlukSoruKopruleriKt.bellekIciGorevDeposuKur(
        elapsedRealtimeMs: { KotlinLong(longLong: GorevlerSaat.acilistanBeriMs()) },
        ornekSayaclar: [:]
    )

    var hazir: Bool {
        return depo != nil
    }

    /// Girişte bir kez: belge okunur; başarılıysa ortak kodun deposu bu belgeyle kurulur ve buluttan doldurulur
    /// (belge yoksa ortak kod ilk durumu yazar — Android'de de görev ekranı/ders sonu ilk okumada aynısını yapar).
    @MainActor
    func hazirla(uid: String) async {
        if bagliUid == uid && depo != nil { return }
        birak()
        let ref: DocumentReference = Firestore.firestore().document(MissionsProgressStore.companion.stateDocPath(uid: uid))
        let baslangic: Date = Date()
        do {
            let anlik: DocumentSnapshot = try await ref.getDocument()
            guard Auth.auth().currentUser?.uid == uid else { return }
            if anlik.metadata.isFromCache {
                // Çevrimdışı önbellek "belge yok" diyebilir; ortak kod o durumda boş durumu yazardı.
                FirebaseVeri.yaz("missionProgress önbellekten geldi; görev yazımı kapalı")
                return
            }
            let belge: [String: Any]? = anlik.exists ? FirebaseVeri.duzlestir(anlik.data() ?? [:]) : nil
            FirebaseVeri.yaz("missionProgress okundu: \(belge == nil ? "yok" : FirebaseVeri.alanAdlari(belge)) \(FirebaseVeri.ms(baslangic)) ms")
            let yeniBulut = FirebaseGorevBulutu(uid: uid, ilkBelge: belge)
            var dosyalar: [String: InMemoryKeyValueStore] = [:]
            let yeniDepo: MissionsProgressStore = GorevGunlukSoruKopruleriKt.gorevDeposuKur(
                prefsProvider: { (ad: String) -> OyunKeyValueStore in
                    if let mevcut = dosyalar[ad] {
                        return mevcut
                    }
                    let yeni = InMemoryKeyValueStore()
                    dosyalar[ad] = yeni
                    return yeni
                },
                cloud: yeniBulut,
                elapsedRealtimeMs: { KotlinLong(longLong: GorevlerSaat.acilistanBeriMs()) }
            )
            bulut = yeniBulut
            depo = yeniDepo
            bagliUid = uid
            // Buluttan doldurma (Android getSnapshot → hydrateFromServerIfNeededBlocking) + canlı dinleyici.
            _ = yeniDepo.getSnapshot(applyCloudHydrate: true)
        } catch {
            FirebaseVeri.yaz("missionProgress okuma HATA \(FirebaseVeri.hataKodu(error, ayrinti: true)); görev yazımı kapalı")
        }
    }

    /// Çıkış: depo bırakılır (ortak kodun dinleyicisi uid değişince kendini kaldırır).
    func birak() {
        depo = nil
        bulut = nil
        bagliUid = nil
    }

    /// Ders sonu sayaçları; depo hazır değilse yazılmaz (günlüğe not düşer).
    func kaydet(_ ad: String, _ islem: (MissionsProgressStore) -> Void) {
        guard let gercek = depo else {
            FirebaseVeri.yaz("missionProgress \(ad) atlandı: görev belgesi henüz okunmadı")
            return
        }
        islem(gercek)
        FirebaseVeri.yaz("missionProgress sayaç: \(ad)")
    }

    func durumuOku() -> GorevlerDurumu {
        let ham = GorevGunlukSoruKopruleriKt.gorevEkraniDurumu(store: depo ?? bosDepo)
        return GorevlerCeviri.durum(ham)
    }

    func odulAlindiIsaretle(_ satir: GorevlerSatiri) {
        guard let gercek = depo else { return }
        gercek.markMissionRewardClaimed(window: satir.pencere, missionId: satir.gorevKimligi)
    }
}

// MARK: - Özelleştirme sahiplikleri

/// `OzellestirmeSahiplikServisi`'nin gerçek uygulaması (Android BeadPurchaseFirestore.kt, FramePurchaseFirestore.kt,
/// AbacusCustomizationFirestore.saveCustomization). Belge biçimi ortak koddan; `purchasedAt` / `updatedAt` Android
/// gibi `Timestamp` (Timestamp.now()). Bütün yazımlar `merge`. Altın/anahtar düşümü ayrıca `updateUserWallet`
/// (FirebaseCuzdanYazici) ile, özelleştirme ekranının bugünkü akışıyla.
final class FirebaseSahiplikServisi: OzellestirmeSahiplikServisi {
    private let uid: String

    init(uid: String) {
        self.uid = uid
    }

    private var kullanici: DocumentReference {
        return Firestore.firestore().collection("users").document(uid)
    }

    func boncuklariYukle(tamam: @escaping ([String: OzellestirmeBoncukKaydi]) -> Void) {
        let koleksiyon: CollectionReference = kullanici.collection(BeadPurchaseFirestore.shared.COLLECTION_HAVE_BEAD)
        koleksiyon.getDocuments { anlik, hata in
            guard hata == nil, let anlik = anlik else {
                // Android loadOwnedBeads: hata → boş harita.
                tamam([:])
                return
            }
            var belgeler: [String: [String: Any]] = [:]
            for belge in anlik.documents {
                belgeler[belge.documentID] = FirebaseVeri.duzlestir(belge.data())
            }
            let okunan: [String: BeadData] = BeadPurchaseFirestore.shared.ownedBeadsFromDocuments(docs: belgeler)
            var sonuc: [String: OzellestirmeBoncukKaydi] = [:]
            for (kimlik, kayit) in okunan {
                sonuc[kimlik] = OzellestirmeBoncukKaydi(adet: Int(kayit.count), renkOzelligi: kayit.colorFeatureActive)
            }
            tamam(sonuc)
        }
    }

    func cerceveleriYukle(tamam: @escaping ([String: OzellestirmeCerceveKaydi]) -> Void) {
        let koleksiyon: CollectionReference = kullanici.collection(FramePurchaseFirestore.shared.COLLECTION_HAVE_FRAME)
        koleksiyon.getDocuments { anlik, hata in
            guard hata == nil, let anlik = anlik else {
                tamam([:])
                return
            }
            var belgeler: [String: [String: Any]] = [:]
            for belge in anlik.documents {
                belgeler[belge.documentID] = FirebaseVeri.duzlestir(belge.data())
            }
            let okunan: [String: FrameData] = FramePurchaseFirestore.shared.ownedFramesFromDocuments(docs: belgeler)
            var sonuc: [String: OzellestirmeCerceveKaydi] = [:]
            for (kimlik, kayit) in okunan {
                sonuc[kimlik] = OzellestirmeCerceveKaydi(sahip: kayit.owned, renkOzelligi: kayit.colorFeatureActive)
            }
            tamam(sonuc)
        }
    }

    /// Android setBeadCount: `{purchasedAt: Timestamp.now(), count}` merge.
    func boncukAdediniYaz(boncukKimligi: String, adet: Int, tamam: @escaping (Bool) -> Void) {
        var veri: [String: Any] = FirebaseVeri.yazimIcin(
            BeadPurchaseFirestore.shared.beadCountData(count: Int32(adet)),
            zamanAlanlari: []
        )
        veri[BeadPurchaseFirestore.shared.FIELD_PURCHASED_AT] = Timestamp(date: Date())
        let ref: DocumentReference = kullanici.collection(BeadPurchaseFirestore.shared.COLLECTION_HAVE_BEAD).document(boncukKimligi)
        yaz(ref, veri, tamam)
    }

    /// Android BeadPurchaseFirestore.setColorFeatureActive: `{colorFeatureActive: true}` merge.
    func boncukRenkOzelliginiAc(boncukKimligi: String, tamam: @escaping (Bool) -> Void) {
        let veri: [String: Any] = FirebaseVeri.yazimIcin(BeadPurchaseFirestore.shared.colorFeatureActiveData(), zamanAlanlari: [])
        let ref: DocumentReference = kullanici.collection(BeadPurchaseFirestore.shared.COLLECTION_HAVE_BEAD).document(boncukKimligi)
        yaz(ref, veri, tamam)
    }

    /// Android markFrameOwned: `{purchasedAt: Timestamp.now()}` merge.
    func cerceveyiSahiplen(cerceveKimligi: String, tamam: @escaping (Bool) -> Void) {
        let veri: [String: Any] = [FramePurchaseFirestore.shared.FIELD_PURCHASED_AT: Timestamp(date: Date())]
        let ref: DocumentReference = kullanici.collection(FramePurchaseFirestore.shared.COLLECTION_HAVE_FRAME).document(cerceveKimligi)
        yaz(ref, veri, tamam)
    }

    /// Android FramePurchaseFirestore.setColorFeatureActive: `{colorFeatureActive: true}` merge.
    func cerceveRenkOzelliginiAc(cerceveKimligi: String, tamam: @escaping (Bool) -> Void) {
        let veri: [String: Any] = FirebaseVeri.yazimIcin(FramePurchaseFirestore.shared.colorFeatureActiveData(), zamanAlanlari: [])
        let ref: DocumentReference = kullanici.collection(FramePurchaseFirestore.shared.COLLECTION_HAVE_FRAME).document(cerceveKimligi)
        yaz(ref, veri, tamam)
    }

    /// Android saveCustomization: ortak koddaki alanlar + `updatedAt: Timestamp.now()`, merge.
    func ozellestirmeyiKaydet(veri: [String: Any]) {
        var alanlar: [String: Any] = FirebaseVeri.yazimIcin(veri, zamanAlanlari: [])
        alanlar["updatedAt"] = Timestamp(date: Date())
        let ref: DocumentReference = kullanici.collection("abacusCustomization").document("state")
        yaz(ref, alanlar, { _ in })
    }

    private func yaz(_ ref: DocumentReference, _ veri: [String: Any], _ tamam: @escaping (Bool) -> Void) {
        let kalip: String = FirebaseVeri.yolKalibi(ref.path)
        let baslangic: Date = Date()
        ref.setData(veri, merge: true) { hata in
            if let hata = hata {
                FirebaseVeri.yaz("özelleştirme yazım HATA \(kalip) \(FirebaseVeri.hataKodu(hata, ayrinti: true))")
                tamam(false)
            } else {
                FirebaseVeri.yaz("özelleştirme yazıldı \(kalip) (merge) alanlar: \(FirebaseVeri.yazilanAlanlar(veri)) \(FirebaseVeri.ms(baslangic)) ms")
                tamam(true)
            }
        }
    }
}

// MARK: - Cüzdan, kupa, seri göndericileri

/// `updateUserWallet {keys, currency, reason, rollbackToken?}` (Android UserWalletFirestore.applyDelta:248-290,
/// functions/index.js:1966). Yanıttaki gerçek bakiye ortak kodla çözülür (walletFromUpdateResult) ve bellekteki
/// cüzdana yazılır; `users/{uid}` dinleyicisi de aynı değeri getirir.
enum FirebaseCuzdanYazici {
    static func degistir(
        altinFarki: Int,
        anahtarFarki: Int,
        gerekce: String,
        geriAlmaJetonu: String?,
        tamam: @escaping (MagazaCuzdanDegisimi?) -> Void
    ) {
        let cuzdan: MagazaSahteCuzdanServisi = SahteOrtam.ortak.cuzdan
        guard let govde = UserWalletFirestore.shared.applyDeltaPayload(
            keyDelta: Int32(anahtarFarki),
            currencyDelta: Int32(altinFarki),
            reason: gerekce,
            rollbackToken: geriAlmaJetonu
        ) else {
            // Android: iki fark da 0 ise hiçbir şey yapılmaz; ekran beklemesin diye mevcut bakiye döner.
            tamam(MagazaCuzdanDegisimi(cuzdan: cuzdan.cuzdan, geriAlmaJetonu: nil))
            return
        }
        Task { @MainActor in
            do {
                let yanit: [String: Any] = try await FirebaseCagri.cagir("updateUserWallet", govde)
                let sonuc: UserWallet = UserWalletFirestore.shared.walletFromUpdateResult(
                    prefs: FirebaseOrtam.ortak.cuzdanTercihleri,
                    resultData: yanit
                )
                var yeni: MagazaCuzdan = cuzdan.cuzdan
                yeni.altin = Int(sonuc.currency)
                yeni.anahtar = Int(sonuc.keys)
                cuzdan.hesabinCuzdaniniYukle(yeni)
                tamam(MagazaCuzdanDegisimi(cuzdan: yeni, geriAlmaJetonu: sonuc.rollbackToken))
            } catch {
                tamam(nil)
            }
        }
    }
}

/// `submitCupResult {cupField, won, difficultyLevel, isMultiplication, dayId}` (Android CupScoreService.submitResult,
/// functions/index.js:6559). Gövdeyi Kupa ekranı ortak koddan kurar (CupScoreService.buildSubmitPayload).
enum FirebaseKupaGonderici {
    static func gonder(_ govde: [String: Any], tamam: @escaping (KupaSunucuYaniti?) -> Void) {
        Task { @MainActor in
            do {
                let yanit: [String: Any] = try await FirebaseCagri.cagir(CupScoreService.shared.CF_SUBMIT_CUP_RESULT, govde)
                guard let sonuc = CupScoreService.shared.parseResult(resultData: yanit) else {
                    FirebaseVeri.yaz("submitCupResult yanıtında oldScore/newScore yok")
                    tamam(nil)
                    return
                }
                tamam(KupaSunucuYaniti(eskiSkor: Int(sonuc.oldScore), yeniSkor: Int(sonuc.newScore)))
            } catch {
                tamam(nil)
            }
        }
    }
}

/// `submitStreakDay` (Android StreakSyncService.syncPendingDays:132-240, functions/index.js:7032). Gövde ortak
/// koddan (StreakSync.buildSubmitRequest → payload); yanıt sözlüğü, hata olursa nil.
enum FirebaseSeriGonderici {
    static func gonder(_ govde: [String: Any], tamam: @escaping ([String: Any]?) -> Void) {
        let gunSayisi: Int = (govde["days"] as? [Any])?.count ?? 0
        FirebaseVeri.yaz("submitStreakDay gönderiliyor: \(gunSayisi) gün")
        Task { @MainActor in
            do {
                let yanit: [String: Any] = try await FirebaseCagri.cagir("submitStreakDay", govde)
                tamam(yanit)
            } catch {
                tamam(nil)
            }
        }
    }
}
