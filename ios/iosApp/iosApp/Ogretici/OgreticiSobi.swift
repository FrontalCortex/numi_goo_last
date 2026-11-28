import Foundation
import SwiftUI

// Öğreticide "Sobi'ye sor": sağ üstte hep duran Sobi düğmesi, yanlış cevap panelindeki düğme ve iki
// dürtme balonu.
//
// Android kaynakları: TutorialFragment.kt ("Sobi'ye sor" bölümü: isSobiChatAvailable, isSobiQuestionStep,
// onSobiStepShown, maybeShowSobiIdleNudge, scheduleSobiBaseCapture, openSobi, updateSobiFloatingButton,
// bindIncorrectPanelHelp), SobiNudge.kt (balon: düğmenin solunda 4 dp, 220 ms belirir, 5 sn sonra
// 180 ms'de kaybolur), SobiContext.kt (SobiStepTracker: adım, başlangıç değeri, deneme sayısı),
// res/layout/view_sobi_chip.xml (48 dp göçen mavi kare, iç boşluk 7/6/7/10, içinde SobiHeadView),
// fragment_tutorial.xml incorrectSobiButton (44 dp, bg_hw_send, iç boşluk başta 8 sonda 14 altta 4,
// 30 dp kafa + 6 dp + "Sobi'ye sor" 15 sp beyaz kalın; panelin sağ üstünde 10 dp).
//
// Kurallar (Android'le aynı):
//   - Sobi yalnızca oturum açıkken ve öğretmen hesabı değilken var (SobiAccess; kullanıcı kararı
//     12.11.2026: hesapsız ilk öğreticide hiç görünmez). Karar çağıranın: `OgreticiBaslangici.sobiAcik`.
//   - Sağ üstteki düğme abaküs kabının üst kenarından 8, ekranın sağından 8 içeride; Sobi ekranı açıkken
//     gizli. Sonuç panelleri onu örter.
//   - Bir adımda 7 sn kalınınca "Anlamadığın yeri bana sor!" (öğreticide bir kez). Sonuç paneli ya da Sobi
//     ekranı açıksa o adımda açılmaz, sonraki adımda yine denenir.
//   - Abaküslü soru adımında aynı adımda ikinci yanlıştan sonra yanlış panelindeki düğmenin yanında
//     "Birlikte bakalım mı?" (adım başına bir kez, panel açıldıktan 450 ms sonra).
//   - Balona ya da düğmeye dokununca Sobi ekranı açılır; yanlış paneli açıksa önce kapanır (çocuk derse
//     dönünce adımı yeniden denesin).
//
// Sobi ekranının kendisi (Android MistakeReviewDialog.forTutorial) burada değildir: `sobiAc` kapanışıyla
// dışarı verilir, Sobi ekranı kapanınca ikinci parametredeki kapanış çağrılır. Uygulamada açılan ekran
// SobiAnalizEkrani'nın öğretici kipidir (SobiAnalizEkrani(ogretici:); yönetici: .ogreticiSobi katmanı):
// abaküs + adım adım çözüm + "Bir örnek ver" + yapay zekâ sohbeti (SobiSohbetServisi.dersIciGonder).

/// Sobi ekranına giden öğretici bağlamı (Android MistakeReviewDialog.forTutorial parametreleri).
struct OgreticiSobiBaglami {
    /// Adımın metni (stepText).
    let adimMetni: String
    /// Soru adımının ölçüm kimliği (stepId).
    let adimKimligi: String?
    /// Soru kutusundaki metin (question).
    let soru: String?
    /// Dersin başlığı (lessonTitle).
    let dersBasligi: String
    /// Bu adıma kadarki adımların metinleri (recentSteps; en çok 150, Android SOBI_RECENT_STEPS).
    let oncekiAdimlar: [String]
    /// Öğretici numarası (tutorialNumber; öğretilen kurallar SobiCurriculum.taughtRules(no) ile bulunur).
    let ogreticiNo: Int
    /// Adımın sırası (stepIndex).
    let adimSirasi: Int
    /// Abaküste görünen değer (value).
    let deger: Int
    /// Soru adımında adımın başlangıç değeri (base), değilse nil.
    let baslangicDegeri: Int?
    /// Soru adımında beklenen cevap (target), değilse nil.
    let hedef: Int?
}

/// Ekrandaki dürtme balonu.
enum OgreticiSobiBalonu: Equatable {
    /// "Anlamadığın yeri bana sor!" (sağ üstteki düğmenin solunda).
    case bekleme
    /// "Birlikte bakalım mı?" (yanlış panelindeki düğmenin solunda).
    case yanlis
}

/// Öğreticinin Sobi durumu (Android SobiStepTracker'ın adım kısmı + dürtme kararları).
final class OgreticiSobiDurumu: ObservableObject {
    /// Sağ üstteki düğme görünüyor mu (Android updateSobiFloatingButton).
    @Published private(set) var dugmeGorunur: Bool = false
    @Published private(set) var balon: OgreticiSobiBalonu? = nil

    /// Android isSobiChatAvailable (oturum + öğretmen değil + Sobi ekranı bağlı).
    let kullanilabilir: Bool

    /// Android SOBI_IDLE_NUDGE_MS.
    static let beklemeSuresi: Double = 7.0
    /// SobiNudge.VISIBLE_MS.
    static let balonSuresi: Double = 5.0
    /// SOBI_RECENT_STEPS.
    static let oncekiAdimSiniri: Int = 150
    /// SOBI_BUTTON_SIZE_DP.
    static let dugmeBoyu: CGFloat = 48

    weak var model: OgreticiGorunumModeli?

    private let ac: ((OgreticiSobiBaglami, @escaping () -> Void) -> Void)?
    /// Ekran galerisi: balon kendiliğinden kapanmaz (görüntü alınabilsin).
    private let galeriKipi: Bool

    /// SobiStepTracker.stepIndex / base / attempts.
    private(set) var adim: Int = -1
    private(set) var baslangicDegeri: Int? = nil
    private(set) var deneme: Int = 0

    private var ekranAcik: Bool = false
    private var beklemeBalonuGosterildi: Bool = false
    private var yanlisBalonuAdimi: Int = -1
    private var beklemeIsi: DispatchWorkItem? = nil
    private var balonKimligi: Int = 0
    private var durdu: Bool = false

    init(kullanilabilir: Bool, ac: ((OgreticiSobiBaglami, @escaping () -> Void) -> Void)?, galeriKipi: Bool) {
        let acik: Bool = kullanilabilir && ac != nil
        self.kullanilabilir = acik
        self.ac = ac
        self.galeriKipi = galeriKipi
        self.dugmeGorunur = acik
    }

    deinit {
        beklemeIsi?.cancel()
    }

    // MARK: Öğreticiden gelen olaylar

    /// Android onSobiStepShown: yeni adımda adım durumu sıfırlanır, balon kapanır, 7 sn sayacı kurulur.
    func adimGosterildi(_ sira: Int) {
        if sira == adim { return } // aynı adım yeniden kuruldu (ör. yanlış sonrası)
        adim = sira
        baslangicDegeri = nil
        deneme = 0
        dugmeyiYenile()
        if !kullanilabilir { return }
        baslangicDegeriniPlanla(sira: sira, deneme: 0)
        balonuGizle()
        beklemeIsi?.cancel()
        beklemeIsi = nil
        if beklemeBalonuGosterildi { return }
        let is_ = DispatchWorkItem { [weak self] in
            self?.beklemeBalonunuDene()
        }
        beklemeIsi = is_
        DispatchQueue.main.asyncAfter(deadline: .now() + OgreticiSobiDurumu.beklemeSuresi, execute: is_)
    }

    /// Android showResultPanel → sobiTracker.onAnswerChecked (yalnızca abaküslü "Kontrol Et").
    func cevapKontrolEdildi() {
        deneme += 1
    }

    /// Android bindIncorrectPanelHelp: ikinci yanlıştan sonra "Birlikte bakalım mı?".
    func yanlisPaneliAcildi(soruAdimi: Bool) {
        if !kullanilabilir || !soruAdimi || deneme < 2 || yanlisBalonuAdimi == adim { return }
        yanlisBalonuAdimi = adim
        let sira: Int = adim
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) { [weak self] in
            guard let self = self, !self.durdu, self.adim == sira else { return }
            guard let m = self.model, m.sonuc == OgreticiSonucPaneli.yanlis else { return }
            self.balonuGoster(.yanlis)
        }
    }

    /// Android dismissIncorrectResultPanel → sobiNudge.hide ("Birlikte bakalım mı?" panelin düğmesine bağlı).
    func yanlisPaneliKapandi() {
        if balon == .yanlis {
            balonuGizle()
        }
    }

    /// Düğmeye ya da balona dokunuldu (Android openSobi).
    func dokunuldu() {
        guard kullanilabilir, !ekranAcik, let m = model, let acici = ac else { return }
        balonuGizle()
        if m.sonuc == OgreticiSonucPaneli.yanlis {
            m.tekrarDene()
        }
        let baglam: OgreticiSobiBaglami = m.sobiBaglami(baslangic: baslangicDegeri)
        ekranAcik = true
        dugmeyiYenile()
        acici(baglam, { [weak self] in
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.ekranAcik = false
                self.dugmeyiYenile()
            }
        })
    }

    /// Öğretici kapanıyor (Android onDestroyView): sayaçlar iptal, balon kapanır.
    func durdur() {
        durdu = true
        beklemeIsi?.cancel()
        beklemeIsi = nil
        balonKimligi += 1
        balon = nil
    }

    // MARK: Ekran galerisi

    /// Galeri: "Anlamadığın yeri bana sor!" hemen.
    func galeriBeklemeBalonu() {
        beklemeIsi?.cancel()
        beklemeIsi = nil
        beklemeBalonuGosterildi = true
        balonuGoster(.bekleme)
    }

    /// Galeri: bu adımda iki yanlış verilmiş.
    func galeriDenemeKur(_ sayi: Int) {
        deneme = sayi
    }

    // MARK: İç işler

    private func dugmeyiYenile() {
        let gorunur: Bool = kullanilabilir && !ekranAcik
        if dugmeGorunur != gorunur {
            dugmeGorunur = gorunur
        }
    }

    /// Android maybeShowSobiIdleNudge.
    private func beklemeBalonunuDene() {
        if beklemeBalonuGosterildi || durdu { return }
        guard let m = model else { return }
        let mesgul: Bool = ekranAcik || m.sonuc != nil || m.anketAcik
        if mesgul || !dugmeGorunur { return }
        beklemeBalonuGosterildi = true
        balonuGoster(.bekleme)
    }

    /// Android scheduleSobiBaseCapture: boncuk animasyonları ve cevap yazımı bitince (en geç 25 × 400 ms).
    private func baslangicDegeriniPlanla(sira: Int, deneme sayac: Int) {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { [weak self] in
            guard let self = self, !self.durdu, self.adim == sira, let m = self.model else { return }
            if m.mesgul && sayac < 25 {
                self.baslangicDegeriniPlanla(sira: sira, deneme: sayac + 1)
            } else if self.baslangicDegeri == nil {
                self.baslangicDegeri = m.abakus.anlikDeger
            }
        }
    }

    private func balonuGoster(_ tur: OgreticiSobiBalonu) {
        balonKimligi += 1
        let kimlik: Int = balonKimligi
        withAnimation(.easeOut(duration: 0.22)) {
            balon = tur
        }
        if galeriKipi { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + OgreticiSobiDurumu.balonSuresi) { [weak self] in
            guard let self = self, self.balonKimligi == kimlik else { return }
            self.balonuGizle()
        }
    }

    private func balonuGizle() {
        balonKimligi += 1
        if balon == nil { return }
        withAnimation(.easeIn(duration: 0.18)) {
            balon = nil
        }
    }
}

/// Balonun giriş/çıkışı (SobiNudge: saydamlık + 0,85 ölçekten, sağ kenar sabit).
private let ogreticiSobiBalonGecisi: AnyTransition =
    AnyTransition.opacity.combined(with: AnyTransition.scale(scale: 0.85, anchor: .trailing))

/// Sağ üstteki Sobi düğmesi (view_sobi_chip) ve solundaki "Anlamadığın yeri bana sor!" balonu.
struct OgreticiSobiDugmesi: View {
    @ObservedObject var sobi: OgreticiSobiDurumu

    var body: some View {
        if sobi.dugmeGorunur {
            HStack(alignment: .center, spacing: 4) {
                if sobi.balon == .bekleme {
                    SobiTestBalonu(metin: Metin.al("sobi_nudge_idle"), dokun: { sobi.dokunuldu() })
                        .transition(ogreticiSobiBalonGecisi)
                }
                dugme
            }
        }
    }

    private var dugme: some View {
        let durum: OgreticiSobiDurumu = sobi
        let boy: CGFloat = OgreticiSobiDurumu.dugmeBoyu
        // İç boşluk 7/6/7/10 (alttaki 10'un 4'ü dudak): kafa 34 × 32 alana sığar.
        return Button(action: { durum.dokunuldu() }) {
            SobiTestKafasi(boyut: 32)
                .padding(.top, 6)
                .padding(.bottom, 6)
                .frame(width: boy, height: boy)
        }
        .buttonStyle(GocenDugmeStili(zemin: SobiTestRenk.mavi, golge: SobiTestRenk.maviDudak, koseYaricapi: 16, derinlik: 4))
        .frame(width: boy, height: boy)
        .accessibilityLabel(Text(Metin.al("sobi_ask_button")))
    }
}

/// Yanlış cevap panelindeki "Sobi'ye sor" (incorrectSobiButton) ve solundaki "Birlikte bakalım mı?".
struct OgreticiYanlisSobiDugmesi: View {
    @ObservedObject var sobi: OgreticiSobiDurumu

    var body: some View {
        if sobi.kullanilabilir {
            HStack(alignment: .center, spacing: 4) {
                if sobi.balon == .yanlis {
                    SobiTestBalonu(metin: Metin.al("sobi_nudge_wrong"), dokun: { sobi.dokunuldu() })
                        .transition(ogreticiSobiBalonGecisi)
                }
                dugme
            }
        }
    }

    private var dugme: some View {
        let durum: OgreticiSobiDurumu = sobi
        return Button(action: { durum.dokunuldu() }) {
            HStack(alignment: .center, spacing: 6) {
                SobiTestKafasi(boyut: 30)
                Text(Metin.al("sobi_ask_button"))
                    .font(Tema.yazi(15))
                    .foregroundColor(Color.white)
                    .lineLimit(1)
            }
            .padding(.leading, 8)
            .padding(.trailing, 14)
        }
        .buttonStyle(GocenDugmeStili(zemin: SobiTestRenk.mavi, golge: SobiTestRenk.maviDudak, koseYaricapi: 16, derinlik: 4))
        .frame(height: 44)
        .fixedSize(horizontal: true, vertical: false)
    }
}
