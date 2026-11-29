import FirebaseAuth
import FirebaseFirestore
import FirebaseFunctions
import Foundation
import Shared

// Firebase kipinin (`-ortam firebase`) servisleri: okuyanlar Aşama B, yazanların bağlanması Aşama C
// (ios/docs/FIREBASE_BAGLANTI_PLANI.md, bölüm 7).
//
// Yaklaşım (plan 3.5 "Bellek modeli kalır, Firestore'dan yüklenir"): ekranlar bugünkü bellek modellerini
// (SahteOrtam'ın cüzdanı, kupa/rozet depoları, YonetimIlerlemeDeposu, SeriOrtak) okumaya devam eder; bu
// dosya o modelleri canlı belgelerle DOLDURUR ve Aşama C'de yazan gerçek çağrıları o modellere takar
// (`yazanlariBagla`; ayrıntı Firebase/FirebaseYazim.swift ve Firebase/FirebaseOyunServisleri.swift).
//
// Aşama C'de canlıya yazanlar (Android karşılığı):
//   can               spendEnergy                                   EnergyManager.requestSpendOnServer
//   ders ilerlemesi   users/{uid}/lessonProgress/{p}/items/{id}     GlobalLessonData.updateLessonItem / saveToPreferences
//   başarı durumu     users/{uid}/lessonSuccessRateState/{…}        LessonSuccessRateRepository.recordPass / recordFail
//   kilometre taşı    users/{uid}/lessonMilestones/{p}_{id}         LessonMilestones.recordFinish
//   görevler          users/{uid}/missionProgress/state             MissionsProgressStore
//   sandık            openChest, claimCupPathChest                  ServerRewards
//   seri              submitStreakDay                               StreakSyncService.syncPendingDays
//   kupa              submitCupResult                               CupScoreService.submitResult
//   cüzdan            updateUserWallet                              UserWalletFirestore.applyDelta
//   özelleştirme      users/{uid}/haveBead, haveFrame, abacusCustomization/state
//   lider tablosu     submitLeaderboardScore — AÇIK; DEBUG test açılışlarında kapalı (FirebaseAyar.liderTablosuGonder)
//   kullanım süresi   users/{uid}.totalTimeSpent + dailyTimeSpent      TimeTracker (Firebase/FirebaseSureSayaci.swift;
//                                                                     hesaba bağlı değil, kabuk + ön planda sayar)
// Aşama C2 (Firebase/FirebaseC2Servisleri.swift, FirebaseProfilDeposu.swift): badgeProgress sayaçları ve kupa rozeti,
//   cupHistory ve lider tablosu OKUMA, günlük soru (dailyQuestion/current + successRate), buyEnergyWithKeys,
//   buyStreakFreeze, claimStreakReward, öğrenme süresi görevi, tekrar oynanan sandık, lessonMilestones.chest,
//   günlük soru / Sobi testi sandığı (openChest), profil (users/publicProfiles, avatar, takip, arama, ad, hesap silme).
// Aşama D (Sobi; Firebase/FirebaseSobiServisleri.swift): sobiChat, sobiSessions, sobiBalance, sobiFeedback,
//   recordSobiLevels, startSobiExtraTest, recordRuleTally, startSobiExample (ServerSobi, SobiDailyTest, SobiRuleStats).
//
// Okunanlar (Android karşılığı, app/src/main/java/com/example/app/):
//   users/{uid}                          L  cüzdan + plan + rol       UserWalletFirestore.listenToWallet:188-213
//   users/{uid}/lessonProgress/{p}/items R  ders ilerlemesi (p 1…9)  GlobalLessonData.readLessonItemsFromFirestore
//   users/{uid}/streak/state             R  seri                     StreakSyncService.refreshFromServer:67-123
//   users/{uid}/cupWayProgress/progress  R  kupa puanları            AbacusCupRepository.fetchCupScore:36-53 (ve diğer 5 kupa)
//   users/{uid}/cupPathRewards/progress  R  kupa yolu sandık defteri CupPathRewardRepository
//   users/{uid}/badgeProgress/state      R  rozet belgesi            BadgeProgressFirestore
//   getSeasonInfo (callable)                sunucu saati             SeasonClock.refreshFromServer:140-163
// Android'in okuma sırasında yaptığı yazımlardan yalnızca "kısmın ders listesi bulutta yoksa varsayılanı kaydet"
// Aşama C'de eklendi (YonetimIlerlemeDeposu.bulutBosPartlar). Eksik cüzdan alanlarını tamamlama ve eski ders
// anahtarlarının göçü YAPILMAZ.
//
// Aşama B'den kalan yazımlar (FirebaseKullaniciKayitServisi üzerinden):
//   - DEBUG test hesabı girişinde `users/{uid}` yoksa: AuthRules.emailStudentUserData alanları (testHesabiylaGir).
//   - Tek cihaz kararı "claimAndAllow" ise: SessionDeviceRules.claimUpdate alanları (FirebaseKimlikServisi).
// Aşama F: tek cihaz yoklaması (60 sn) ve başka cihaz dinleyicisi hesap bağlıyken çalışır (Firebase/FirebaseTekCihaz.swift;
//   Android SessionDeviceManager.startSessionHeartbeat); arka planda durur ve alan bu cihazdaysa bırakılır, öne dönünce
//   tek cihaz kararı yeniden verilir (`sahneDegisti`). Giriş/kayıt yolları FirebaseKimlikServisi'nde.
// Dinleyiciler çıkışta kaldırılır (hesaptanAyril).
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
    /// Can (`energy_full_time`) bu hesap için belgeden okundu mu.
    private var canOkundu: Bool = false
    /// Cüzdanın görünür değeri için (öğretmen sınırsız kipi; UserWalletFirestore.rememberMode/visible).
    /// `updateUserWallet` yanıtı da aynı tercihlerle çözülür (FirebaseCuzdanYazici).
    let cuzdanTercihleri: InMemoryKeyValueStore = InMemoryKeyValueStore()

    // Aşama C: yazan servisler.
    /// Sandık ekranının sunucusu (SahteOrtam.sandikServisi seçer).
    let sandik: FirebaseSandikServisi = FirebaseSandikServisi()
    /// Görevler ekranının kaynağı ve ders sonu görev sayaçları.
    let gorevler: FirebaseGorevlerVeriKaynagi = FirebaseGorevlerVeriKaynagi()
    /// `GlobalLessonData.sink` (lessonProgress yazımları).
    let ilerlemeYazici: FirebaseIlerlemeYazici = FirebaseIlerlemeYazici()
    // Aşama D: Sobi (Firebase/FirebaseSobiServisleri.swift).
    /// Sobi sekmesi, Sobi analiz penceresi ve öğreticinin Sobi'si (SahteOrtam.sobiSohbetServisi seçer).
    let sobiSohbet: FirebaseSobiSohbetServisi = FirebaseSobiSohbetServisi()
    /// Aşama C2: günlük soru havuzunun ders listeleri buradan (bağlı hesabın bellekteki ilerlemesi; çıkışta nil).
    weak var ilerlemeDeposu: YonetimIlerlemeDeposu? = nil
    /// Okumalar bitti mi ve ders ilerlemesi okunabildi mi (DEBUG senaryosu bekler).
    private(set) var okumalarBitti: Bool = false
    private(set) var ilerlemeOkundu: Bool = false
    /// Aşama F: tek cihaz yoklaması ve başka cihaz dinleyicisi.
    let tekCihaz: FirebaseTekCihazNobetcisi = FirebaseTekCihazNobetcisi()
    /// Uygulama arka planda mı (scenePhase .background; öne dönüşte tek cihaz kararı yeniden verilir).
    private var arkaPlanda: Bool = false

    private init() {
        let kayitServisi = FirebaseKullaniciKayitServisi()
        kayit = kayitServisi
        kimlik = FirebaseKimlikServisi(kayit: kayitServisi)
        sezonSaati = FirebaseSezonSaati()
    }

    /// Görevler ekranının veri kaynağı: Firebase kipinde gerçek, diğer kiplerde bugünkü sahte kaynak.
    static func gorevVeriKaynagi() -> GorevlerVeriKaynagi {
        if UygulamaOrtami.secili == .firebase {
            return FirebaseOrtam.ortak.gorevler
        }
        return SahteGorevlerVeriKaynagi.ortak
    }

    /// Görevler sekmesinin günlük soru deposu: Firebase kipinde gerçek (Aşama C2), diğer kiplerde bugünkü sahte depo.
    static func gunlukSoruDeposu() -> GunlukSoruDeposu {
        if UygulamaOrtami.secili == .firebase {
            return FirebaseGunlukSoruDeposu.ortak
        }
        return SahteGunlukSoruDeposu.ortak
    }

    // MARK: Yazan servislerin bağlanması (Aşama C)

    /// Giriş: gerçek çağrılar bellek modellerine takılır. Ders ilerlemesi yazıcısı kısımlar okunana dek hiçbir
    /// kısma yazmaz (`yazilabilirPartlar` boş).
    @MainActor
    private func yazanlariBagla(uid: String, yonetici: UygulamaYoneticisi) {
        let ortam: SahteOrtam = SahteOrtam.ortak
        ilerlemeYazici.yazilabilirPartlar = []
        GlobalLessonData.shared.sink = ilerlemeYazici
        ortam.enerji.firebasePlatformunuBagla(FirebaseEnerjiPlatformu(uid: uid, servis: ortam.enerji))
        ortam.cuzdan.gercekDegistirici = { altin, anahtar, gerekce, jeton, tamam in
            FirebaseCuzdanYazici.degistir(altinFarki: altin, anahtarFarki: anahtar, gerekce: gerekce, geriAlmaJetonu: jeton, tamam: tamam)
        }
        ortam.kupaDeposu?.gercekGonderici = { govde, tamam in
            FirebaseKupaGonderici.gonder(govde, tamam: tamam)
        }
        SeriOrtak.servis.gercekGonderici = { govde, tamam in
            FirebaseSeriGonderici.gonder(govde, tamam: tamam)
        }
        yonetici.ilerleme.ilerlemeDinleyicisi = { (sonuc: ChestFragmentLogic.MapProgressResult, yildiz: Int32) in
            FirebaseDersSonuKayitlari.ilerlemeIslendi(sonuc, yildizKazanci: yildiz)
        }
        yonetici.ilerleme.basarisizlikDinleyicisi = { (kayit: LessonResultFalseLogic.FailRecord) in
            FirebaseDersSonuKayitlari.basarisizlik(kayit)
        }
        // Aşama D: kural sayımı → recordRuleTally (Android SobiRuleStats.scheduleFlush); mağaza açılınca
        // sobiBalance (Android ShopFragment.refreshSobiCredits).
        SahteSobiAnalizKuralDeposu.ortak.gonderici = { depo in
            FirebaseKuralSayaci.ortak.zamanla(depo)
        }
        let sohbet: FirebaseSobiSohbetServisi = sobiSohbet
        ortam.cuzdan.sobiBakiyesiIstendi = {
            sohbet.bakiye(tamam: { _ in })
        }
        // Aşama C2 (Firebase/FirebaseC2Servisleri.swift): rozet sayaçları ve kupa rozeti, anahtarla can, seri ödülü ve
        // dondurma, öğrenme süresi görevi, tekrar oynanan sandık, sandık süresi (lessonMilestones.chest).
        ilerlemeDeposu = yonetici.ilerleme
        SahteRozetKazanimServisi.ortak.gercekArtirici = { girdi, tamam in
            FirebaseRozetYazici.sayaclariArtir(girdi, tamam: tamam)
        }
        SahteRozetKazanimServisi.ortak.gercekKupaEsitleyici = { mod, skor, tamam in
            FirebaseRozetYazici.kupaRozetiniEsitle(mod: mod, yeniSkor: skor, tamam: tamam)
        }
        ortam.enerji.gercekAnahtarlaCan = { tamam in
            FirebaseCanSatinAlma.anahtarlaCanAl(tamam: tamam)
        }
        SeriOrtak.servis.gercekCagirici = { ad, govde, tamam in
            FirebaseSeriCagrisi.cagir(ad, govde, tamam: tamam)
        }
        SeriOrtak.servis.ogrenmeSuresiDinleyicisi = { gecenMs in
            FirebaseDersSonuKayitlari.ogrenmeSuresi(gecenMs)
        }
        yonetici.ilerleme.tekrarSandikDinleyicisi = { [weak yonetici] kisim, rekor, sonuc in
            FirebaseDersSonuKayitlari.tekrarSandigi(partId: kisim, rekorKirildi: rekor, sonuc: sonuc, yonetici: yonetici)
        }
        yonetici.ilerleme.sandikKosusuDinleyicisi = { kisim, kimlik, oran, sure in
            FirebaseDersSonuKayitlari.sandikKosusu(partId: kisim, stableId: kimlik, basariOrani: oran, sure: sure)
        }
        FirebaseVeri.yaz("yazan servisler bağlandı (lider tablosu \(FirebaseAyar.liderTablosuGonder ? "AÇIK" : "kapalı"))")
    }

    /// Çıkış: gerçek çağrılar sökülür; bellek modelleri sahte davranışa döner (yeniden girişe kadar yazım yok).
    @MainActor
    private func yazanlariAyir() {
        let ortam: SahteOrtam = SahteOrtam.ortak
        GlobalLessonData.shared.sink = nil
        ilerlemeYazici.yazilabilirPartlar = []
        ortam.enerji.firebasePlatformunuBagla(nil)
        ortam.cuzdan.gercekDegistirici = nil
        ortam.kupaDeposu?.gercekGonderici = nil
        SeriOrtak.servis.gercekGonderici = nil
        yonetici?.ilerleme.ilerlemeDinleyicisi = nil
        yonetici?.ilerleme.basarisizlikDinleyicisi = nil
        SahteSobiAnalizKuralDeposu.ortak.gonderici = nil
        FirebaseKuralSayaci.ortak.birak()
        ortam.cuzdan.sobiBakiyesiIstendi = nil
        FirebaseSobiTestServisi.ortak.rolUygula(rol: nil, ogretmenOnayli: false)
        // Aşama C2.
        SahteRozetKazanimServisi.ortak.gercekArtirici = nil
        SahteRozetKazanimServisi.ortak.gercekKupaEsitleyici = nil
        ortam.enerji.gercekAnahtarlaCan = nil
        SeriOrtak.servis.gercekCagirici = nil
        SeriOrtak.servis.ogrenmeSuresiDinleyicisi = nil
        yonetici?.ilerleme.tekrarSandikDinleyicisi = nil
        yonetici?.ilerleme.sandikKosusuDinleyicisi = nil
        ilerlemeDeposu = nil
        gorevler.birak()
        okumalarBitti = false
        ilerlemeOkundu = false
    }

    /// Kupa yolu sandığından sonra defter (`cupPathRewards/progress`, yalnızca sunucu yazar) yeniden okunur.
    @MainActor
    func kupaYoluDefteriniTazele() async {
        guard let uid = bagliUid else { return }
        let ref: DocumentReference = Firestore.firestore()
            .collection(AuthRules.shared.COLLECTION_USERS)
            .document(uid)
            .collection("cupPathRewards")
            .document("progress")
        let sonuc: FirebaseBelgeSonucu = await FirebaseOrtam.belgeOku(ref, ad: "kupa yolu defteri")
        if case .okundu(let belge) = sonuc, bagliUid == uid {
            SahteOrtam.ortak.kupaDeposu?.defter = belge ?? [:]
        }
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
        yazanlariBagla(uid: uid, yonetici: yonetici)
        cuzdaniDinle(uid: uid, nesil: bu)
        // Aşama F: tek cihaz yoklaması + başka cihaz dinleyicisi (Android MainActivity.onResume → startSessionHeartbeat).
        arkaPlanda = false
        tekCihaz.baskaCihazdaAcildi = { [weak yonetici] in
            yonetici?.baskaCihazdaOturumAcildi()
        }
        tekCihaz.baslat(uid: uid)
        sezonSaati.sunucuSaatiniYenile(tamam: {})
        Task { @MainActor [weak self] in
            await self?.okumalariYap(uid: uid, nesil: bu)
        }
        #if DEBUG
        // `-testSenaryo sobiOku` okumaları beklemez (Firebase/FirebaseTestSenaryosu.swift).
        FirebaseTestSenaryosu.hesapBaglandi()
        #endif
    }

    /// Çıkış: dinleyici kaldırılır, geç gelen yanıtlar yok sayılır; `oturumuKapat` ise Auth oturumu kapanır.
    @MainActor
    func hesaptanAyril(oturumuKapat: Bool) {
        cuzdanDinleyicisi?.remove()
        cuzdanDinleyicisi = nil
        tekCihaz.hesaptanAyril()
        if bagliUid != nil {
            FirebaseVeri.yaz("hesaptan ayrıldı; dinleyici kaldırıldı")
        }
        yazanlariAyir()
        bagliUid = nil
        nesil += 1
        ilkCuzdanGeldi = false
        canOkundu = false
        if oturumuKapat {
            kimlik.oturumuKapat()
        }
    }

    @MainActor
    private func gecerli(_ uid: String, _ yakalanan: Int) -> Bool {
        return bagliUid == uid && nesil == yakalanan
    }

    // MARK: Ön plan / arka plan (Aşama F, tek cihaz)

    /// UygulamaKokGorunumu scenePhase: `.background` → true, `.active` → false (`.inactive` iletilmez).
    /// Android MainActivity: onPause → stopSessionHeartbeat, onStop → releaseActiveSessionIfOwned,
    /// onResume → requireLoggedInAndSingleDevice → startSessionHeartbeat.
    @MainActor
    func sahneDegisti(arkaPlanda yeni: Bool) {
        guard let uid = bagliUid else { return }
        if yeni {
            guard !arkaPlanda else { return }
            arkaPlanda = true
            tekCihaz.durdur()
            tekCihaz.birak()
            return
        }
        guard arkaPlanda else { return }
        arkaPlanda = false
        let bu: Int = nesil
        Task { @MainActor [weak self] in
            await self?.oneDonunceDenetle(uid: uid, nesil: bu)
        }
    }

    /// Öne dönüş: GirisModeli.tekCihazDenetimi ile aynı karar (SessionDeviceRules.decide). Başka cihaz canlıysa çıkış +
    /// mesaj, belge yoksa çıkış. Bilinçli fark: belge okunamazsa (ör. çevrimdışı) Android giriş ekranına döner; burada
    /// kabuk kalır ve yoklama yeniden başlar (dinleyici başka cihazı yine yakalar).
    @MainActor
    private func oneDonunceDenetle(uid: String, nesil yakalanan: Int) async {
        let cihaz: String = GirisYerelDepo().cihazKimligi()
        let veri: GirisTekCihazVerisi
        do {
            veri = try await kimlik.tekCihazVerisi()
        } catch {
            guard gecerli(uid, yakalanan), !arkaPlanda else { return }
            FirebaseVeri.yaz("öne dönüş: tek cihaz okunamadı; yoklama yeniden başlıyor")
            tekCihaz.baslat(uid: uid)
            return
        }
        guard gecerli(uid, yakalanan), !arkaPlanda else { return }
        let kutuluZaman: KotlinLong? = veri.sonGuncellemeMs.map { KotlinLong(longLong: $0) }
        let karar = SessionDeviceRules.shared.decide(
            isLoggedIn: kimlik.mevcutOturum != nil,
            userDocExists: veri.belgeVar,
            activeDeviceId: veri.aktifCihazKimligi,
            lastUpdatedMs: kutuluZaman,
            deviceId: cihaz,
            nowMs: GirisYerelDepo.simdiMs()
        )
        FirebaseVeri.yaz("öne dönüş tek cihaz kararı: \(karar.name)")
        if karar == SessionDeviceRules.Decision.allow || karar == SessionDeviceRules.Decision.claimAndAllow {
            // baslat hemen sahiplenir (claimAndAllow'un yazımı).
            tekCihaz.baslat(uid: uid)
        } else if karar == SessionDeviceRules.Decision.rejectOtherDevice {
            yonetici?.baskaCihazdaOturumAcildi()
        } else {
            yonetici?.cikisYapildi()
        }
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
    /// PlanStatus.effectivePlan(plan, planExpiresAt, giftProUntil). Aşama D: Sobi kredisi Android'in üst
    /// paneli gibi `users/{uid}.sobiCredits` gösterim kopyasından (MainActivity.applyWalletToUi:2396; asıl bakiye
    /// `sobiChats/{uid}.credits`, sunucu kopyayı eşitler), günlük ücretsiz hak sınırı plandan (SobiCuzdanKurallari;
    /// sobiBalance yanıtı ikisini de ayrıca yazar).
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
        let yeni = MagazaCuzdan(
            altin: Int(cuzdan.currency),
            anahtar: Int(cuzdan.keys),
            soruKredisi: Int(cuzdan.questionCredits),
            sobiKredisi: Int(cuzdan.sobiCredits),
            sobiUcretsizSinir: Int(SobiCuzdanKurallari.shared.freeLimitOf(plan: cuzdan.plan)),
            plan: cuzdan.plan
        )
        ortam.cuzdan.hesabinCuzdaniniYukle(yeni)
        // Sobi testinin rol kapısı (SobiAccess) ve onaylı öğretmen (ek test ücretsiz).
        FirebaseSobiTestServisi.ortak.rolUygula(rol: rol, ogretmenOnayli: onayliSayi?.boolValue ?? false)
        // Can kuralı rol ve plana bağlı (Android: EnergyManager.setUserRoleApproval / setUserPlan).
        ortam.enerji.rolUygula(rol: rol ?? "", ogretmenOnayli: onayliSayi?.boolValue ?? false)
        ortam.enerji.planiUygula(cuzdan.plan)
        if !canOkundu {
            // Android EnergyManager açılışta `users/{uid}` belgesini bir kez okur (syncFromFirestore); burada
            // dinleyicinin ilk değeri o okuma yerine geçer (aynı belge). Sonrasını `spendEnergy` yanıtları taşır.
            canOkundu = true
            FirebaseEnerjiPlatformu.belgeyiUygula(veri, servis: ortam.enerji)
        }
        // Belgenin son hâli profil/seri için bellek modeline (ad, userId, createdAt…).
        kimlik.belgeyiAyarla(uid: uid, belge: veri)
        yonetici?.oturumuYenile()
    }

    // MARK: Tek seferlik okumalar

    @MainActor
    private func okumalariYap(uid: String, nesil yakalanan: Int) async {
        let onayli: Bool = (kimlik.belge?[AuthRules.shared.FIELD_TEACHER_APPROVED] as? NSNumber)?.boolValue ?? false
        let okuma: FirebaseIlerlemeOkumasi = await ilerlemeyiOku(uid: uid)
        guard gecerli(uid, yakalanan) else { return }
        let hicOkunmadi: Bool = okuma.okunan.isEmpty && okuma.partlar.isEmpty
        let partlar: [Int32: [LessonItem]]? = hicOkunmadi ? nil : okuma.partlar
        if partlar != nil {
            // Önce yazıcıya izin (kısım 1'in varsayılan listesi yüklenirken yazılabilsin), sonra bellek.
            ilerlemeYazici.yazilabilirPartlar = okuma.okunan
            // Varsayılan listenin buluta yazılması yalnızca ders kısımları için (1…8; Android SEED_PART_IDS).
            let bos: Set<Int32> = okuma.bos.filter { (kisim: Int32) -> Bool in kisim >= 1 && kisim <= 8 }
            yonetici?.firebaseIlerlemesiniYukle(okuma.partlar, bosPartlar: bos)
            ilerlemeOkundu = okuma.okunan.contains(1)
        }
        await kupaVeRozetiOku(uid: uid, partlar: partlar ?? [:], onayliOgretmen: onayli, nesil: yakalanan)
        guard gecerli(uid, yakalanan) else { return }
        await seriyiOku(uid: uid, nesil: yakalanan)
        guard gecerli(uid, yakalanan) else { return }
        await gorevler.hazirla(uid: uid)
        guard gecerli(uid, yakalanan) else { return }
        okumalarBitti = true
        yonetici?.oturumuYenile()
        FirebaseVeri.yaz("okumalar bitti")
        #if DEBUG
        // `-testSenaryo ders1`: okumalardan sonra bir kez (Firebase/FirebaseTestSenaryosu.swift).
        if let bagli = yonetici {
            FirebaseTestSenaryosu.okumalarBitti(yonetici: bagli, ilerlemeOkundu: ilerlemeOkundu)
        }
        #endif
    }

    /// Kısım 1…9 (GlobalLessonData.createLessonItems) `items` alt koleksiyonları; belgeler şablonla birleşir
    /// (GlobalLessonData.lessonItemsFromFirestoreDocs), sandık görseli rekordan türetilir
    /// (stepCupIconKayittanTuret; README açık nokta 1). Hiçbir kısım okunamazsa `okunan` boş (bellek değişmez,
    /// ders ilerlemesi yazılmaz). Aşama C: başarıyla okunan ve boş okunan kısımlar ayrıca döner.
    @MainActor
    private func ilerlemeyiOku(uid: String) async -> FirebaseIlerlemeOkumasi {
        let veri = GlobalLessonData.shared
        let baslangic: Date = Date()
        var partlar: [Int32: [LessonItem]] = [:]
        var okunan: Set<Int32> = []
        var bos: Set<Int32> = []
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
                // Yalnızca sunucudan gelen okuma yazım izni verir: çevrimdışı önbellekten gelen (boş olabilecek)
                // liste canlı ilerlemenin üstüne yazılmasın.
                if anlik.metadata.isFromCache {
                    FirebaseVeri.yaz("ilerleme kısım \(kisim) önbellekten geldi; bu kısma yazım kapalı")
                } else {
                    okunan.insert(partId)
                    if anlik.documents.isEmpty {
                        bos.insert(partId)
                    }
                }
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
        FirebaseVeri.yaz("ilerleme okundu: \(belgeSayisi) belge, \(partlar.count) kısım [\(kisimlar.joined(separator: ", "))], \(bos.count) boş, \(hataSayisi) hata \(FirebaseVeri.ms(baslangic)) ms")
        return FirebaseIlerlemeOkumasi(partlar: partlar, okunan: okunan, bos: bos)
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
        // Android generateUniqueUserId (Aşama F'den beri kimlik servisinde; Google kaydı da kullanır).
        let kullaniciKimligi: String = await kimlik.benzersizKullaniciKimligi()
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
    #endif
}

/// Ders ilerlemesi okuması: dolu kısımların listeleri, hatasız okunan kısımlar, boş okunan kısımlar.
struct FirebaseIlerlemeOkumasi {
    let partlar: [Int32: [LessonItem]]
    let okunan: Set<Int32>
    let bos: Set<Int32>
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
