import SwiftUI
import UIKit

// Öğretici sonu kısa anketi: "Bu dersi anladın mı?" ve üç ifade (😊 / 😐 / 😕).
//
// Android kaynakları: TutorialQuestionPanelFragment.kt, res/layout/fragment_tutorial_question_panel.xml,
// styles.xml (TutorialQuickSurveyOption / Emoji / Label), tutorial_option_row_selector.xml,
// question_panel_text_selector.xml, TutorialSurveyPolicy.kt (ne zaman çıkar: OgreticiAnketOlcumu.yerAl).
//
// Akış (Android'le aynı): son adımdaki "Devam Et"e basılınca, ünite başıysa ve bu öğreticide daha önce
// çıkmadıysa anket sağdan kayarak gelir (queue_screen_in, 400 ms). İfade istendiği kadar değiştirilebilir;
// seçilince "Devam" görünür, "Atla" kalkar. 😕 seçiliyken "Neresi zor geldi?" kutusu açılır. "Devam" son
// seçimi ölçüme yazar (lesson_survey_choice, bir kez); 😕 ve metin varsa metin sunucuya gider
// (lesson_survey_text yalnızca "yazıldı" bilgisi), gönderim bitince derse geçilir. Hiçbir şey seçmeden
// "Atla" → lesson_survey_skip. Akış hiçbir durumda durmaz (hesapsız / derssiz cevap gönderilmez).

/// Anket metninin sunucuya yazılması (Android: Firestore
/// `questionPanelTutorial/{partId}/{dersKimligi}/question3/text/{uid}` ← {uid, text, choice}).
protocol OgreticiAnketServisi: AnyObject {
    /// Oturumdaki hesap (Android FirebaseAuth.currentUser?.uid); nil = hesapsız (metin gönderilmez).
    var kullaniciKimligi: String? { get }
    /// Metni yazar; `tamam` başarıda da hatada da çağrılır (Android addOnCompleteListener).
    func metinGonder(partId: Int, dersKimligi: String, uid: String, metin: String, secim: Int, tamam: @escaping () -> Void)
}

/// Sahte anket servisi: Firebase yok; yazılan cevaplar bellekte tutulur.
final class SahteOgreticiAnketServisi: OgreticiAnketServisi {
    static let ortak: SahteOgreticiAnketServisi = SahteOgreticiAnketServisi()

    /// Yazılan belgeler: yol → alanlar.
    private(set) var yazilanlar: [String: [String: Any]] = [:]

    var kullaniciKimligi: String? {
        return SahteOrtam.ortak.aktifUid
    }

    func metinGonder(partId: Int, dersKimligi: String, uid: String, metin: String, secim: Int, tamam: @escaping () -> Void) {
        let yol: String = "questionPanelTutorial/\(partId)/\(dersKimligi)/question3/text/\(uid)"
        let alanlar: [String: Any] = ["uid": uid, "text": metin, "choice": secim]
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { [weak self] in
            self?.yazilanlar[yol] = alanlar
            YonetimGunlugu.yaz("anket metni yazildi: \(yol)")
            tamam()
        }
    }
}

/// Anket ekranının durumu.
final class OgreticiAnketModeli: ObservableObject {
    @Published private(set) var secim: OgreticiAnketSecimi? = nil
    @Published var metin: String = ""
    @Published private(set) var gonderiliyor: Bool = false

    /// EditText maxLength.
    static let metinSiniri: Int = 500

    private let olcum: OgreticiAnketOlcumu
    private let servis: OgreticiAnketServisi
    private let bitti: () -> Void
    private var secimYazildi: Bool = false
    private var gecildi: Bool = false

    init(olcum: OgreticiAnketOlcumu, servis: OgreticiAnketServisi, baslangicSecimi: OgreticiAnketSecimi?, bitti: @escaping () -> Void) {
        self.olcum = olcum
        self.servis = servis
        self.bitti = bitti
        self.secim = baslangicSecimi
    }

    /// Android onChoice: seçim değiştirilebilir; ölçüme "Devam"da yazılır.
    func sec(_ yeni: OgreticiAnketSecimi) {
        if gonderiliyor || secim == yeni { return }
        secim = yeni
    }

    /// "Devam".
    func devam() {
        if gonderiliyor { return }
        gonderVeGec()
    }

    /// "Atla": hiçbir şey seçilmediyse "atlandı" ölçülür (Android leave).
    func atla() {
        if gonderiliyor { return }
        if secim == nil {
            olcum.atlandi()
            ilerle()
            return
        }
        gonderVeGec()
    }

    /// Android submitAndProceed.
    private func gonderVeGec() {
        guard let c = secim else {
            atla()
            return
        }
        if !secimYazildi {
            secimYazildi = true
            olcum.secimYapildi(c)
        }
        if c != .anlamadim {
            ilerle()
            return
        }
        let yazi: String = metin.trimmingCharacters(in: .whitespacesAndNewlines)
        let uid: String? = servis.kullaniciKimligi
        // Kimliksiz ya da derssiz cevabı saklayacak yer yok; akış yine de durmaz.
        guard !yazi.isEmpty, let kimlik = uid, !olcum.dersKimligi.isEmpty else {
            ilerle()
            return
        }
        olcum.metinYazildi()
        gonderiliyor = true
        servis.metinGonder(
            partId: olcum.partId, dersKimligi: olcum.dersKimligi, uid: kimlik, metin: yazi, secim: c.deger,
            tamam: { [weak self] in
                guard let self = self else { return }
                self.gonderiliyor = false
                self.ilerle()
            }
        )
    }

    /// Android proceedToLesson (bir kez).
    private func ilerle() {
        if gecildi { return }
        gecildi = true
        bitti()
    }
}

enum OgreticiAnketRenk {
    /// tutorial_option_row_* (seçili: #33FFD600 zemin, #FFD600 kenar; normal: #161B22, #30363D)
    static let normalZemin = Color("tutorial_option_row_normal_bg")
    static let normalKenar = Color("tutorial_option_row_normal_stroke")
    static let seciliZemin = Color("tutorial_option_row_selected_bg")
    static let seciliKenar = Color("tutorial_option_row_selected_stroke")
    /// question_panel_text_selector: seçili #FFD600, değilse dark_text_secondary
    static let seciliYazi = Color(red: 1.0, green: 0xD6 / 255.0, blue: 0.0)
    static let yazi = Color("dark_text_secondary")
    /// "Neresi zor geldi?" ipucu rengi #80FFFFFF
    static let ipucu = Color.white.opacity(0.5)
}

/// tutorial_option_row_selector: 10 dp köşe, 1 dp kenar.
struct OgreticiSecimZemini: View {
    let secili: Bool

    var body: some View {
        RoundedRectangle(cornerRadius: 10)
            .fill(secili ? OgreticiAnketRenk.seciliZemin : OgreticiAnketRenk.normalZemin)
            .overlay(
                RoundedRectangle(cornerRadius: 10)
                    .strokeBorder(secili ? OgreticiAnketRenk.seciliKenar : OgreticiAnketRenk.normalKenar, lineWidth: 1)
            )
    }
}

struct OgreticiAnketEkrani: View {
    @StateObject private var model: OgreticiAnketModeli
    @FocusState private var yaziOdakta: Bool
    /// Kayma bitti (OgreticiGorunumModeli.anketYerinde). Değişince ScrollView yeni kimlikle yeniden kurulur:
    /// ekran dışında (x = genişlik) eklenen ScrollView'un içi yerine gelince çizilmiyordu (olası neden).
    let yerinde: Bool
    /// Dış alanın kesin boyutu (OgreticiEkrani'nin GeometryReader'ı). Hiçbir boyut SwiftUI'nin önerisine bırakılmaz:
    /// 26. derlemede iç GeometryReader 0x0, içerik 88 pt genişlikte ölçüldü ve ekran boş kaldı.
    let alanBoyutu: CGSize

    init(
        olcum: OgreticiAnketOlcumu, servis: OgreticiAnketServisi, baslangicSecimi: OgreticiAnketSecimi? = nil,
        yerinde: Bool = true, alanBoyutu: CGSize, bitti: @escaping () -> Void
    ) {
        self.yerinde = yerinde
        self.alanBoyutu = alanBoyutu
        _model = StateObject(wrappedValue: OgreticiAnketModeli(
            olcum: olcum, servis: servis, baslangicSecimi: baslangicSecimi, bitti: bitti
        ))
    }

    var body: some View {
        ZStack {
            Color("background_color").ignoresSafeArea()
            ScrollViewReader { kaydirici in
                ScrollView(.vertical, showsIndicators: false) {
                    icerik
                        // Kesin genişlik (dolgu dahil) ve en az ekran yüksekliği; SwiftUI önerisine kalmaz.
                        .frame(width: alanBoyutu.width)
                        .frame(minHeight: alanBoyutu.height, alignment: .top)
                        // Tanı: içerik gerçekten kuruldu mu, ekranda nerede (galeri günlüğü ogretici-anket.log).
                        .background(OgreticiAnketTaniCercevesi(yerinde: yerinde))
                }
                .frame(width: alanBoyutu.width, height: alanBoyutu.height)
                .id(yerinde ? "anketKaydirmaYerinde" : "anketKaydirmaKayiyor")
                .onAppear {
                    YonetimGunlugu.yaz("anket kaydirma kuruldu (yerinde \(yerinde), kaydirma cercevesi \(Int(alanBoyutu.width))x\(Int(alanBoyutu.height)), secim \(String(describing: model.secim)))")
                }
                .onChange(of: model.secim) { (yeni: OgreticiAnketSecimi?) in
                    if yeni == .anlamadim {
                        DispatchQueue.main.async {
                            withAnimation(.easeInOut(duration: 0.25)) {
                                kaydirici.scrollTo("anketNedenKutusu", anchor: .top)
                            }
                        }
                    } else {
                        yaziOdakta = false
                    }
                }
            }
            if model.gonderiliyor {
                // sendBlockingOverlay: #CC000000 + beyaz dönen gösterge; dokunuşu yutar.
                Color.black.opacity(0.8)
                    .ignoresSafeArea()
                    .contentShape(Rectangle())
                    .onTapGesture {}
                ProgressView()
                    .progressViewStyle(CircularProgressViewStyle(tint: Color.white))
            }
        }
        .frame(width: alanBoyutu.width, height: alanBoyutu.height)
        .onAppear {
            YonetimGunlugu.yaz("anket ekrani gorundu (yerinde \(yerinde), secim \(String(describing: model.secim)), metin \(Metin.al("tutorial_quick_survey_title").count) harf)")
        }
    }

    private var icerik: some View {
        VStack(spacing: 0) {
            Text(Metin.al("tutorial_quick_survey_title"))
                .font(Tema.yazi(24))
                .foregroundColor(Color("dark_text"))
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .padding(.bottom, 28)
            secenekler
            if model.secim == .anlamadim {
                nedenKutusu
                    .padding(.top, 24)
                    .id("anketNedenKutusu")
            }
            if model.secim != nil {
                devamDugmesi
                    .padding(.top, 24)
            }
            Spacer(minLength: 0)
            if model.secim == nil {
                atlaDugmesi
                    .padding(.top, 24)
            }
        }
        .padding(.horizontal, 20)
        .padding(.top, 56)
        .padding(.bottom, 20)
    }

    private var secenekler: some View {
        HStack(alignment: .top, spacing: 12) {
            ForEach(OgreticiAnketSecimi.allCases, id: \.self) { (s: OgreticiAnketSecimi) in
                OgreticiAnketSecenegi(secim: s, secili: model.secim == s, dokun: { model.sec(s) })
            }
        }
    }

    private var nedenKutusu: some View {
        let bos: Bool = model.metin.isEmpty
        return ZStack(alignment: .topLeading) {
            RoundedRectangle(cornerRadius: 8)
                .fill(Color("message_getter"))
            TextEditor(text: $model.metin)
                .focused($yaziOdakta)
                .font(Tema.yazi(14, kalin: false))
                .foregroundColor(Color("dark_text"))
                .scrollContentBackground(.hidden)
                .background(Color.clear)
                .padding(8)
                .onChange(of: model.metin) { (yeni: String) in
                    if yeni.count > OgreticiAnketModeli.metinSiniri {
                        model.metin = String(yeni.prefix(OgreticiAnketModeli.metinSiniri))
                    }
                }
            if bos {
                Text(Metin.al("tutorial_quick_survey_why_hint"))
                    .font(Tema.yazi(14, kalin: false))
                    .foregroundColor(OgreticiAnketRenk.ipucu)
                    .padding(12)
                    .allowsHitTesting(false)
            }
        }
        // minLines 3 (14 sp) + 12 dp iç boşluk
        .frame(minHeight: 84)
    }

    private var devamDugmesi: some View {
        Button(action: {
            yaziOdakta = false
            model.devam()
        }) {
            Text(Metin.al("tutorial_quick_survey_continue"))
                .font(Tema.yazi(16))
                .foregroundColor(Color("button_text_enabled"))
                .padding(.horizontal, 32)
                // MaterialButton: 48 dp yükseklik, üst ve alt 6 dp boşluk, 4 dp köşe.
                .frame(height: 36)
                .background(RoundedRectangle(cornerRadius: 4).fill(Color("lesson_completed")))
                .frame(height: 48)
        }
        .buttonStyle(.plain)
        .disabled(model.gonderiliyor)
    }

    private var atlaDugmesi: some View {
        Button(action: {
            yaziOdakta = false
            model.atla()
        }) {
            Text(Metin.al("tutorial_quick_survey_skip"))
                .font(Tema.yazi(15))
                .foregroundColor(Color("dark_text_secondary"))
                .padding(.horizontal, 16)
                .frame(height: 48)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(model.gonderiliyor)
    }
}

/// Tanı: anket içeriğinin gerçekten kurulup kurulmadığını ve ekrandaki çerçevesini günlüğe yazar
/// (galeride build/ekranlar/ogretici-anket.log). Görünmez, dokunuş almaz.
struct OgreticiAnketTaniCercevesi: View {
    let yerinde: Bool

    var body: some View {
        GeometryReader { (g: GeometryProxy) in
            let c: CGRect = g.frame(in: .global)
            Color.clear
                .onAppear {
                    YonetimGunlugu.yaz("anket icerik gorundu (yerinde \(yerinde), cerceve \(OgreticiAnketTaniCercevesi.metin(c)))")
                }
                .onChange(of: c.minX) { (_: CGFloat) in
                    YonetimGunlugu.yaz("anket icerik kaydi (yerinde \(yerinde), cerceve \(OgreticiAnketTaniCercevesi.metin(g.frame(in: .global))))")
                }
        }
        .allowsHitTesting(false)
    }

    /// "x,y genişlik x yükseklik".
    static func metin(_ c: CGRect) -> String {
        return "\(Int(c.minX)),\(Int(c.minY)) \(Int(c.width))x\(Int(c.height))"
    }
}

/// TutorialQuickSurveyOption: ifade (40 sp) + etiket (15 sp kalın, 6 dp üstte); iç boşluk 16/14, yatay 4.
struct OgreticiAnketSecenegi: View {
    let secim: OgreticiAnketSecimi
    let secili: Bool
    let dokun: () -> Void

    var body: some View {
        Button(action: dokun) {
            VStack(spacing: 6) {
                Text(secim.emoji)
                    .font(.system(size: 40))
                Text(Metin.al(secim.metinAnahtari))
                    .font(Tema.yazi(15))
                    .foregroundColor(secili ? OgreticiAnketRenk.seciliYazi : OgreticiAnketRenk.yazi)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
            }
            .padding(.top, 16)
            .padding(.bottom, 14)
            .padding(.horizontal, 4)
            .frame(maxWidth: .infinity)
            .background(OgreticiSecimZemini(secili: secili))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
