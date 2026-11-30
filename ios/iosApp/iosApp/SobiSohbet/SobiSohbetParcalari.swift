import Shared
import SwiftUI

// Sobi sekmesi sohbetinin parçaları: renkler, düğme stilleri, mesaj balonu ve oy satırı, sohbet düğmeleri,
// "Sobi düşünüyor…", boş sohbet (selam + başlangıç balonları).
//
// Android kaynakları:
//   res/drawable/chat_bubble_sobi.xml  #2C4A52, köşe 12 (Sobi'nin balonu ve yazma kutusu)
//   res/drawable/chat_bubble_me.xml    #1E6655, köşe 8 (çocuğun balonu)
//   res/drawable/bg_sobi_pill.xml      #21D07A, köşe 20 (başlangıç balonları, sohbet düğmeleri, Yeni sohbet)
//   res/drawable/bg_hw_chip.xml        yüz background_color + 2dp #37464F çizgi, dudak #37464F, köşe 16, dudak 4
//   res/drawable/bg_hw_send.xml        yüz #1CB0F6, dudak #1899D6, köşe 16, dudak 4
//   homework/DepthPress.kt             basılıyken 4dp aşağı iner
//   SobiMessageViews.kt                balon 16sp, satır aralığı 1,15, iç boşluk 12/9, en geniş ekranın %74'ü;
//                                      oy satırı 🔊 👍 👎 🚩 + "Bize daha fazla bilgi ver"

enum SobiSohbetStil {
    static func renk(_ rgb: UInt32, alfa: Double = 1.0) -> Color {
        let r: Double = Double((rgb >> 16) & 0xFF) / 255.0
        let g: Double = Double((rgb >> 8) & 0xFF) / 255.0
        let b: Double = Double(rgb & 0xFF) / 255.0
        return Color(red: r, green: g, blue: b, opacity: alfa)
    }

    static var sobiBalonu: Color { renk(0x2C4A52) }
    static var cocukBalonu: Color { renk(0x1E6655) }
    static var hap: Color { renk(0x21D07A) }
    static var mavi: Color { renk(0x1CB0F6) }
    static var maviDudak: Color { renk(0x1899D6) }
    static var cipCizgisi: Color { renk(0x37464F) }
    static var gri: Color { renk(0x8B949E) }
    static var yazi: Color { Color("dark_text") }
    static var ikinciYazi: Color { Color("dark_text_secondary") }
    static var zemin: Color { Color("background_color") }
    /// Açık sohbetin listedeki vurgusu (Android 0x221CB0F6).
    static var seciliSatir: Color { renk(0x1CB0F6, alfa: Double(0x22) / 255.0) }
    /// DrawerLayout'un varsayılan karartması (0x99000000).
    static var karartma: Color { Color.black.opacity(Double(0x99) / 255.0) }
    /// DepthPress: basılınca inme.
    static let inme: CGFloat = 4
}

/// Yeşil hap (bg_sobi_pill) + DepthPress: basılıyken 4 pt aşağı iner (dudak yok).
struct SobiSohbetHapStili: ButtonStyle {
    var yatayBosluk: CGFloat = 16
    var dikeyBosluk: CGFloat = 9

    func makeBody(configuration: Configuration) -> some View {
        let inme: CGFloat = configuration.isPressed ? SobiSohbetStil.inme : 0
        return configuration.label
            .padding(.horizontal, yatayBosluk)
            .padding(.vertical, dikeyBosluk)
            .background(RoundedRectangle(cornerRadius: 20).fill(SobiSohbetStil.hap))
            .offset(y: inme)
    }
}

/// Çizgili göçen çip (bg_hw_chip): yüz zemin rengi + 2 pt çizgi, altta 4 pt dudak; basılıyken dudak gizli, yüz iner.
struct SobiSohbetCipStili: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        let basili: Bool = configuration.isPressed
        let inme: CGFloat = basili ? SobiSohbetStil.inme : 0
        let dudak: Double = basili ? 0 : 1
        return ZStack(alignment: .top) {
            RoundedRectangle(cornerRadius: 16)
                .fill(SobiSohbetStil.cipCizgisi)
                .padding(.top, SobiSohbetStil.inme)
                .opacity(dudak)
            ZStack {
                RoundedRectangle(cornerRadius: 16).fill(SobiSohbetStil.zemin)
                RoundedRectangle(cornerRadius: 16).strokeBorder(SobiSohbetStil.cipCizgisi, lineWidth: 2)
                configuration.label
            }
            .padding(.bottom, SobiSohbetStil.inme)
            .offset(y: inme)
        }
    }
}

// MARK: - Mesaj balonu

struct SobiSohbetBalonu: View {
    let metin: String
    let cocuk: Bool
    let enGenis: CGFloat

    var body: some View {
        let hiza: Alignment = cocuk ? .trailing : .leading
        let koseYaricapi: CGFloat = cocuk ? 8 : 12
        let zemin: Color = cocuk ? SobiSohbetStil.cocukBalonu : SobiSohbetStil.sobiBalonu
        let satirAraligi: CGFloat = 16 * 0.15
        return Text(metin)
            .font(Tema.yazi(16))
            .foregroundColor(SobiSohbetStil.yazi)
            .lineSpacing(satirAraligi)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .background(RoundedRectangle(cornerRadius: koseYaricapi).fill(zemin))
            .frame(maxWidth: enGenis, alignment: hiza)
            .frame(maxWidth: .infinity, alignment: hiza)
            .padding(.vertical, 4)
    }
}

/// Sobi balonunun altındaki satır (Android SobiMessageViews.bubble → rating): sesli okuma varsa önce 🔊
/// (speakButton), oylanabilirse 👍 👎 🚩 ve oy verilince "Bize daha fazla bilgi ver".
struct SobiSohbetOySatiri: View {
    let satir: SobiSohbetSatirVerisi
    /// 🔊: nil ise düğme yok (ses motoru yok / galeri).
    let oku: (() -> Void)?
    let oyla: (Int) -> Void
    let bildir: () -> Void
    let yorumYaz: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            if let eylem = oku {
                okuDugmesi(eylem)
            }
            if satir.oylanabilir {
                oyDugmesi(1, "👍", Metin.al("sobi_rate_up"))
                oyDugmesi(-1, "👎", Metin.al("sobi_rate_down"))
                bildirDugmesi
                if satir.oy != 0 {
                    bilgiBaglantisi
                }
            }
        }
        .padding(.leading, 6)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// speakButton: 🔊 18 sp, iç boşluk 8/2.
    private func okuDugmesi(_ eylem: @escaping () -> Void) -> some View {
        Button(action: eylem) {
            Text("🔊")
                .font(.system(size: 18))
                .padding(.horizontal, 8)
                .padding(.vertical, 2)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(Metin.al("sobi_speak")))
    }

    /// Seçili oy tam görünür, diğeri soluk; hiç oy yoksa ikisi de yarı soluk.
    private func saydamlik(_ deger: Int) -> Double {
        if satir.oy == deger { return 1.0 }
        if satir.oy == 0 { return 0.55 }
        return 0.25
    }

    private func oyDugmesi(_ deger: Int, _ simge: String, _ etiket: String) -> some View {
        Button(action: { oyla(deger) }) {
            Text(simge)
                .font(.system(size: 18))
                .padding(.horizontal, 8)
                .padding(.vertical, 2)
                .opacity(saydamlik(deger))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(etiket))
    }

    private var bildirDugmesi: some View {
        Button(action: {
            if !satir.bildirildi {
                bildir()
            }
        }) {
            Text("🚩")
                .font(.system(size: 16))
                .padding(.horizontal, 8)
                .padding(.vertical, 2)
                .opacity(satir.bildirildi ? 1.0 : 0.45)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(Metin.al("sobi_report")))
    }

    private var bilgiBaglantisi: some View {
        let metin: String = satir.yorumlandi ? Metin.al("sobi_feedback_thanks") : Metin.al("sobi_feedback_more")
        return Button(action: {
            if !satir.yorumlandi {
                yorumYaz()
            }
        }) {
            Text(metin)
                .font(Tema.yazi(13))
                .underline(!satir.yorumlandi)
                .foregroundColor(SobiSohbetStil.yazi)
                .opacity(0.8)
                .padding(.leading, 6)
                .padding(.trailing, 4)
                .padding(.vertical, 2)
        }
        .buttonStyle(.plain)
    }
}

/// Sobi'nin cevabıyla sohbete düşen düğmeler (Android buttonRow): alt alta yeşil haplar.
struct SobiSohbetDugmeSatiri: View {
    let dugmeler: [SobiSohbetEylemi]
    let basildi: (SobiSohbetEylemi) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(dugmeler.enumerated()), id: \.offset) { cift in
                dugme(cift.element)
            }
        }
        .padding(.leading, 4)
        .padding(.top, 2)
        .padding(.bottom, 6)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private func dugme(_ eylem: SobiSohbetEylemi) -> some View {
        if let etiket = SobiSohbetModeli.dugmeEtiketi(eylem) {
            Button(action: { basildi(eylem) }) {
                Text(etiket)
                    .font(Tema.yazi(15))
                    .foregroundColor(Color.white)
                    .multilineTextAlignment(.leading)
            }
            .buttonStyle(SobiSohbetHapStili())
            .padding(.top, 4)
        }
    }
}

/// "Sobi düşünüyor…" (Android thinkingBubble).
struct SobiSohbetDusunuyor: View {
    var body: some View {
        Text(Metin.al("sobi_thinking"))
            .font(Tema.yazi(14))
            .foregroundColor(SobiSohbetStil.ikinciYazi)
            .padding(.leading, 4)
            .padding(.vertical, 6)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

// MARK: - Boş sohbet

/// Selam veren Sobi ve başlangıç balonları (sobi_chat_main.xml sobiChatEmpty). Balona dokununca metni mesaj
/// olarak gider; "Krediler nasıl çalışır?" sunucuda hazır cevap (öneri anahtarı "krediler").
struct SobiSohbetBosGorunum: View {
    /// Her artışta Sobi bir kez el sallar.
    let selamSayaci: Int
    let balonaBasildi: (String, String?) -> Void

    var body: some View {
        VStack(spacing: 0) {
            SobiMaskotGorunumu(emote: "GREET")
                .id(selamSayaci)
                .frame(width: 120, height: 120)
            Text(Metin.al("sobi_tab_greeting"))
                .font(Tema.yazi(20))
                .foregroundColor(SobiSohbetStil.yazi)
                .multilineTextAlignment(.center)
                .padding(.top, 10)
            Text(Metin.al("sobi_tab_greeting_sub"))
                .font(Tema.yazi(15))
                .foregroundColor(SobiSohbetStil.ikinciYazi)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 6)
            baslangiclar
                .padding(.top, 20)
        }
        .padding(.horizontal, 24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var baslangiclar: some View {
        let balonlar: [SobiBaslangicBalonu] = SobiSohbetKurallari.shared.starters
        return VStack(spacing: 0) {
            ForEach(Array(balonlar.enumerated()), id: \.offset) { cift in
                balon(cift.element)
            }
        }
    }

    private func balon(_ b: SobiBaslangicBalonu) -> some View {
        let metin: String = Metin.al(b.labelKey)
        let oneri: String? = b.suggestion
        return Button(action: { balonaBasildi(metin, oneri) }) {
            Text(metin)
                .font(Tema.yazi(15))
                .foregroundColor(Color.white)
                .multilineTextAlignment(.center)
        }
        .buttonStyle(SobiSohbetHapStili())
        .padding(.top, 8)
    }
}
