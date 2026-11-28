import FirebaseAuth
import FirebaseFirestore
import FirebaseFunctions
import Foundation
import Shared

// Firebase kipinin (`-ortam firebase`) okuyan servisleri, Aşama B (ios/docs/FIREBASE_BAGLANTI_PLANI.md, bölüm 7).
//
// Yaklaşım (plan 3.5 "Bellek modeli kalır, Firestore'dan yüklenir"): ekranlar bugünkü bellek modellerini
// (SahteOrtam'ın cüzdanı, kupa/rozet depoları, YonetimIlerlemeDeposu, SeriOrtak) okumaya devam eder; bu
// dosya o modelleri canlı belgelerle DOLDURUR. Bellek modellerindeki işlemler (mağaza, ders sonucu, sandık,
// seri ödülü…) yalnızca bellekte kalır, hiçbiri Firestore'a ya da Cloud Function'a gitmez (Aşama C).
//
// Okunanlar (Android karşılığı, app/src/main/java/com/example/app/):
//   users/{uid}                          L  cüzdan + plan + rol       UserWalletFirestore.listenToWallet:188-213
//   users/{uid}/lessonProgress/{p}/items R  ders ilerlemesi (p 1…9)  GlobalLessonData.readLessonItemsFromFirestore
//   users/{uid}/streak/state             R  seri                     StreakSyncService.refreshFromServer:67-123
//   users/{uid}/cupWayProgress/progress  R  kupa puanları            AbacusCupRepository.fetchCupScore:36-53 (ve diğer 5 kupa)
//   users/{uid}/cupPathRewards/progress  R  kupa yolu sandık defteri CupPathRewardRepository
//   users/{uid}/badgeProgress/state      R  rozet belgesi            BadgeProgressFirestore
//   getSeasonInfo (callable)                sunucu saati             SeasonClock.refreshFromServer:140-163
// Android'in okuma sırasında yaptığı yazımlar (belge yoksa varsayılan ders listesini kaydetme, eksik cüzdan
// alanlarını tamamlama, eski ders anahtarlarının göçü) bu aşamada YAPILMAZ.
//
// Canlıya yazılanlar YALNIZCA (FirebaseKullaniciKayitServisi üzerinden):
//   - DEBUG test hesabı girişinde `users/{uid}` yoksa: AuthRules.emailStudentUserData alanları (testHesabiylaGir).
//   - Tek cihaz kararı "claimAndAllow" ise: SessionDeviceRules.claimUpdate alanları (FirebaseKimlikServisi).
// Dinleyici çıkışta kaldırılır (hesaptanAyril).
final class FirebaseOrtam {
    static let ortak: FirebaseOrtam = FirebaseOrtam()

    let kayit: FirebaseKullaniciKayitServisi
    let kimlik: FirebaseKimlikServisi
    /// Kupa ekranlarının sezon saati (SahteOrtam firebase kipinde bunu kullanır).
    let sezonSaati: FirebaseSezonSaati

    private weak var yonetici: UygulamaYoneticisi? = nil
    private var cuzdanDinleyicisi: ListenerRegistration? = nil
    private var bagliUid: String? = nil
    /// Hesap her değiştiğinde artar; geç gelen yanıtlar eski hesaba uygulanmaz.
    private var nesil: Int = 0
    private var ilkCuzdanGeldi: Bool = false
    /// Cüzdanın görünür değeri için (öğretmen sınırsız kipi; UserWalletFirestore.rememberMode/visible).
    private let cuzdanTercihleri: InMemoryKeyValueStore = InMemoryKeyValueStore()

    private init() {
        let kayitServisi = FirebaseKullaniciKayitServisi()
        kayit = kayitServisi
        kimlik = FirebaseKimlikServisi(kayit: kayitServisi)
        sezonSaati = FirebaseSezonSaati()
    }

    // MARK: Bellek modeline yansıtma

    /// Gerçek oturumu ve `users/{uid}` belgesini sahte kimliğin bellek deposuna yazar: profil deposu,
    /// seri bağlantısı ve SahteOrtam.hesabaGec (rol, plan) belgeyi oradan okur. Firestore'a yazmaz.
    @MainActor
    static func belgeyiYansit(oturum: GirisOturumu, belge: [String: Any]) {
        SahteOrtam.ortak.kimlik.disOturumuYansit(oturum, belge: belge)
    }

    // MARK: Hesap bağlama / ayrılma

    /// Giriş tamamlandı (yönetici `girisYapildi`): cüzdan dinleyicisi ve okumalar başlar.
    @MainActor
    func hesabaBaglandi(uid: String, yonetici: UygulamaYoneticisi) {
        if bagliUid == uid && cuzdanDinleyicisi != nil {
            return
        }
        hesaptanAyril(oturumuKapat: false)
        self.yonetici = yonetici
        bagliUid = uid
        let bu: Int = nesil
        FirebaseVeri.yaz("hesap bağlandı uid=\(FirebaseVeri.kisaUid(uid)); okumalar başlıyor")
        cuzdaniDinle(uid: uid, nesil: bu)
        sezonSaati.sunucuSaatiniYenile(tamam: {})
        Task { @MainActor [weak self] in
            await self?.okumalariYap(uid: uid, nesil: bu)
        }
    }

    /// Çıkış: dinleyici kaldırılır, geç gelen yanıtlar yok sayılır; `oturumuKapat` ise Auth oturumu kapanır.
    @MainActor
    func hesaptanAyril(oturumuKapat: Bool) {
        cuzdanDinleyicisi?.remove()
        cuzdanDinleyicisi = nil
        if bagliUid != nil {
            FirebaseVeri.yaz("hesaptan ayrıldı; dinleyici kaldırıldı")
        }
        bagliUid = nil
        nesil += 1
        ilkCuzdanGeldi = false
        if oturumuKapat {
            kimlik.oturumuKapat()
        }
    }

    @MainActor
    private func gecerli(_ uid: String, _ yakalanan: Int) -> Bool {
        return bagliUid == uid && nesil == yakalanan
    }

    // MARK: Cüzdan (users/{uid} dinleyicisi)

    @MainActor
    private func cuzdaniDinle(uid: String, nesil yakalanan: Int) {
        let ref: DocumentReference = Firestore.firestore()
            .collection(AuthRules.shared.COLLECTION_USERS)
            .document(uid)
        let baslangic: Date = Date()
        cuzdanDinleyicisi = ref.addSnapshotListener { [weak self] anlik, hata in
            Task { @MainActor in
                guard let self = self, self.gecerli(uid, yakalanan) else { return }
                if let hata = hata {
                    FirebaseVeri.yaz("cüzdan dinleyici HATA \(FirebaseVeri.hataKodu(hata, ayrinti: true))")
                    return
                }
                // Android: hata, anlık görüntü yok ya da belge yoksa hiçbir şey yapılmaz.
                guard let anlik = anlik, anlik.exists, let ham = anlik.data() else { return }
                let veri: [String: Any] = FirebaseVeri.duzlestir(ham)
                if !self.ilkCuzdanGeldi {
                    self.ilkCuzdanGeldi = true
                    let ilgili: [String] = FirebaseOrtam.cuzdanAlanlari.filter { veri[$0] != nil }
                    FirebaseVeri.yaz("cüzdan dinleyici ilk değer geldi, alanlar: [\(ilgili.joined(separator: ", "))] \(FirebaseVeri.ms(baslangic)) ms")
                }
                self.cuzdaniUygula(uid: uid, veri: veri)
            }
        }
    }

    /// Cüzdanla ilgili alan adları (günlük için; değerler yazılmaz).
    private static let cuzdanAlanlari: [String] = [
        "currency", "keys", "questionCredits", "sobiCredits", "plan", "planExpiresAt", "giftProUntil",
        "role", "teacherApproved"
    ]

    /// Android listenToWallet gövdesi: keys/currency (görünür kip), questionCredits, sobiCredits,
    /// PlanStatus.effectivePlan(plan, planExpiresAt, giftProUntil). Sobi kredisi ve günlük ücretsiz hak
    /// Android'de `sobiChats/{uid}`'den (ServerSobi.balance) gelir; burada bellekteki değer korunur.
    @MainActor
    private func cuzdaniUygula(uid: String, veri: [String: Any]) {
        let cuzdanKurali = UserWalletFirestore.shared
        let auth = AuthRules.shared
        let rol: String? = veri[auth.FIELD_ROLE] as? String
        let onayliSayi: NSNumber? = veri[auth.FIELD_TEACHER_APPROVED] as? NSNumber
        let onayli: KotlinBoolean? = onayliSayi.map { KotlinBoolean(bool: $0.boolValue) }
        cuzdanKurali.rememberMode(prefs: cuzdanTercihleri, role: rol, teacherApproved: onayli)

        let anahtar: KotlinInt? = FirebaseVeri.tamSayi(veri[cuzdanKurali.FIELD_KEYS]).map { KotlinInt(int: Int32($0)) }
        let altin: KotlinInt? = FirebaseVeri.tamSayi(veri[cuzdanKurali.FIELD_CURRENCY]).map { KotlinInt(int: Int32($0)) }
        let soru: Int32 = Int32(FirebaseVeri.tamSayi(veri[cuzdanKurali.FIELD_QUESTION_CREDITS]) ?? 0)
        let sobi: Int32 = Int32(FirebaseVeri.tamSayi(veri[cuzdanKurali.FIELD_SOBI_CREDITS]) ?? 0)
        // Android PlanStatus.effectivePlan(doc): plan, planExpiresAt, giftProUntil (PlanStatus.kt:27-33).
        let bitis: KotlinLong? = FirebaseVeri.uzunSayi(veri["planExpiresAt"]).map { KotlinLong(longLong: $0) }
        let hediye: KotlinLong? = FirebaseVeri.uzunSayi(veri["giftProUntil"]).map { KotlinLong(longLong: $0) }
        let plan: String = PlanStatus.shared.effectivePlan(
            storedPlan: veri["plan"] as? String,
            planExpiresAt: bitis,
            giftProUntil: hediye,
            nowMs: GirisYerelDepo.simdiMs()
        )
        let cuzdan: UserWallet = cuzdanKurali.walletFromSnapshot(
            prefs: cuzdanTercihleri,
            docKeys: anahtar,
            docCurrency: altin,
            questionCredits: soru,
            sobiCredits: sobi,
            plan: plan
        )

        let ortam: SahteOrtam = SahteOrtam.ortak
        let onceki: MagazaCuzdan = ortam.cuzdan.cuzdan
        let yeni = MagazaCuzdan(
            altin: Int(cuzdan.currency),
            anahtar: Int(cuzdan.keys),
            soruKredisi: Int(cuzdan.questionCredits),
            sobiKredisi: onceki.sobiKredisi,
            sobiUcretsizSinir: onceki.sobiUcretsizSinir,
            plan: cuzdan.plan
        )
        ortam.cuzdan.hesabinCuzdaniniYukle(yeni)
        // Can kuralı rol ve plana bağlı (Android: EnergyManager.setUserRoleApproval / setUserPlan).
        ortam.enerji.rolUygula(rol: rol ?? "", ogretmenOnayli: onayliSayi?.boolValue ?? false)
        ortam.enerji.planiUygula(cuzdan.plan)
        // Belgenin son hâli profil/seri için bellek modeline (ad, userId, createdAt…).
        kimlik.belgeyiAyarla(uid: uid, belge: veri)
        yonetici?.oturumuYenile()
    }

    // MARK: Tek seferlik okumalar

    @MainActor
    private func okumalariYap(uid: String, nesil yakalanan: Int) async {
        let onayli: Bool = (kimlik.belge?[AuthRules.shared.FIELD_TEACHER_APPROVED] as? NSNumber)?.boolValue ?? false
        let partlar: [Int32: [LessonItem]]? = await ilerlemeyiOku(uid: uid)
        guard gecerli(uid, yakalanan) else { return }
        if let okunan = partlar {
            yonetici?.firebaseIlerlemesiniYukle(okunan)
        }
        await kupaVeRozetiOku(uid: uid, partlar: partlar ?? [:], onayliOgretmen: onayli, nesil: yakalanan)
        guard gecerli(uid, yakalanan) else { return }
        await seriyiOku(uid: uid, nesil: yakalanan)
        guard gecerli(uid, yakalanan) else { return }
        yonetici?.oturumuYenile()
        FirebaseVeri.yaz("okumalar bitti")
    }

    /// Kısım 1…9 (GlobalLessonData.createLessonItems) `items` alt koleksiyonları; belgeler şablonla birleşir
    /// (GlobalLessonData.lessonItemsFromFirestoreDocs), sandık görseli rekordan türetilir
    /// (stepCupIconKayittanTuret; README açık nokta 1). Hiç okunamazsa nil (bellek değişmez).
    @MainActor
    private func ilerlemeyiOku(uid: String) async -> [Int32: [LessonItem]]? {
        let veri = GlobalLessonData.shared
        let baslangic: Date = Date()
        var partlar: [Int32: [LessonItem]] = [:]
        var belgeSayisi: Int = 0
        var hataSayisi: Int = 0
        for kisim in 1...9 {
            let partId: Int32 = Int32(kisim)
            let yol: String = veri.itemsCollectionPath(uid: uid, partId: partId)
            do {
                let anlik: QuerySnapshot = try await Firestore.firestore().collection(yol).getDocuments()
                var belgeler: [String: Any] = [:]
                for belge in anlik.documents {
                    belgeler[belge.documentID] = FirebaseVeri.duzlestir(belge.data())
                }
                belgeSayisi += anlik.documents.count
                if let ogeler = veri.lessonItemsFromFirestoreDocs(partId: partId, docs: belgeler) {
                    partlar[partId] = ogeler.map { (oge: LessonItem) -> LessonItem in
                        veri.stepCupIconKayittanTuret(item: oge, globalPartId: partId)
                    }
                }
            } catch {
                hataSayisi += 1
                FirebaseVeri.yaz("ilerleme kısım \(kisim) HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            }
        }
        let kisimlar: [String] = partlar.keys.sorted().map { String($0) }
        FirebaseVeri.yaz("ilerleme okundu: \(belgeSayisi) belge, \(partlar.count) kısım [\(kisimlar.joined(separator: ", "))], \(hataSayisi) hata \(FirebaseVeri.ms(baslangic)) ms")
        if hataSayisi == 9 {
            return nil
        }
        return partlar
    }

    /// `cupWayProgress/progress`, `cupPathRewards/progress`, `badgeProgress/state`; kupa kartı kilitleri
    /// ilerlemeden (CupPathLogic.isCardActive). Belge yoksa Android varsayılanı: puan 200 (depo), defter boş,
    /// rozet belgesi yok. Okuma hatasında o depo değişmez.
    @MainActor
    private func kupaVeRozetiOku(uid: String, partlar: [Int32: [LessonItem]], onayliOgretmen: Bool, nesil yakalanan: Int) async {
        let kullanici: DocumentReference = Firestore.firestore()
            .collection(AuthRules.shared.COLLECTION_USERS)
            .document(uid)
        let kupa: FirebaseBelgeSonucu = await FirebaseOrtam.belgeOku(kullanici.collection("cupWayProgress").document("progress"), ad: "kupa puanı")
        let defter: FirebaseBelgeSonucu = await FirebaseOrtam.belgeOku(kullanici.collection("cupPathRewards").document("progress"), ad: "kupa yolu defteri")
        let rozet: FirebaseBelgeSonucu = await FirebaseOrtam.belgeOku(kullanici.collection("badgeProgress").document("state"), ad: "rozet")
        guard gecerli(uid, yakalanan) else { return }

        let ortam: SahteOrtam = SahteOrtam.ortak
        if let depo = ortam.kupaDeposu {
            if case .okundu(let belge) = kupa {
                var skorlar: [String: Int] = [:]
                for (alan, deger) in belge ?? [:] {
                    if let sayi = deger as? NSNumber {
                        skorlar[alan] = sayi.intValue
                    }
                }
                depo.skorlar = skorlar
            }
            if case .okundu(let belge) = defter {
                depo.defter = belge ?? [:]
            }
            depo.bitenPartlar = FirebaseOrtam.acikKupaKartlari(partlar: partlar, onayliOgretmen: onayliOgretmen)
            FirebaseVeri.yaz("kupa kartı kilitleri: \(depo.bitenPartlar.count) açık")
        }
        if let depo = ortam.rozetDeposu, case .okundu(let belge) = rozet {
            depo.dokuman = belge
        }
    }

    /// Kart N ↔ kısım N; kısmın son sandığı bitmişse açık (ortak kod CupPathLogic.isCardActive).
    @MainActor
    private static func acikKupaKartlari(partlar: [Int32: [LessonItem]], onayliOgretmen: Bool) -> Set<Int> {
        let veri = GlobalLessonData.shared
        var acik: Set<Int> = []
        for kisim in 1...9 {
            let partId: Int32 = Int32(kisim)
            let liste: [LessonItem] = partlar[partId] ?? veri.createLessonItems(partId: partId)
            let turler: [KotlinInt] = liste.map { (oge: LessonItem) -> KotlinInt in KotlinInt(int: oge.type) }
            let bitti: [KotlinBoolean] = liste.map { (oge: LessonItem) -> KotlinBoolean in KotlinBoolean(bool: oge.stepIsFinish) }
            if CupPathLogic.shared.isCardActive(lessonItemTypes: turler, stepIsFinish: bitti, isApprovedTeacher: onayliOgretmen) {
                acik.insert(kisim)
            }
        }
        return acik
    }

    /// `streak/state` (StreakSyncService.refreshFromServer): belge yoksa hiçbir şey yapılmaz.
    @MainActor
    private func seriyiOku(uid: String, nesil yakalanan: Int) async {
        let ref: DocumentReference = Firestore.firestore()
            .collection(AuthRules.shared.COLLECTION_USERS)
            .document(uid)
            .collection("streak")
            .document("state")
        let sonuc: FirebaseBelgeSonucu = await FirebaseOrtam.belgeOku(ref, ad: "seri")
        guard gecerli(uid, yakalanan), case .okundu(let belge) = sonuc, let veri = belge else { return }
        // Yerel seri önce bu hesaba bağlanır (bindToUser), sonra sunucu durumu benimsenir.
        yonetici?.seriHesabiniBagla()
        let durum: StreakServerState = StreakServerState.companion.fromDocument(doc: veri)
        StreakSync.shared.onDocumentRead(repo: SeriOrtak.servis.depo, doc: durum)
    }

    /// Tek belge okuma; günlüğe var/yok ve alan adları (değer yok).
    @MainActor
    private static func belgeOku(_ ref: DocumentReference, ad: String) async -> FirebaseBelgeSonucu {
        let baslangic: Date = Date()
        do {
            let anlik: DocumentSnapshot = try await ref.getDocument()
            guard anlik.exists, let ham = anlik.data() else {
                FirebaseVeri.yaz("\(ad) okundu: yok \(FirebaseVeri.ms(baslangic)) ms")
                return .okundu(nil)
            }
            let veri: [String: Any] = FirebaseVeri.duzlestir(ham)
            FirebaseVeri.yaz("\(ad) okundu: var, \(FirebaseVeri.alanAdlari(veri)) \(FirebaseVeri.ms(baslangic)) ms")
            return .okundu(veri)
        } catch {
            FirebaseVeri.yaz("\(ad) HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            return .hata
        }
    }

    // MARK: DEBUG test hesabı girişi

    #if DEBUG
    /// `-ortam firebase -testEposta … -testSifre …`: giriş ekranı atlanır. Sıra: şifreli giriş →
    /// `users/{uid}` (yoksa kurallara uygun oluşturma) → tek cihaz kararı (gerekirse bu cihaza alma).
    /// Başarılıysa true; yönetici sonra `girisYapildi` ile kabuğu açar. Şifre ve e-posta günlüğe yazılmaz.
    @MainActor
    func testHesabiylaGir(_ hesap: YonetimFirebaseDenemesi.TestHesabi) async -> Bool {
        FirebaseVeri.yaz("test hesabıyla otomatik giriş başladı")
        let uid: String
        do {
            uid = try await kimlik.sifreIleOturumAc(eposta: hesap.eposta, sifre: hesap.sifre)
        } catch {
            return false
        }
        do {
            let belge: [String: Any] = try await belgeyiHazirla(uid: uid)
            kimlik.belgeyiAyarla(uid: uid, belge: belge)
        } catch {
            FirebaseVeri.yaz("users belgesi HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            kimlik.oturumuKapat()
            return false
        }
        // GirisModeli.tekCihazDenetimi ile aynı karar (SessionDeviceRules.decide).
        let cihaz: String = GirisYerelDepo().cihazKimligi()
        let tekCihaz: GirisTekCihazVerisi
        do {
            tekCihaz = try await kimlik.tekCihazVerisi()
        } catch {
            kimlik.oturumuKapat()
            return false
        }
        let kutuluZaman: KotlinLong? = tekCihaz.sonGuncellemeMs.map { KotlinLong(longLong: $0) }
        let karar = SessionDeviceRules.shared.decide(
            isLoggedIn: true,
            userDocExists: tekCihaz.belgeVar,
            activeDeviceId: tekCihaz.aktifCihazKimligi,
            lastUpdatedMs: kutuluZaman,
            deviceId: cihaz,
            nowMs: GirisYerelDepo.simdiMs()
        )
        FirebaseVeri.yaz("tek cihaz kararı: \(karar.name)")
        if karar == SessionDeviceRules.Decision.allow {
            return true
        }
        if karar == SessionDeviceRules.Decision.claimAndAllow {
            await kimlik.oturumuBuCihazaAl(cihazKimligi: cihaz)
            return true
        }
        kimlik.oturumuKapat()
        return false
    }

    /// `users/{uid}` varsa okunur; yoksa Android registerStudent'ın istemci yazımıyla birebir oluşturulur
    /// (AuthManager.kt:835-848 → AuthRules.emailStudentUserData + UserWalletFirestore.registrationWalletFields;
    /// kurallar firestore.rules:156-176). Kullanıcı kimliği AuthManager.generateUniqueUserId gibi üretilir.
    @MainActor
    private func belgeyiHazirla(uid: String) async throws -> [String: Any] {
        let baslangic: Date = Date()
        if let mevcut = try await kayit.belgeOku(uid: uid) {
            FirebaseVeri.yaz("users belgesi var, \(FirebaseVeri.alanAdlari(mevcut)) \(FirebaseVeri.ms(baslangic)) ms")
            return mevcut
        }
        FirebaseVeri.yaz("users belgesi yok; kayıt alanlarıyla oluşturulacak")
        let kurallar = AuthRules.shared
        let kullanici: User? = Auth.auth().currentUser
        let kullaniciKimligi: String = await benzersizKullaniciKimligi()
        let eposta: String = kurallar.normalizeEmail(email: kullanici?.email ?? "")
        // Sunucunun kodla kayıttaki kuralı: ad boşsa userId (KullaniciKayitServisi.swift, 1. yol).
        let gorunenAd: String = (kullanici?.displayName ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let ad: String = gorunenAd.isEmpty ? kullaniciKimligi : gorunenAd
        let alanlar: [String: Any] = kurallar.emailStudentUserData(
            uid: uid,
            userId: kullaniciKimligi,
            email: eposta,
            name: ad,
            firstTutorialShown: false,
            nowMs: GirisYerelDepo.simdiMs(),
            walletFields: UserWalletFirestore.shared.registrationWalletFields()
        )
        try await kayit.belgeOlustur(uid: uid, alanlar: alanlar)
        FirebaseVeri.yaz("users belgesi oluşturuldu, \(FirebaseVeri.alanAdlari(alanlar)) \(FirebaseVeri.ms(baslangic)) ms")
        if let yeni = try? await kayit.belgeOku(uid: uid) {
            return yeni
        }
        return alanlar
    }

    /// Android generateUniqueUserId: en çok USER_ID_MAX_ATTEMPTS aday; sorgu hata verirse (öğrencide
    /// kurallar `userId ==` sorgusunu reddeder) zaman damgalı yedek.
    @MainActor
    private func benzersizKullaniciKimligi() async -> String {
        let azami: Int = Int(AuthRules.shared.USER_ID_MAX_ATTEMPTS)
        var deneme: Int = 0
        while deneme < azami {
            deneme += 1
            let aday: String = UserIdRules.shared.generateCandidate()
            do {
                let kullaniliyor: Bool = try await kayit.kullaniciKimligiKullaniliyorMu(aday)
                if !kullaniliyor {
                    FirebaseVeri.yaz("userId benzersiz (deneme \(deneme))")
                    return aday
                }
            } catch {
                FirebaseVeri.yaz("userId sorgusu HATA \(FirebaseVeri.hataKodu(error, ayrinti: false)); yedek kimlik")
                break
            }
        }
        return UserIdRules.shared.generateFallback(nowMs: GirisYerelDepo.simdiMs())
    }
    #endif
}

/// Tek belge okumasının sonucu: okundu (belge yoksa nil) ya da hata.
enum FirebaseBelgeSonucu {
    case okundu([String: Any]?)
    case hata
}

/// `KupaSezonSaatiKaynagi`'nın gerçek uygulaması (Android SeasonClock.refreshFromServer): `getSeasonInfo`
/// yanıtındaki `serverNowMs` ile ortak koddaki sapma güncellenir. Hata olursa sapma değişmez, `tamam` yine çağrılır.
final class FirebaseSezonSaati: KupaSezonSaatiKaynagi {
    func sunucuSaatiniYenile(tamam: @escaping () -> Void) {
        Task { @MainActor in
            let baslangic: Date = Date()
            do {
                let sonuc: HTTPSCallableResult = try await Functions.functions().httpsCallable("getSeasonInfo").call()
                let veri: [String: Any] = (sonuc.data as? [String: Any]) ?? [:]
                if let sunucu = FirebaseVeri.uzunSayi(veri["serverNowMs"]) {
                    let cihaz: Int64 = GirisYerelDepo.simdiMs()
                    _ = SeasonClock.shared.onServerTime(serverNowUtcMs: sunucu, deviceNowMs: cihaz)
                    let sezon: Int = FirebaseVeri.tamSayi(veri["season"]) ?? -1
                    FirebaseVeri.yaz("getSeasonInfo tamam season=\(sezon), anahtarlar: [\(veri.keys.sorted().joined(separator: ", "))] \(FirebaseVeri.ms(baslangic)) ms")
                } else {
                    FirebaseVeri.yaz("getSeasonInfo yanıtında serverNowMs yok")
                }
            } catch {
                FirebaseVeri.yaz("getSeasonInfo HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            }
            tamam()
        }
    }
}
