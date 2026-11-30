import Foundation
import Shared

// Ders ilerlemesinin BELLEKTEKİ durumu ve yönetimin ortak Kotlin koduna yaptığı BÜTÜN çağrılar.
// (Kotlin → Swift adlandırmasından doğabilecek bir derleme hatası tek dosyada aransın diye
// Yonetim/ klasörünün başka hiçbir dosyası `Shared` türlerinin üyelerini çağırmaz.)
//
// Firestore yok: ilerleme hiçbir yere yazılmaz, uygulama kapanınca sıfırlanır. Android'de aynı
// işleri sonuç ekranları ve ChestFragment yapar; kurallar ortak koddadır:
//   LessonResult.claim       → LessonResultLogic.onClaim
//   ChestResult.record       → ChestResultLogic.record            (ders paketi)
//   ChestResult.continue     → ChestResultLogic.shouldSkipChest / replayFinishedChest
//   ChestFragment            → ChestFragmentLogic.changeCupIcon + updateMapProgress
// Bu kurallar `GlobalLessonData`'nın bellek listesi üzerinde çalışır; liste her dersten önce
// `bellegeYukle` ile kurulur, her değişiklikten sonra `bellektenAl` ile buraya geri alınır.
// Harita bu listeyi `HaritaIlerlemeKaynagi` üzerinden okur.
//
// Firebase kipi (Aşama C): Firestore yazımlarının hepsi DIŞARIDA (Firebase/FirebaseYazim.swift). Bu sınıf yalnızca
// ortak kodun ürettiği kararları dinleyicilere verir; sahte kipte dinleyiciler nil, `GlobalLessonData.sink` nil
// olduğu için hiçbir şey yazılmaz (davranış değişmedi).
final class YonetimIlerlemeDeposu: HaritaIlerlemeKaynagi {
    /// Kısım → o kısmın güncel ders listesi. Hiç oynanmamış kısım burada yoktur (şablon kullanılır).
    private var partlar: [Int32: [LessonItem]] = [:]

    /// Firebase kipi: Firestore'da `items` koleksiyonu BOŞ okunan kısımlar. Böyle bir kısım ilk kez belleğe
    /// yüklenince varsayılan liste buluta yazılır (Android GlobalLessonData.initialize → NOT_FOUND →
    /// applyDefaultLessonItems(saveRemote = true) → saveToPreferences → sink.writeAllItems). Okuma hatası
    /// olan kısım buraya girmez (Android ERROR → saveRemote = false).
    var bulutBosPartlar: Set<Int32> = []

    /// Firebase kipi: ders/sandık ilerlemesi işlendi (Android ChestFragment: updateMapProgress sonucu ve
    /// changeCupIcon'un yıldız kazancı). Başarı oranı, kilometre taşı ve görev sayaçları buradan yazılır.
    var ilerlemeDinleyicisi: ((ChestFragmentLogic.MapProgressResult, Int32) -> Void)? = nil

    /// Firebase kipi: başarısız ders sonucu (Android LessonResultFalse.onViewCreated → recordFail).
    var basarisizlikDinleyicisi: ((LessonResultFalseLogic.FailRecord) -> Void)? = nil

    /// Firebase kipi (Aşama C2): bitmiş sandık tekrar oynandı (Android ChestResult continue, `shouldSkipChest` dalı).
    /// Parametreler: kısım, rekor kırıldı mı (ChestResult.record), ortak kodun tekrar sonucu (yıldız kazancı, karate).
    var tekrarSandikDinleyicisi: ((Int32, Bool, ChestResultLogic.ReplayResult) -> Void)? = nil

    /// Firebase kipi (Aşama C2): sandık dersinin bir geçen koşusu (Android LessonMilestones.recordChestRun).
    /// Parametreler: kısım, kalıcı kimlik, başarı yüzdesi, süre metni ("0:52").
    var sandikKosusuDinleyicisi: ((Int32, String, Float, String) -> Void)? = nil

    /// ChestResult.record() rekor kırma bayrağı, devam düğmesine kadar (Android shouldIncrementChestRecordBreakMission).
    private var bekleyenRekorKirma: Bool = false

    init() {}

    // MARK: HaritaIlerlemeKaynagi

    func bulutOgeleri(partId: Int32) -> [LessonItem]? {
        return partlar[partId]
    }

    /// Haritada anahtarla açılan ders (Android: LessonAdapter.unlockLessonWithKey →
    /// LessonManager.updateLessonItem(context, position, unlocked)). `sira`: listedeki konum.
    func dersiYaz(partId: Int32, sira: Int32, oge: LessonItem) {
        bellegeYukle(partId: partId)
        LessonManager.shared.updateLessonItem(position: sira, item: oge, season: sezon)
        bellektenAl()
    }

    // MARK: Bellek

    /// Android: GlobalLessonData.globalPartId.
    var aktifPart: Int32 {
        return GlobalLessonData.shared.globalPartId
    }

    /// Kısmın listesini ortak kodun belleğine koyar (Android: GlobalLessonData.initialize →
    /// loadFromFirestore başarı dalı). Sink bağlı olmadığı için hiçbir yere yazılmaz.
    func bellegeYukle(partId: Int32) {
        let veri = GlobalLessonData.shared
        let liste: [LessonItem] = partlar[partId] ?? veri.createLessonItems(partId: partId)
        partlar[partId] = liste
        veri.globalPartId = partId
        _ = veri.onLoadFromFirestore(partId: partId, items: liste, error: false)
        if bulutBosPartlar.contains(partId) {
            // Bir kez: bulutta bu kısım hiç yoktu, varsayılan (ya da misafirden taşınan) liste kaydedilir.
            bulutBosPartlar.remove(partId)
            veri.saveToPreferences(saveRemote: true)
        }
    }

    private func bellektenAl() {
        let veri = GlobalLessonData.shared
        partlar[veri.globalPartId] = veri.lessonItems
    }

    // MARK: Hesap değişimi

    /// Bu hesabın bellekteki ilerlemesi (hesap değişince saklanır; Yonetim/SahteOrtam.swift).
    var hesapPartlari: [Int32: [LessonItem]] {
        return partlar
    }

    /// Hesap değişti (giriş / çıkış / misafir): önbellek yeni hesabınkiyle değişir, ortak kodun bellek
    /// listesi boşaltılır. Android: ilerleme hesap başına ayrı dosyadadır (`PREFS_PREFIX + uid`, misafirde
    /// `guest`) ve girişte GlobalLessonData.initialize yeni uid'nin listesini okur; çıkışta önceki hesabın
    /// listesi bellekte kalmaz (clearCurrentUserLessonData'nın bellek kısmı).
    func hesabaGec(partlar yeni: [Int32: [LessonItem]]) {
        partlar = yeni
        bulutBosPartlar = []
        let veri = GlobalLessonData.shared
        _ = veri.clearCurrentUserLessonData(uid: nil)
        veri.globalPartId = 1
    }

    /// Android: LessonManager.getLessonItem(mapFragmentStepIndex).
    func dersOgesi(sira: Int32) -> LessonItem? {
        return LessonManager.shared.getLessonItem(position: sira)
    }

    /// Android: SeasonClock.currentSeason().
    private var sezon: Int32 {
        let simdiMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000.0)
        return SeasonClock.shared.currentSeason(nowUtcMs: simdiMs)
    }

    // MARK: Ders başlatma

    /// Android: LessonAdapter.continueWithLesson kararı — "TUTORIAL", "BLINDING_LESSON" ya da "ABACUS".
    func baslamaHedefi(_ oge: LessonItem) -> String {
        return LessonAdapterLogic.shared.continueWithLessonTarget(item: oge).name
    }

    /// Android: GlobalValues.mapFragmentStepIndex = item.mapFragmentIndex!! (yoksa liste sırası).
    func haritaSirasi(_ oge: LessonItem, listeSirasi: Int) -> Int32 {
        if let sira = oge.mapFragmentIndex {
            return sira.int32Value
        }
        return Int32(listeSirasi)
    }

    func ogreticiNumarasi(_ oge: LessonItem) -> Int {
        return Int(oge.tutorialNumber)
    }

    func korMu(_ oge: LessonItem) -> Bool {
        return oge.isBlinding?.boolValue == true
    }

    /// Android: LessonAdapterLogic.LESSON_ENERGY_COST.
    var dersEnerjiBedeli: Int {
        return Int(LessonAdapterLogic.shared.LESSON_ENERGY_COST)
    }

    /// Android: BlindingLessonFragment.onCreate'in LessonManager.getLessonItem(...) ile okuduğu alanlar.
    func korDersBaslangici(oge: LessonItem, partId: Int32, sira: Int32) -> KorDersBaslangici {
        var b = KorDersBaslangici(partId: Int(partId))
        b.dersIndeksi = Int(sira)
        b.dersTuru = Int(oge.type)
        b.kor = oge.isBlinding?.boolValue
        b.carpma = oge.isMultiplication?.boolValue
        b.korCarpma = oge.blindingMultiplication?.boolValue
        b.cikarma = oge.isExtraction?.boolValue
        b.yarisYogunlugu = oge.raceBusyLevel?.intValue
        if let sure = oge.timePeriod {
            b.sayiSuresiMs = Int(sure.int64Value)
        }
        b.kupaKazanc = oge.cupWinDelta?.intValue
        b.kupaKayip = oge.cupLossDelta?.intValue
        b.baslangicAdimi = oge.startStepNumber?.intValue
        b.bitisAdimi = oge.finishStepNumber?.intValue
        b.adimSayisi = Int(oge.stepCount)
        b.adimBitti = oge.stepIsFinish
        b.ipucu = oge.lessonHint
        b.enKotuKupaSuresi = oge.worstCupTime?.intValue
        b.rehberNo = oge.abacusGuideNumber?.intValue
        b.rehberIlkAdim = (oge.currentStep == 1)
        return b
    }

    // MARK: Sandık sonucu (ChestResult)

    /// Puan çubuğunun tavanı (3 yıldız eşiği) ve 2 yıldız eşiği; bellekteki listeden çözülür.
    func puanTavani(sira: Int32) -> Int {
        return Int(SonucEkraniKoprusu.shared.puanTavani(mapFragmentStepIndex: sira))
    }

    func ikiYildizEsigi(sira: Int32, puanTavani: Int) -> Int {
        let esik: Int32 = SonucEkraniKoprusu.shared.ikiYildizEsigi(
            mapFragmentStepIndex: sira, puanTavani: Int32(puanTavani)
        )
        return Int(esik)
    }

    /// Android: ChestResult.record() — ekran açılırken rekor alanları yerinde güncellenir.
    func sandikRekorunuIsle(sira: Int32, toplamPuan: Int) {
        guard let oge = dersOgesi(sira: sira) else { return }
        bekleyenRekorKirma = ChestResultLogic.shared.record(lessonItem: oge, toplamPuan: Int32(toplamPuan), season: sezon)
        bellektenAl()
    }

    /// Android ChestResult.record → LessonMilestones.recordChestRun (Part 1–3, 6) ve BlindingLessonFragment'ın geçiş dalı
    /// (Part 4–5): yalnızca sandık öğesinde ve dinleyici varsa (Firebase kipi). Kısım/eşik kuralı dinleyicide.
    func sandikKosusunuBildir(sira: Int32, basariOrani: Float, sure: String) {
        guard let dinleyici = sandikKosusuDinleyicisi, let oge = dersOgesi(sira: sira),
              oge.type == LessonItem.companion.TYPE_CHEST else { return }
        dinleyici(aktifPart, oge.stableId, basariOrani, sure)
    }

    /// Android: ChestResult "Devam et" — zaten bitmiş sandık tekrar oynandıysa ödül ekranı atlanır.
    func sandikTekrarOynandi(sira: Int32) -> Bool {
        guard let oge = dersOgesi(sira: sira) else { return false }
        return ChestResultLogic.shared.shouldSkipChest(lessonItem: oge)
    }

    /// Android: ChestResult.continueFragment'ın tekrar oynama dalı (rekor ve yıldız görseli).
    func tekrarSandiginiIsle(sira: Int32, toplamPuan: Int) {
        // Android ChestResult.continue (shouldSkipChest dalı) → LessonSuccessRateRepository.recordItemReplay.
        UygulamaOlcumu.dersTekrari(partId: aktifPart, sira: sira)
        let sonuc = ChestResultLogic.shared.replayFinishedChest(idx: sira, toplamPuan: Int32(toplamPuan), season: sezon)
        bellektenAl()
        let rekor: Bool = bekleyenRekorKirma
        bekleyenRekorKirma = false
        tekrarSandikDinleyicisi?(aktifPart, rekor, sonuc)
    }

    // MARK: Ders sonucu (LessonResult) ve ödül (ChestFragment)

    /// Android: LessonResult claim düğmesi. true → ders zaten bitmişti, ödül ekranı atlanır.
    /// Yan etki (Android ile aynı): öğenin `tutorialIsFinish` alanı true olur.
    func dersOduluAtlanir(sira: Int32) -> Bool {
        let karar = LessonResultLogic.shared.onClaim(lessonItem: dersOgesi(sira: sira))
        bellektenAl()
        if karar.recordItemReplay {
            // Android LessonResult claim (SKIP_TO_MAP, ders/sandık türü) → LessonSuccessRateRepository.recordItemReplay.
            UygulamaOlcumu.dersTekrari(partId: aktifPart, sira: sira)
        }
        return karar.branch.name == "SKIP_TO_MAP"
    }

    /// Android: ChestFragment — changeCupIcon + updateMapProgress (adım ilerler / ders biter /
    /// sıradaki dersin kilidi açılır). `puan`: derste ders puanı, sandıkta toplam puan.
    /// Dönüş: roket rozetinin günlük ders sayacı artmalı mı (Android: updateMapProgress'in dönüş değeri,
    /// `incrementRocketDailyLessons`); rozet adımı için YonetimPlanRozetAkisi.swift kullanır.
    @discardableResult
    func ilerlet(sira: Int32, puan: Int, basariOrani: Float) -> Bool {
        guard let oge = dersOgesi(sira: sira) else { return false }
        let simgeDegisimi = ChestFragmentLogic.shared.changeCupIcon(lessonItem: oge, globalPartId: aktifPart)
        let simge: String = simgeDegisimi.icon
        let sonuc = ChestFragmentLogic.shared.updateMapProgress(
            mapFragmentStepIndex: sira,
            recordScore: Int32(puan),
            lessonSuccessRate: basariOrani,
            icon: simge,
            season: sezon,
            // Android: ChestFragment.questionElapsedMs (sorunun süresi, ms). iOS'ta henüz taşınmıyor: nil (bilinmiyor).
            questionElapsedMs: nil
        )
        bellektenAl()
        ilerlemeDinleyicisi?(sonuc, simgeDegisimi.pendingChestStarGainAmount)
        return sonuc.incrementRocketDailyLessons
    }

    /// Android LessonResultFalse.onViewCreated: ders ya da sandık adımında başarısızlık kaydı
    /// (LessonResultFalseLogic.failRecordFor). Yalnızca dinleyici varsa (Firebase kipi) bir şey yapar.
    func basarisizligiKaydet(sira: Int32, basariOrani: Float) {
        guard let dinleyici = basarisizlikDinleyicisi else { return }
        let oran = KotlinFloat(float: basariOrani)
        let kayit = LessonResultFalseLogic.shared.failRecordFor(
            item: dersOgesi(sira: sira),
            mapFragmentStepIndex: sira,
            globalPartId: aktifPart,
            successRate: oran
        )
        if let bulunan = kayit {
            dinleyici(bulunan)
        }
    }

    // MARK: Hesapsız ilk açılış (ilk öğretici)

    /// Android: MainActivity.showFirstTutorial — kısım 1'in listesi, `GlobalLessonData.getLessonItem(1)`;
    /// renderFirstTutorial `mapFragmentIndex`'i harita sırası yapar. Liste boşsa nil.
    func ilkOgreticiOgesi() -> YonetimIlkOgretici? {
        bellegeYukle(partId: 1)
        guard let oge = dersOgesi(sira: 1) else { return nil }
        return YonetimIlkOgretici(
            baslik: oge.title,
            ogreticiNo: Int(oge.tutorialNumber),
            sira: haritaSirasi(oge, listeSirasi: 1)
        )
    }

    /// Android: ChestFragmentLogic.shouldRedirectToLoginForFirstTutorial
    /// (`GlobalValues.currentTutorialNumber == 1 && FirebaseAuth.currentUser == null`).
    func ilkOgreticidenGiriseGecilir(ilkOgretici: Bool, oturumAcik: Bool) -> Bool {
        let no: Int32 = ilkOgretici ? 1 : 0
        return ChestFragmentLogic.shared.shouldRedirectToLoginForFirstTutorial(
            currentTutorialNumber: no, isLoggedIn: oturumAcik
        )
    }

    /// Android `tutorial1_login_flow_pending = true`: girişten sonra kısım 1'in varsayılan listesi,
    /// 1. ders öğreticisi bitmiş ve 2. adımdan başlayacak biçimde kurulur
    /// (GlobalLessonData.buildDefaultLessonItemsForPart(partId = 1, tutorial1Pending = true)).
    func ilkOgreticiSonrasiListeyiKur() {
        let liste: [LessonItem] = GlobalLessonData.shared.buildDefaultLessonItemsForPart(
            partId: 1, tutorial1Pending: true
        )
        partlar[1] = liste
    }
}

/// İlk açılışta açılacak öğretici ve dersi.
struct YonetimIlkOgretici {
    let baslik: String
    let ogreticiNo: Int
    let sira: Int32
}
