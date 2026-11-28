import Shared
import SwiftUI

// Sobi sekmesinin sohbet listesi: soldan kayan çekmece (Android sobi_chat_drawer.xml + SobiChatFragment.SessionAdapter).
//   "Yeni sohbet" hapı (tam genişlik, kenar 12, dikey 11, 16 kalın), "Önceki sohbetler" (13 kalın, +18 / alt 4),
//   arama kutusu (#2C4A52 köşe 12, 14, boşluk 14/9, kenar 12, alt 6), satırlar (boşluk 16/10: başlık 15 tek satır,
//   göreli zaman 12; açık sohbet 0x221CB0F6 vurgulu), boşsa "Henüz sohbet yok" (14, sol 16, +8).
//   Dokununca sohbet açılır; uzun basınca ya da sağa kaydırınca silme onayı.

struct SobiSohbetCekmeceKatmani: View {
    @ObservedObject var model: SobiSohbetModeli
    @State private var surukleme: CGFloat = 0

    private let genislik: CGFloat = 290

    var body: some View {
        let acik: Bool = model.cekmeceAcik
        return ZStack(alignment: .leading) {
            if acik {
                SobiSohbetStil.karartma
                    .ignoresSafeArea()
                    .contentShape(Rectangle())
                    .onTapGesture { model.cekmeceAcik = false }
                    .transition(.opacity)
            }
            if acik {
                SobiSohbetCekmecesi(model: model)
                    .frame(width: genislik)
                    .frame(maxHeight: .infinity)
                    .background(SobiSohbetStil.zemin.ignoresSafeArea())
                    .offset(x: min(0, surukleme))
                    .gesture(kapatmaSuruklemesi)
                    .transition(.move(edge: .leading))
            }
        }
        .animation(.easeOut(duration: 0.25), value: acik)
        .alert(
            Text(Metin.al("sobi_tab_delete_title")),
            isPresented: silmeAcik,
            presenting: model.silinecek
        ) { oturum in
            Button(Metin.al("sobi_tab_delete"), role: .destructive) {
                model.sil(oturum)
                model.silinecek = nil
            }
            Button(Metin.al("sobi_tab_cancel"), role: .cancel) {
                model.silinecek = nil
            }
        } message: { oturum in
            Text(Metin.al("sobi_tab_delete_message", oturum.title))
        }
    }

    /// Çekmece sola sürüklenerek kapanır (Android DrawerLayout).
    private var kapatmaSuruklemesi: some Gesture {
        DragGesture(minimumDistance: 10)
            .onChanged { deger in
                surukleme = deger.translation.width
            }
            .onEnded { deger in
                let esik: CGFloat = -genislik / 3
                if deger.translation.width < esik {
                    model.cekmeceAcik = false
                }
                surukleme = 0
            }
    }

    private var silmeAcik: Binding<Bool> {
        let m: SobiSohbetModeli = model
        return Binding<Bool>(
            get: { m.silinecek != nil },
            set: { yeni in
                if !yeni {
                    m.silinecek = nil
                }
            }
        )
    }
}

struct SobiSohbetCekmecesi: View {
    @ObservedObject var model: SobiSohbetModeli

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Button(action: { model.yeniSohbet() }) {
                Text(Metin.al("sobi_tab_new_chat"))
                    .font(Tema.yazi(16))
                    .foregroundColor(Color.white)
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(SobiSohbetHapStili(yatayBosluk: 0, dikeyBosluk: 11))
            .padding(.horizontal, 12)
            Text(Metin.al("sobi_tab_history"))
                .font(Tema.yazi(13))
                .foregroundColor(SobiSohbetStil.ikinciYazi)
                .padding(.leading, 16)
                .padding(.top, 18)
                .padding(.bottom, 4)
            aramaKutusu
            liste
        }
        .padding(.top, 12)
    }

    private var aramaKutusu: some View {
        ZStack(alignment: .leading) {
            if model.arama.isEmpty {
                Text(Metin.al("sobi_tab_search"))
                    .font(Tema.yazi(14))
                    .foregroundColor(SobiSohbetStil.ikinciYazi)
                    .lineLimit(1)
                    .allowsHitTesting(false)
            }
            TextField("", text: $model.arama)
                .font(Tema.yazi(14))
                .foregroundColor(SobiSohbetStil.yazi)
                .submitLabel(.search)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 9)
        .background(RoundedRectangle(cornerRadius: 12).fill(SobiSohbetStil.sobiBalonu))
        .padding(.horizontal, 12)
        .padding(.bottom, 6)
    }

    private var liste: some View {
        let oturumlar: [SobiSohbetOturumu] = model.gorunenOturumlar
        let acikKimlik: String? = model.durum.sessionId
        return ZStack(alignment: .topLeading) {
            ScrollView(.vertical, showsIndicators: true) {
                LazyVStack(alignment: .leading, spacing: 0) {
                    ForEach(oturumlar, id: \.id) { oturum in
                        SobiSohbetListeSatiri(
                            oturum: oturum,
                            secili: oturum.id == acikKimlik,
                            ac: { model.sohbetiAc(oturum) },
                            sil: { model.silinecek = oturum }
                        )
                    }
                }
                .padding(.bottom, 8)
            }
            if oturumlar.isEmpty {
                Text(Metin.al("sobi_tab_no_history"))
                    .font(Tema.yazi(14))
                    .foregroundColor(SobiSohbetStil.ikinciYazi)
                    .padding(.leading, 16)
                    .padding(.top, 8)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }
}

/// Listedeki bir sohbet: dokununca açılır; uzun basınca ya da sağa kaydırınca silme onayı.
struct SobiSohbetListeSatiri: View {
    let oturum: SobiSohbetOturumu
    let secili: Bool
    let ac: () -> Void
    let sil: () -> Void

    @State private var kayma: CGFloat = 0

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(oturum.title)
                .font(Tema.yazi(15))
                .foregroundColor(SobiSohbetStil.yazi)
                .lineLimit(1)
                .truncationMode(.tail)
            Text(SobiSohbetListeSatiri.zaman(oturum.updatedAt))
                .font(Tema.yazi(12))
                .foregroundColor(SobiSohbetStil.ikinciYazi)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(secili ? SobiSohbetStil.seciliSatir : Color.clear)
        .offset(x: kayma)
        .contentShape(Rectangle())
        .onTapGesture { ac() }
        .onLongPressGesture { sil() }
        .simultaneousGesture(kaydirma)
    }

    /// Sağa kaydırınca satır onaydan önce yerine döner; silinirse liste yenilenince gider (Android ItemTouchHelper).
    private var kaydirma: some Gesture {
        DragGesture(minimumDistance: 20)
            .onChanged { deger in
                let yatay: CGFloat = deger.translation.width
                let dikey: CGFloat = abs(deger.translation.height)
                if yatay > 0 && yatay > dikey {
                    kayma = yatay
                }
            }
            .onEnded { deger in
                let yatay: CGFloat = deger.translation.width
                let dikey: CGFloat = abs(deger.translation.height)
                withAnimation(.easeOut(duration: 0.2)) {
                    kayma = 0
                }
                if yatay > 100 && yatay > dikey {
                    sil()
                }
            }
    }

    /// Android DateUtils.getRelativeTimeSpanString(…, MINUTE_IN_MILLIS): "5 dakika önce"; zaman yoksa boş.
    static func zaman(_ ms: Int64) -> String {
        if ms <= 0 {
            return ""
        }
        let tarih = Date(timeIntervalSince1970: Double(ms) / 1000.0)
        let bicim = RelativeDateTimeFormatter()
        bicim.locale = Metin.yerel
        bicim.unitsStyle = .full
        return bicim.localizedString(for: tarih, relativeTo: Date())
    }
}
