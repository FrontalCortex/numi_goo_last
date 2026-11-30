import Shared
import SwiftUI

// Sobi sekmesi: Sobi ile tam ekran yapay zekâ sohbeti (öğrencinin alt menüsünde eski "Sohbet" sekmesinin yerinde).
// Android karşılığı: SobiChatFragment + res/layout/fragment_sobi_chat.xml, sobi_chat_main.xml, sobi_chat_drawer.xml.
//
// Yerleşim (dp → pt birebir):
//   üst çubuk 56: ☰ 44×44 (simge 24), Sobi'nin kafası 30×30 (+4), başlık 18 (+8, tek satır), 🔊 40×40 (+6; yalnızca
//                 uygulama dilinin sesi cihazda varsa),
//                 Yeni sohbet çipi 40×40 (simge 22×21); iç boşluk sol 6, sağ 8
//   bakiye satırı 12 (sol 16; boşken mavi ve dokununca Kredi al), altında Pro denemesi 12 kalın mavi (+2)
//   mesajlar (kaydırma, iç boşluk 12/6) ya da boş sohbet (selam + başlangıç balonları)
//   oturum yoksa sobi_tab_login (14, 12 boşluk); varsa yazma satırı: kutu (#2C4A52 köşe 12, 15, boşluk 14/10,
//   en çok 300 harf) + gönder 44×44 (+8); satırın boşluğu 10/4/10/8
//   sohbet listesi soldan kayan 290 genişlikte çekmece (karartma 0x99000000)
//
// Sesli okuma (Android SobiSpeaker): SobiAnaliz/SobiSesliOkuma.swift (AVSpeechSynthesizer); galeride sahte.
// Basitleştirilenler: ölçüm olayları (AnalyticsLogger.logSobiTabOpen / logSobiMessage / logSobiLimit / logSobiButton)
// yok. Tablet düzeni (layout-sw600dp: liste solda kalıcı) yok; çekmece soldan kenar kaydırmasıyla açılmaz (☰ ile).
struct SobiSohbetEkrani: View {
    @ObservedObject var model: SobiSohbetModeli
    let gecisler: SobiSohbetGecisleri

    @FocusState private var kutuOdakta: Bool
    @State private var yorumMetni: String = ""
    @State private var bildirimMetni: String = ""

    var body: some View {
        ZStack(alignment: .leading) {
            anaAlan
            SobiSohbetCekmeceKatmani(model: model)
        }
        .background(SobiSohbetStil.zemin.ignoresSafeArea())
        .overlay(alignment: .bottom) { bildirimKatmani }
        .onAppear { model.acildi() }
        .onDisappear { model.kayboldu() }
    }

    private var anaAlan: some View {
        VStack(alignment: .leading, spacing: 0) {
            SobiSohbetUstCubuk(
                menu: {
                    kutuOdakta = false
                    model.cekmeceyiAc()
                },
                yeniSohbet: { model.yeniSohbet() },
                sesliOkuma: model.sesliOkumaVar,
                otomatikOku: model.otomatikOku,
                okumaDegistir: { model.otomatikOkumayiDegistir() }
            )
            bakiyeKismi
            ZStack {
                mesajlar
                if model.bos {
                    SobiSohbetBosGorunum(
                        selamSayaci: model.selamSayaci,
                        balonaBasildi: { metin, oneri in model.gonder(metin, oneri: oneri) }
                    )
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            altKisim
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: Bakiye (Android SobiBalanceBar)

    @ViewBuilder
    private var bakiyeKismi: some View {
        if let satir = model.bakiyeSatiri {
            let renk: Color = satir.bos ? SobiSohbetStil.mavi : SobiSohbetStil.gri
            Text(satir.metin)
                .font(Tema.yazi(12))
                .foregroundColor(renk)
                .padding(.leading, 16)
                .contentShape(Rectangle())
                .onTapGesture {
                    if satir.bos {
                        gecisler.krediAl()
                    }
                }
        }
        if let deneme = model.denemeSatiri {
            Button(action: { gecisler.proDenemesiAc() }) {
                Text(deneme)
                    .font(Tema.yazi(12))
                    .foregroundColor(SobiSohbetStil.mavi)
            }
            .buttonStyle(.plain)
            .padding(.leading, 16)
            .padding(.top, 2)
        }
    }

    // MARK: Mesajlar

    private var mesajlar: some View {
        let enGenis: CGFloat = UIScreen.main.bounds.width * 0.74
        let satirlar: [SobiSohbetSatirVerisi] = model.satirlar
        let surum: Int = model.surum
        return ScrollViewReader { vekil in
            ScrollView(.vertical, showsIndicators: true) {
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(satirlar) { satir in
                        satirGorunumu(satir, enGenis: enGenis)
                    }
                    if model.gonderiliyor {
                        SobiSohbetDusunuyor()
                    }
                    Color.clear
                        .frame(height: 1)
                        .id("sobiSohbetSon")
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
            }
            .onChange(of: surum) { _ in
                vekil.scrollTo("sobiSohbetSon", anchor: .bottom)
            }
            .onAppear {
                vekil.scrollTo("sobiSohbetSon", anchor: .bottom)
            }
        }
        .alert(Text(Metin.al("sobi_feedback_title")), isPresented: yorumAcik) {
            TextField(Metin.al("sobi_feedback_hint"), text: $yorumMetni)
            Button(Metin.al("sobi_feedback_send")) {
                if let sira = model.yorumSatiri {
                    model.yorumGonder(sira, yorumMetni)
                }
                model.yorumSatiri = nil
            }
            Button(Metin.al("sobi_feedback_cancel"), role: .cancel) {
                model.yorumSatiri = nil
            }
        }
    }

    @ViewBuilder
    private func satirGorunumu(_ satir: SobiSohbetSatirVerisi, enGenis: CGFloat) -> some View {
        let sesli: Bool = model.sesliOkumaVar
        let m: SobiSohbetModeli = model
        let sira: Int = satir.id
        let okuEylemi: (() -> Void)? = sesli ? { m.satiriOku(sira) } : nil
        VStack(alignment: .leading, spacing: 0) {
            SobiSohbetBalonu(metin: satir.metin, cocuk: satir.cocuk, enGenis: enGenis)
            // Android SobiMessageViews.bubble: oylanabilir ya da sesli okunabilir Sobi balonunun altında satır var.
            if !satir.cocuk && satir.ekler && (satir.oylanabilir || sesli) {
                SobiSohbetOySatiri(
                    satir: satir,
                    oku: okuEylemi,
                    oyla: { deger in model.oyla(satir.id, deger) },
                    bildir: {
                        bildirimMetni = ""
                        model.bildirimSatiri = satir.id
                    },
                    yorumYaz: {
                        yorumMetni = ""
                        model.yorumSatiri = satir.id
                    }
                )
            }
            if satir.ekler && !satir.dugmeler.isEmpty {
                SobiSohbetDugmeSatiri(
                    dugmeler: satir.dugmeler,
                    basildi: { eylem in model.dugmeyeBasildi(eylem, gecisler) }
                )
            }
        }
    }

    private var yorumAcik: Binding<Bool> {
        let m: SobiSohbetModeli = model
        return Binding<Bool>(
            get: { m.yorumSatiri != nil },
            set: { yeni in
                if !yeni {
                    m.yorumSatiri = nil
                }
            }
        )
    }

    private var bildirimAcik: Binding<Bool> {
        let m: SobiSohbetModeli = model
        return Binding<Bool>(
            get: { m.bildirimSatiri != nil },
            set: { yeni in
                if !yeni {
                    m.bildirimSatiri = nil
                }
            }
        )
    }

    // MARK: Yazma satırı

    @ViewBuilder
    private var altKisim: some View {
        if model.girisVar {
            SobiSohbetYazmaSatiri(model: model, odakta: $kutuOdakta)
                .alert(Text(Metin.al("sobi_report")), isPresented: bildirimAcik) {
                    TextField(Metin.al("sobi_feedback_hint"), text: $bildirimMetni)
                    Button(Metin.al("sobi_report_send")) {
                        if let sira = model.bildirimSatiri {
                            model.bildir(sira, bildirimMetni)
                        }
                        model.bildirimSatiri = nil
                    }
                    Button(Metin.al("sobi_feedback_cancel"), role: .cancel) {
                        model.bildirimSatiri = nil
                    }
                } message: {
                    Text(Metin.al("sobi_report_message"))
                }
        } else {
            // Sobi'ye yazmak oturum ister (sunucu çağrısı).
            Text(Metin.al("sobi_tab_login"))
                .font(Tema.yazi(14))
                .foregroundColor(SobiSohbetStil.ikinciYazi)
                .multilineTextAlignment(.center)
                .padding(12)
                .frame(maxWidth: .infinity)
        }
    }

    // MARK: Bildirim (Android Toast)

    @ViewBuilder
    private var bildirimKatmani: some View {
        if let metin = model.bildirim {
            Text(metin)
                .font(Tema.yazi(14))
                .foregroundColor(Color.white)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .background(Capsule().fill(Color.black.opacity(0.8)))
                .padding(.horizontal, 24)
                .padding(.bottom, 80)
                .transition(.opacity)
                .allowsHitTesting(false)
        }
    }
}

// MARK: - Üst çubuk

struct SobiSohbetUstCubuk: View {
    let menu: () -> Void
    let yeniSohbet: () -> Void
    /// Sesli okuma kullanılabilir mi (Android: ses motoru hazır → sobiChatSpeak görünür).
    let sesliOkuma: Bool
    /// Otomatik okuma açık mı (kapalıyken düğme 0,4 saydam).
    let otomatikOku: Bool
    let okumaDegistir: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            Button(action: menu) {
                Image("ic_sobi_menu")
                    .resizable()
                    .scaledToFit()
                    .frame(width: 24, height: 24)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text(Metin.al("sobi_tab_menu")))
            MagazaSobiKafasi(boyut: 30)
                .padding(.leading, 4)
            Text(Metin.al("sobi_tab_title"))
                .font(Tema.yazi(18))
                .foregroundColor(SobiSohbetStil.yazi)
                .lineLimit(1)
                .truncationMode(.tail)
                .padding(.leading, 8)
                .frame(maxWidth: .infinity, alignment: .leading)
            if sesliOkuma {
                okumaDugmesi
                    .padding(.trailing, 6)
            }
            Button(action: yeniSohbet) {
                Image("ic_hw_add")
                    .resizable()
                    .scaledToFit()
                    .frame(width: 22, height: 21)
            }
            .buttonStyle(SobiSohbetCipStili())
            .frame(width: 40, height: 40)
            .accessibilityLabel(Text(Metin.al("sobi_tab_new_chat")))
        }
        .padding(.leading, 6)
        .padding(.trailing, 8)
        .frame(height: 56)
    }

    /// sobiChatSpeak: 40 × 40, bg_hw_chip, iç boşluk 8/7/8/10, volume_up_ic; sağdan 6. Otomatik okuma
    /// kapalıyken 0,4 saydam (Android updateSpeakToggle).
    private var okumaDugmesi: some View {
        Button(action: okumaDegistir) {
            Image("volume_up_ic")
                .renderingMode(.template)
                .resizable()
                .scaledToFit()
                .foregroundColor(SobiSohbetStil.yazi)
                .frame(width: 24, height: 23)
        }
        .buttonStyle(SobiSohbetCipStili())
        .frame(width: 40, height: 40)
        .opacity(otomatikOku ? 1 : 0.4)
        .accessibilityLabel(Text(Metin.al("sobi_auto_read")))
    }
}

// MARK: - Yazma satırı

struct SobiSohbetYazmaSatiri: View {
    @ObservedObject var model: SobiSohbetModeli
    var odakta: FocusState<Bool>.Binding

    var body: some View {
        HStack(spacing: 0) {
            kutu
            Button(action: gonder) {
                Image("send_ic")
                    .resizable()
                    .scaledToFit()
                    .flipsForRightToLeftLayoutDirection(true)
                    .frame(width: 22, height: 20)
            }
            .buttonStyle(GocenDugmeStili(zemin: SobiSohbetStil.mavi, golge: SobiSohbetStil.maviDudak, koseYaricapi: 16, derinlik: 4))
            .frame(width: 44, height: 44)
            .padding(.leading, 8)
            .accessibilityLabel(Text(Metin.al("sobi_send_desc")))
        }
        .padding(.leading, 10)
        .padding(.trailing, 10)
        .padding(.top, 4)
        .padding(.bottom, 8)
    }

    private var kutu: some View {
        let azami: Int = Int(SobiSohbetKurallari.shared.MAX_INPUT_LENGTH)
        return ZStack(alignment: .leading) {
            if model.girdi.isEmpty {
                Text(Metin.al("sobi_tab_hint"))
                    .font(Tema.yazi(15))
                    .foregroundColor(SobiSohbetStil.ikinciYazi)
                    .lineLimit(1)
                    .allowsHitTesting(false)
            }
            TextField("", text: $model.girdi)
                .font(Tema.yazi(15))
                .foregroundColor(SobiSohbetStil.yazi)
                .textInputAutocapitalization(.sentences)
                .submitLabel(.send)
                .focused(odakta)
                .onSubmit { gonder() }
                .onChange(of: model.girdi) { yeni in
                    if yeni.count > azami {
                        model.girdi = String(yeni.prefix(azami))
                    }
                }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(RoundedRectangle(cornerRadius: 12).fill(SobiSohbetStil.sobiBalonu))
        .frame(maxWidth: .infinity)
    }

    /// Android sendFromInput: klavye kapanır, metin gider.
    private func gonder() {
        odakta.wrappedValue = false
        model.girdidenGonder()
    }
}
