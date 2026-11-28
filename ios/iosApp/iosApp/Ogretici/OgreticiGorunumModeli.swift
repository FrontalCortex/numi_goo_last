import Combine
import Foundation
import SwiftUI

// Öğretici ekranının durumu. Kurallar ortak Kotlin kodundadır (OgreticiOynatici, OgreticiKoprusu
// üzerinden); burada yalnızca oynatıcının istediği işler (OgreticiIs) SIRAYLA yürütülür:
// metin (daktilo), ses, boncuk animasyonları, abaküs sıfırlama / sayı yazma, sonuç panelleri.
//
// Android karşılıkları: TutorialFragment.showStep (adımı göster), showTextWithTypewriter /
// handleTutorialTapToAdvance (daktilo), isAnyAnimationRunning (`mesgul`), resetAbacus (400 ms
// dokunma kilidi), showResultPanelForOptions / dismissIncorrectResultPanel (paneller),
// closeFragment (400 ms sola kayma), skipTutorialButton, devamButton; ölçüm (logTutorialStarted,
// logTutorialStepReachedIfFirstTime, recordTutorialStepAnswer, bindStuckSurvey), Sobi bağlantı
// noktaları (onSobiStepShown, openSobi; durum OgreticiSobiDurumu'nda) ve öğretici sonu anketi
// (devamButton → TutorialSurveyPolicy.takeEndSurveySlot → TutorialQuestionPanelFragment).

/// Açık sonuç paneli.
enum OgreticiSonucPaneli: Equatable {
    case dogru
    case yanlis
}

final class OgreticiGorunumModeli: ObservableObject {
    @Published private(set) var adim: OgreticiAdimVerisi = OgreticiAdimVerisi.bos
    @Published private(set) var sahne: OgreticiSahneVerisi = OgreticiSahneVerisi.bos
    /// Daktiloda görünen harf sayısı (Character).
    @Published private(set) var gorunenHarf: Int = 0
    @Published private(set) var sonuc: OgreticiSonucPaneli? = nil
    /// Kısa bildirim (Android Toast).
    @Published private(set) var uyari: String? = nil
    /// Çıkış kayması (Android closeFragment: 400 ms sola).
    @Published private(set) var kapaniyor: Bool = false
    /// Seçenek panelinde işaretli şıklar (seçenek paneli paketi kullanır).
    @Published var secilenSecenekler: Set<Int> = []
    /// Doğru panelindeki "Ne zorladı?" satırı (Android bindStuckSurvey).
    @Published private(set) var zorladi: OgreticiZorladiDurumu = .gizli
    /// Öğretici sonu anketi açık (Android TutorialQuestionPanelFragment).
    @Published private(set) var anketAcik: Bool = false
    /// Anket kayması (queue_screen_in): anket önce ekranın sağında eklenir, bir sonraki turda bu bayrakla
    /// 400 ms'de yerine kayar (öğretici de sola). `.transition` kullanılmaz; bkz. OgreticiEkrani.
    @Published private(set) var anketKaydi: Bool = false
    /// Anket kaymayı bitirdi (400 ms sonra). Anketin kaydırma görünümü (UIScrollView) bu bayrakla yeniden
    /// kurulur. Olası neden: ekran dışında eklenen ScrollView'un içi kayma bitince çizilmiyor (23. ve 25.
    /// derleme: ogretici-anket yalnızca zemin rengi; bkz. OgreticiAnketEkrani).
    @Published private(set) var anketYerinde: Bool = false

    let abakus = AbakusDenetleyici()
    let baslangic: OgreticiBaslangici
    /// false: öğreticinin içeriği taşınmamış; ekran yer tutucuyu gösterir.
    let icerikVar: Bool
    /// "Sobi'ye sor" düğmeleri ve dürtmeleri.
    let sobi: OgreticiSobiDurumu
    /// Anket metnini sunucuya yazan servis.
    let anketServisi: OgreticiAnketServisi
    /// Anketin ölçümü (anket açılınca kurulur).
    private(set) var anketOlcumu: OgreticiAnketOlcumu? = nil
    /// Galeride anket bu seçimle açılır.
    private(set) var anketBaslangicSecimi: OgreticiAnketSecimi? = nil

    private let kopru: OgreticiKoprusu?
    private let ses: OgreticiSesCalici
    private let bittiBildir: (OgreticiSonucu) -> Void
    private let kapatBildir: () -> Void
    private let olcumServisi: OgreticiOlcumServisi
    private let olcumcu: OgreticiOlcumcu?
    private let galeriKipi: Bool
    /// "Kontrol Et"e basılınca verilen cevap; sonuç paneli açılınca ölçüme yazılır.
    private var bekleyenCevap: String? = nil
    /// Bekleyen cevap abaküslü "Kontrol Et"ten mi geldi (Sobi'nin deneme sayacı yalnızca bunu sayar).
    private var bekleyenAbakusCevabi: Bool = false
    /// Son doğru cevabın deneme numarası ("ne zorladı?" olayına gider).
    private var zorladiDenemesi: Int = 0

    private var kuyruk: [OgreticiIs] = []
    /// Kuyruk bir işin bitmesini bekliyor (BEKLE ya da bekleyen SAYI_YAZ).
    private var kuyrukDurdu: Bool = false
    /// Boncuk animasyonları başlayınca kısa süre dokunma yutulur (Android currentAnimations.isAnimating).
    private var hareketKilidiBitisi: Date = Date.distantPast
    private var sayiYaziliyor: Bool = false
    /// Android resetAbacus: 400 ms boyunca dokunmalar yutulur.
    private var dokunmaKilidiBitisi: Date = Date.distantPast
    private var daktiloZamanlayici: Timer? = nil
    /// Geçerli adımın harf aralığı (sn) ve arka plana geçerken daktilonun durdurulduğu bilgisi.
    private var daktiloAraligi: Double = 0.05
    private var daktiloYasamDongusuyleDurdu: Bool = false
    private var uyariIsi: DispatchWorkItem? = nil
    private var basladi: Bool = false
    private var cikildi: Bool = false

    init(
        baslangic: OgreticiBaslangici,
        ses: OgreticiSesCalici,
        olcum: OgreticiOlcumServisi,
        anket: OgreticiAnketServisi,
        sobiAc: ((OgreticiSobiBaglami, @escaping () -> Void) -> Void)?,
        bitti: @escaping (OgreticiSonucu) -> Void,
        kapat: @escaping () -> Void
    ) {
        self.baslangic = baslangic
        self.ses = ses
        self.bittiBildir = bitti
        self.kapatBildir = kapat
        self.olcumServisi = olcum
        self.anketServisi = anket
        let galeri: Bool = EkranGalerisi.istenenAd != nil
        self.galeriKipi = galeri
        let kurulan: OgreticiKoprusu? = OgreticiKoprusu(
            numara: baslangic.ogreticiNo,
            ilkAcilis: baslangic.ilkAcilis,
            baslangicAdimi: baslangic.baslangicAdimi
        )
        self.kopru = kurulan
        self.icerikVar = kurulan != nil
        self.sobi = OgreticiSobiDurumu(kullanilabilir: baslangic.sobiAcik && kurulan != nil, ac: sobiAc, galeriKipi: galeri)
        if kurulan != nil {
            let ders: String? = baslangic.dersKimligi.isEmpty ? nil : baslangic.dersKimligi
            self.olcumcu = OgreticiOlcumcu(numara: baslangic.ogreticiNo, dersKimligi: ders, servis: olcum, kalici: !galeri)
        } else {
            self.olcumcu = nil
        }
        if let k = kurulan {
            adim = k.adimVerisi()
            sahne = k.sahne()
        }
        sobi.model = self
    }

    deinit {
        daktiloZamanlayici?.invalidate()
        uyariIsi?.cancel()
    }

    // MARK: Yaşam döngüsü

    /// Ekran göründü: ilk adım bir sonraki turda gösterilir (abaküs görünümü bağlansın diye).
    func gorundu() {
        if basladi {
            // Görünüm kaybolup yeniden göründü: `kayboldu` daktiloyu durdurmuştu, kaldığı harften sürer
            // (yoksa metin yarım/boş kalırdı; `basladi` ilk gösterimi bir daha çalıştırmaz).
            YonetimGunlugu.yaz("ogretici yeniden gorundu (harf \(gorunenHarf)/\(adim.metin.count))")
            let yarim: Bool = gorunenHarf < adim.metin.count
            if !cikildi && adim.daktilo && yarim && daktiloZamanlayici == nil && !daktiloYasamDongusuyleDurdu {
                daktiloZamanlayiciyiKur(aralik: daktiloAraligi)
            }
            return
        }
        basladi = true
        YonetimGunlugu.yaz("ogretici gorundu (no \(baslangic.ogreticiNo), ilk acilis \(baslangic.ilkAcilis))")
        // Android onCreate → logTutorialStarted (ilk adım gösterilmeden önce).
        olcumcu?.basladi()
        DispatchQueue.main.async { [weak self] in
            guard let self = self, let k = self.kopru else { return }
            self.calistir(k.basla())
            if let durum = self.baslangic.galeri {
                // Ortadan açılışta abaküs önce o adımın sayısına kurulur; durum adım gösterildikten sonra.
                DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in
                    self?.galeriDurumunuKur(durum)
                }
            }
        }
    }

    func kayboldu() {
        YonetimGunlugu.yaz("ogretici kayboldu (harf \(gorunenHarf)/\(adim.metin.count))")
        daktiloyuDurdur()
        ses.durdur()
    }

    // MARK: Durum

    /// Daktilo sürüyor mu (Android typewriterRunnable != null).
    var daktiloSuruyor: Bool {
        return gorunenHarf < adim.metin.count
    }

    /// Android isAnyAnimationRunning + writeAnswerNumber + resetAbacus kilidi.
    var mesgul: Bool {
        if kuyrukDurdu || sayiYaziliyor {
            return true
        }
        let simdi = Date()
        if simdi < dokunmaKilidiBitisi || simdi < hareketKilidiBitisi {
            return true
        }
        return abakus.ogreticiMesgul
    }

    // MARK: Kullanıcı olayları

    /// Ekrana ya da kilitli abaküse dokunuldu.
    func ekranaDokunuldu() {
        guard let k = kopru, !cikildi else { return }
        calistir(k.dokunuldu(mesgul: mesgul, daktiloSuruyor: daktiloSuruyor))
    }

    /// Geri düğmesi. Seçenek paneli açıkken Android'de çalışmaz (optionsInteractionLocked).
    func geriBasildi() {
        guard let k = kopru, !cikildi else { return }
        let secenekKilidi: Bool = adim.gecerliSecenekVar
        calistir(k.geri(mesgul: mesgul || secenekKilidi))
    }

    /// "Kontrol Et" (abaküslü soru).
    func kontrolEt() {
        guard let k = kopru, !cikildi, !sayiYaziliyor else { return }
        // Android showResultPanel: değer karşılaştırmadan önce okunur (ölçümdeki wrong_answer).
        let deger: Int = abakus.anlikDeger
        bekleyenCevap = String(deger)
        bekleyenAbakusCevabi = true
        calistir(k.kontrol(deger: deger))
    }

    /// Seçenek panelindeki "Kontrol Et".
    func secenekleriKontrolEt() {
        guard let k = kopru, !cikildi else { return }
        let secilenler: [Int] = Array(secilenSecenekler)
        if !secilenler.isEmpty {
            bekleyenCevap = OgreticiOlcumcu.secimMetni(secilenler: secilenler, secenekler: adim.secenekler)
            bekleyenAbakusCevabi = false
        }
        calistir(k.secenekKontrol(secilenler: secilenler))
    }

    /// Doğru panelindeki "Devam et".
    func dogruDevam() {
        guard let k = kopru, !cikildi else { return }
        calistir(k.dogruDevam())
    }

    /// Yanlış panelindeki "Tekrar Dene".
    func tekrarDene() {
        guard let k = kopru, !cikildi else { return }
        calistir(k.yanlisTamam())
    }

    /// "Eğitimi atla": doğrudan derse (Android tutorialSkipSetup). Seçenek paneli açıkken çalışmaz.
    func atla() {
        if cikildi || adim.gecerliSecenekVar { return }
        bitir(.atlandi)
    }

    /// Son adımdaki "Devam Et" (Android devametFragment → devamButton). Ünite başıysa ve bu öğreticide
    /// daha önce çıkmadıysa önce öğretici sonu anketi açılır (TutorialSurveyPolicy.takeEndSurveySlot);
    /// derse anket bitince geçilir.
    func derseGec() {
        if cikildi || anketAcik { return }
        let ders: String = baslangic.dersKimligi
        if !galeriKipi && OgreticiAnketOlcumu.yerAl(partId: baslangic.partId, dersKimligi: ders) {
            anketiAc(baslangicSecimi: nil)
            return
        }
        bitir(.derseGec)
    }

    /// Anket bitti (Devam / Atla): derse geçilir.
    func anketBitti() {
        bitir(.derseGec)
    }

    /// Doğru panelindeki "ne zorladı?" seçeneği (Android bindStuckSurvey: bir kez, sonra "Teşekkürler!").
    func zorladiSecildi(_ neden: OgreticiZorlanmaNedeni) {
        if zorladi != .soru { return }
        olcumcu?.zorlanmaNedeni(sira: adim.sira, deneme: zorladiDenemesi, neden: neden)
        zorladi = .tesekkur
    }

    /// Sobi ekranına giden bağlam (Android openSobi). `baslangic`: adımın başlangıç değeri (SobiStepTracker.base).
    func sobiBaglami(baslangic baslangicDegeri: Int?) -> OgreticiSobiBaglami {
        let deger: Int = abakus.anlikDeger
        let soru: Bool = sobiSoruAdimi
        let onceki: [String] = kopru?.oncekiMetinler(adet: OgreticiSobiDurumu.oncekiAdimSiniri) ?? []
        return OgreticiSobiBaglami(
            // Android: step.text (yalıtılmamış); ekrandaki metindeki LRI/PDI işaretleri sunucuya gitmesin.
            adimMetni: adim.metin.replacingOccurrences(of: "\u{2066}", with: "").replacingOccurrences(of: "\u{2069}", with: ""),
            adimKimligi: adim.kimlik,
            soru: adim.soru,
            dersBasligi: baslangic.baslik,
            oncekiAdimlar: onceki,
            ogreticiNo: baslangic.ogreticiNo,
            adimSirasi: adim.sira,
            deger: deger,
            baslangicDegeri: soru ? (baslangicDegeri ?? deger) : nil,
            hedef: soru ? kopru?.cevap : nil
        )
    }

    /// Android isSobiQuestionStep: abaküslü, cevabı olan, seçeneksiz adım.
    var sobiSoruAdimi: Bool {
        return adim.abakusTiklanabilir && kopru?.cevap != nil && adim.secenekler.isEmpty
    }

    private func anketiAc(baslangicSecimi: OgreticiAnketSecimi?) {
        anketOlcumu = OgreticiAnketOlcumu(
            partId: baslangic.partId, dersKimligi: baslangic.dersKimligi, servis: olcumServisi
        )
        anketBaslangicSecimi = baslangicSecimi
        sobi.durdur()
        YonetimGunlugu.yaz("anket aciliyor (galeri \(galeriKipi), secim \(String(describing: baslangicSecimi)), ders \(baslangic.dersKimligi))")
        // Önce animasyonsuz eklenir (ekranın sağında, x = genişlik); kayma bir sonraki turda başlar.
        anketAcik = true
        DispatchQueue.main.async { [weak self] in
            YonetimGunlugu.yaz("anket kaymasi basliyor (model \(self == nil ? "yok" : "var"))")
            withAnimation(.easeInOut(duration: 0.4)) {
                self?.anketKaydi = true
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) { [weak self] in
                guard let self = self else { return }
                YonetimGunlugu.yaz("anket yerinde (acik \(self.anketAcik), kaydi \(self.anketKaydi), olcum \(self.anketOlcumu == nil ? "yok" : "var"))")
                self.anketYerinde = true
            }
        }
    }

    /// Ekran galerisinin hazır durumu (ilk adım gösterildikten sonra).
    private func galeriDurumunuKur(_ durum: OgreticiGaleriDurumu) {
        switch durum {
        case .sobiDurtmesi:
            sobi.galeriBeklemeBalonu()
        case .yanlisSobi:
            sobi.galeriDenemeKur(2)
            sonuc = OgreticiSonucPaneli.yanlis
            sobi.yanlisPaneliAcildi(soruAdimi: true)
        case .zorladi:
            zorladiDenemesi = 3
            zorladi = .soru
            sonuc = OgreticiSonucPaneli.dogru
        case .anket:
            anketiAc(baslangicSecimi: nil)
        case .anketZor:
            anketiAc(baslangicSecimi: .anlamadim)
        }
    }

    /// Çıkış düğmesi (Android closeFragment: 400 ms sola kayar, sonra kapanır).
    func cik() {
        if cikildi { return }
        cikildi = true
        sobi.durdur()
        kayboldu()
        withAnimation(.easeInOut(duration: 0.4)) {
            kapaniyor = true
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { [weak self] in
            self?.kapatBildir()
        }
    }

    private func bitir(_ sonuc: OgreticiSonucu) {
        if cikildi { return }
        cikildi = true
        sobi.durdur()
        kayboldu()
        bittiBildir(sonuc)
    }

    // MARK: İş kuyruğu

    private func calistir(_ yeni: [OgreticiIs]) {
        if yeni.isEmpty { return }
        kuyruk.append(contentsOf: yeni)
        ilerlet()
    }

    private func ilerlet() {
        while !kuyrukDurdu && !kuyruk.isEmpty && !cikildi {
            let siradaki: OgreticiIs = kuyruk.removeFirst()
            yurut(siradaki)
        }
        sahneyiYenile()
    }

    private func yurut(_ is_: OgreticiIs) {
        switch is_ {
        case .adimGoster(_, _, let hareketler):
            adimiGoster(hareketler)
        case .metniTamamla:
            daktiloyuBitir()
        case .abakusSifirla:
            abakus.sifirla(animasyonlu: true)
            dokunmaKilidiBitisi = Date().addingTimeInterval(0.4)
        case .sayiYaz(let deger, let bekle):
            sayiYaz(deger, bekle: bekle)
        case .degerKur(let deger):
            abakus.degeriAyarla(deger)
        case .bekle(let ms):
            kuyrukDurdu = true
            let saniye: Double = Double(ms) / 1000.0
            DispatchQueue.main.asyncAfter(deadline: .now() + saniye) { [weak self] in
                guard let self = self else { return }
                self.kuyrukDurdu = false
                self.ilerlet()
            }
        case .sonucGoster(let dogru):
            cevabiOlc(dogru: dogru)
            ses.sonucSesiniCal(dogru: dogru)
            withAnimation(.easeInOut(duration: 0.2)) {
                sonuc = dogru ? OgreticiSonucPaneli.dogru : OgreticiSonucPaneli.yanlis
            }
            if !dogru {
                sobi.yanlisPaneliAcildi(soruAdimi: sobiSoruAdimi)
            }
        case .sonucGizle:
            sobi.yanlisPaneliKapandi()
            withAnimation(.easeIn(duration: 0.2)) {
                sonuc = nil
            }
        case .kapat:
            cik()
        case .secimUyarisi:
            uyariGoster(Metin.al("tutorial_options_pick_first"))
        }
    }

    /// Android showResultPanelForOptions → recordTutorialStepAnswer (+ showResultPanel'deki
    /// sobiTracker.onAnswerChecked) ve doğruysa bindStuckSurvey.
    private func cevabiOlc(dogru: Bool) {
        let verilen: String? = bekleyenCevap
        let abakustan: Bool = bekleyenAbakusCevabi
        bekleyenCevap = nil
        bekleyenAbakusCevabi = false
        let deneme: Int = olcumcu?.cevapVerildi(sira: adim.sira, dogru: dogru, verilen: verilen) ?? 0
        if abakustan {
            sobi.cevapKontrolEdildi()
        }
        if !dogru { return }
        let sor: Bool = olcumcu?.zorladiSorulsunMu(sira: adim.sira, deneme: deneme) ?? false
        zorladiDenemesi = deneme
        zorladi = sor ? .soru : .gizli
    }

    private func sayiYaz(_ deger: Int, bekle: Bool) {
        sayiYaziliyor = true
        if bekle {
            kuyrukDurdu = true
        }
        abakus.ogreticiSayiyiYaz(deger) { [weak self] in
            guard let self = self else { return }
            self.sayiYaziliyor = false
            if bekle {
                self.kuyrukDurdu = false
                self.ilerlet()
            }
        }
    }

    /// Android showStep: metin (daktilo), ses, soru, boncuk animasyonları. Sahne kuyruk bitince yenilenir.
    private func adimiGoster(_ hareketler: [OgreticiHareket]) {
        guard let k = kopru else { return }
        let veri: OgreticiAdimVerisi = k.adimVerisi()
        adim = veri
        secilenSecenekler = []
        bekleyenCevap = nil
        bekleyenAbakusCevabi = false
        // Android showStep: önce onSobiStepShown, sonra logTutorialStepReachedIfFirstTime.
        sobi.adimGosterildi(veri.sira)
        olcumcu?.adimGosterildi(sira: veri.sira)
        daktiloyuBaslat(veri)
        YonetimGunlugu.yaz("ogretici adimi gosterildi (\(veri.metin.count) harf, daktilo \(veri.daktilo), ses \(veri.sesAnahtari ?? "-"))")
        // Ses çalıcısı beklemeden döner (gerçek çalıcı işi ses kuyruğunda yapar; OgreticiSesCalar.swift).
        ses.adimSesiniCal(anahtar: veri.sesAnahtari, uzakYol: veri.uzakSes)
        if hareketler.isEmpty { return }
        // Süren animasyonu abaküs kendisi bildirir (ogreticiMesgul); bir animasyonun yerini başkası
        // alırsa ilkinin bitişi hiç çağrılmaz, bu yüzden sayaç değil süre kilidi tutulur
        // (Android BeadAnimation: 300 ms).
        hareketKilidiBitisi = Date().addingTimeInterval(0.35)
        for h in hareketler {
            abakus.ogreticiBoncukOynat(cubuk: h.cubuk, ust: h.ust, sira: h.sira, tur: h.tur) {}
        }
    }

    private func sahneyiYenile() {
        guard let k = kopru else { return }
        let yeni: OgreticiSahneVerisi = k.sahne()
        if yeni == sahne { return }
        // Android: odak AnimateMargin 200 ms, AnimateSize 400 ms; devam düğmesi 300 ms.
        withAnimation(.easeInOut(duration: 0.3)) {
            sahne = yeni
        }
    }

    /// Başlangıçtan şu anki adıma kadar biriken yerlesim değişiklikleri (görsel alanı kullanır).
    func birikmisYerlesimler() -> [String] {
        guard let k = kopru else { return [] }
        return k.yerlesimlerAdimaKadar()
    }

    // MARK: Daktilo (Android showTextWithTypewriter)

    private func daktiloyuBaslat(_ veri: OgreticiAdimVerisi) {
        daktiloyuDurdur()
        daktiloYasamDongusuyleDurdu = false
        let toplam: Int = veri.metin.count
        if !veri.daktilo || toplam == 0 {
            gorunenHarf = toplam
            return
        }
        gorunenHarf = 0
        let aralik: Double = Double(max(veri.daktiloHiziMs, 1)) / 1000.0
        daktiloAraligi = aralik
        daktiloZamanlayiciyiKur(aralik: aralik)
    }

    private func daktiloZamanlayiciyiKur(aralik: Double) {
        let zamanlayici = Timer(timeInterval: aralik, repeats: true) { [weak self] _ in
            self?.daktiloAdimi()
        }
        RunLoop.main.add(zamanlayici, forMode: .common)
        daktiloZamanlayici = zamanlayici
    }

    /// Uygulama arka plana geçiyor (Android TutorialFragment.onPause): daktilo kaldığı harfte durur.
    func arkaPlanaGecildi() {
        YonetimGunlugu.yaz("ogretici arka plana gecti (harf \(gorunenHarf)/\(adim.metin.count))")
        if daktiloZamanlayici == nil { return }
        daktiloyuDurdur()
        daktiloYasamDongusuyleDurdu = true
    }

    /// Uygulama öne döndü (Android onResume → resumeTypewriter): daktilo kaldığı harften sürer.
    func onPlanaDonuldu() {
        if !daktiloYasamDongusuyleDurdu { return }
        daktiloYasamDongusuyleDurdu = false
        if cikildi || daktiloZamanlayici != nil || gorunenHarf >= adim.metin.count { return }
        daktiloZamanlayiciyiKur(aralik: daktiloAraligi)
    }

    private func daktiloAdimi() {
        let toplam: Int = adim.metin.count
        if gorunenHarf >= toplam {
            daktiloyuDurdur()
            YonetimGunlugu.yaz("ogretici daktilosu bitti (\(toplam) harf)")
            return
        }
        gorunenHarf += 1
    }

    private func daktiloyuBitir() {
        daktiloyuDurdur()
        gorunenHarf = adim.metin.count
    }

    private func daktiloyuDurdur() {
        daktiloZamanlayici?.invalidate()
        daktiloZamanlayici = nil
    }

    // MARK: Bildirim

    private func uyariGoster(_ metin: String) {
        uyariIsi?.cancel()
        withAnimation(.easeInOut(duration: 0.2)) {
            uyari = metin
        }
        let is_ = DispatchWorkItem { [weak self] in
            withAnimation(.easeInOut(duration: 0.2)) {
                self?.uyari = nil
            }
        }
        uyariIsi = is_
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.0, execute: is_)
    }
}
