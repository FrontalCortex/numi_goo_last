import Combine
import SwiftUI

// Uygulamanın ana kabuğu: üst durum çubuğu + sekme içeriği + alt gezinme çubuğu.
// Android karşılığı: MainActivity ve res/layout/activity_main.xml.
//
// Sekme → ekran (Android: MainActivity.setupClickListeners):
//   harita    → PartSelectionFragment / MapFragment            → HaritaEkrani
//   profil    → ProfileFragment                                → ProfilEkrani
//   gorevler  → TasksFragment(MODE_MISSIONS): görev listesi, günlük soru kartı, Abaküs kartı
//                                                              → GorevlerEkrani (tek giriş görünümü)
//   magaza    → AbacusCustomizationFragment                    → OzellestirmeEkrani
//   bildirim  → öğrencide SobiChatFragment → SobiSohbetEkrani; öğretmende TeacherClassesFragment → YakindaEkrani
//               ("öğretmene sor" / NotificationFragment: TeacherQuestionsFeature.ENABLED = false)
//   kesfet    → TasksFragment(MODE_CUP): yalnızca Kupa Yolu kartı → KabukKupaYoluSekmesi
//
// Sekmelerin dışarı verdiği geçişler (mağaza, sandık, ders, kupa, rozet ...) yöneticiye
// (Yonetim/UygulamaYoneticisi) iletilir; tam ekranları kök görünüm açar.
@MainActor
struct AnaKabuk: View {
    @ObservedObject var yonetici: UygulamaYoneticisi
    @State private var secili: Sekme = AnaKabuk.baslangicSekmesi

    /// Açılış sekmesi: harita. Yalnızca DEBUG'da `-ekranSekme sobi` kabuğu Sobi sekmesiyle, `-ekranSekme profil` profil
    /// sekmesiyle açar (Codemagic'in Firebase Sobi ve `oku2` açılışları; Firebase/FirebaseTestSenaryosu.swift).
    nonisolated private static var baslangicSekmesi: Sekme {
        #if DEBUG
        let argumanlar: [String] = ProcessInfo.processInfo.arguments
        if let i = argumanlar.firstIndex(of: "-ekranSekme"), i + 1 < argumanlar.count {
            switch argumanlar[i + 1].lowercased() {
            case "sobi":
                return .bildirim
            case "profil":
                return .profil
            default:
                break
            }
        }
        #endif
        return .harita
    }

    /// Enerji servisinde dinleyici yok; üst çubuk yarım dakikada bir yeniden okunur.
    private let saat = Timer.publish(every: 30, on: .main, in: .common).autoconnect()

    init(yonetici: UygulamaYoneticisi) {
        self.yonetici = yonetici
    }

    var body: some View {
        VStack(spacing: 0) {
            ustKisim
            icerik
                // Günlük hedef kutlama şeridi ve seri dondurma bildirimi (Android: streakCelebration, Toast).
                .overlay { seriKatmani }
            altKisim
        }
        // Arka plan çentiğin ve alt ana ekran çizgisinin altına kadar uzanır;
        // içerik güvenli alanın içinde kalır (Android: fitsSystemWindows + sistem çubuğu rengi).
        .background(Color("background_color").ignoresSafeArea())
        // Uygulama sistem temasından bağımsız hep koyudur (Android: Theme.NumiGoo).
        .preferredColorScheme(.dark)
        .environmentObject(yonetici.oturum)
        // Seri yerel verisi oturumdaki hesaba bağlanır, kayıt cevapları uygulanır (Android: refreshStreakUi).
        .onAppear {
            yonetici.seriHesabiniBagla()
            yonetici.oturumuYenile()
        }
        .onChange(of: secili) { _ in
            // Android: sekme seçilince closeBottomSheet() (açık ders paneli kapanır).
            yonetici.haritaModeli.paneliKapat()
            yonetici.oturumuYenile()
        }
        .onReceive(saat) { _ in yonetici.oturumuYenile() }
    }

    // MARK: Üst ve alt çubuk

    /// Üst çubuk ve altındaki çizgi yalnızca harita, kısım seçimi ve Görevler / Kupa Yolu
    /// sekmelerinde (Android: updateCurrencyPanelVisibility + syncCurrencyPanelDivider).
    @ViewBuilder
    private var ustKisim: some View {
        if secili.ustCubukGorunur {
            let nesne: UygulamaYoneticisi = yonetici
            VStack(spacing: 0) {
                KabukUstCubukBaglayici(
                    harita: nesne.haritaModeli,
                    oturum: nesne.oturum,
                    haritaSekmesi: secili == .harita,
                    magazaAc: { nesne.magazaAc() },
                    seriAc: { AnaKabuk.seriEkraniniAc(nesne) }
                )
                KabukAyirici()
            }
            .overlay { KabukKarartma(harita: nesne.haritaModeli, aktif: secili == .harita, kenar: .top) }
        }
    }

    private var altKisim: some View {
        let nesne: UygulamaYoneticisi = yonetici
        return VStack(spacing: 0) {
            KabukAyirici()
            KabukAltCubukBaglayici(
                oturum: nesne.oturum,
                secili: $secili,
                ayniSekmeyeDokunuldu: { sekme in ayniSekme(sekme) }
            )
        }
        .overlay { KabukKarartma(harita: nesne.haritaModeli, aktif: secili == .harita, kenar: .bottom) }
    }

    /// Android: streakContainer → openStreakFragment (Seri/SeriEkrani).
    private static func seriEkraniniAc(_ yonetici: UygulamaYoneticisi) {
        yonetici.seriAc()
    }

    /// Kutlama şeridi yalnızca üst çubuğun göründüğü sekmelerde (Android: currencyPanel görünürken).
    private var seriKatmani: some View {
        let nesne: UygulamaYoneticisi = yonetici
        return SeriKabukKatmani(
            durum: SeriAkisDurumu.ortak,
            seritGorunur: secili.ustCubukGorunur,
            seriAc: { nesne.seriAc() }
        )
    }

    // MARK: Sekme içeriği

    // Harita, sekme değişse de bellekte tutulur (kaydırma konumu kaybolmasın);
    // diğer sekmeler seçilince kurulur.
    private var icerik: some View {
        ZStack {
            HaritaEkrani(model: yonetici.haritaModeli, yerTutucuGoster: false)
                // Geri düğmesini üst çubuk çizer (Android: lessonPartBackButton currencyPanel içinde).
                .environment(\.haritaGeriKabukta, true)
                .opacity(secili == .harita ? 1 : 0)
                .allowsHitTesting(secili == .harita)
                .accessibilityHidden(secili != .harita)
            digerSekme
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .clipped()
    }

    /// Android: R.id.map seçiliyken yeniden dokunulursa ve MapFragment açıksa
    /// popBackStack("part_map") ile kısım seçimine dönülür; diğer sekmelerde bir şey olmaz.
    private func ayniSekme(_ sekme: Sekme) {
        if sekme == .harita && yonetici.haritaModeli.seciliPart != nil {
            yonetici.haritaModeli.kisimSeciminDon()
        }
    }

    @ViewBuilder
    private var digerSekme: some View {
        switch secili {
        case .harita:
            EmptyView()
        case .profil:
            profil
        case .gorevler:
            gorevlerSekmesi
        case .magaza:
            // Android'de 4. sekme mağaza değil abaküs özelleştirmedir (AbacusCustomizationFragment).
            // Sahiplik kayıtları ve kimlik oturumdaki hesaptan (misafirde satın alma paneli açılmaz).
            OzellestirmeEkrani(magazaAc: { yonetici.magazaAc() }, servisler: yonetici.ozellestirmeServisleri)
        case .bildirim:
            KabukSohbetSekmesi(oturum: yonetici.oturum, yonetici: yonetici, haritayaGec: { secili = .harita })
        case .kesfet:
            kupaYoluSekmesi
        }
    }

    private var profil: some View {
        let nesne: UygulamaYoneticisi = yonetici
        return ProfilEkrani(
            kupaAc: { secim in nesne.profilKupasiniAc(secim) },
            rozetlerAc: { nesne.rozetleriAc() },
            magazaAc: { nesne.magazaAc() },
            cikisYapildi: { nesne.cikisYapildi() },
            // Oturum boyunca tek depo: sekme değişince profil değişiklikleri kaybolmaz.
            depo: nesne.profilDeposu
        )
    }

    /// Android: TasksFragment(MODE_MISSIONS) tek listede görevler, günlük soru kartı ve Abaküs
    /// kartı gösterir; iOS'ta üçü de GorevlerEkrani'nın tek kaydırma alanındadır.
    private var gorevlerSekmesi: some View {
        let nesne: UygulamaYoneticisi = yonetici
        var ekran = GorevlerEkrani()
        ekran.sandikAc = { istek in nesne.gorevSandiginiAc(istek) }
        ekran.soruBaslat = { veri in nesne.gunlukSoruyuBaslat(veri) }
        ekran.odulAc = { istek in nesne.gunlukSoruOdulunuAc(istek) }
        ekran.kartSecildi = { kart in nesne.kesfetKartiSecildi(kart) }
        // Günlük soru ödülünden sonra seviye atlayan rozetler (Android: TasksFragment → openBadgeCelebration).
        ekran.rozetGoster = { kuyruk in nesne.rozetKutlamasiniAc(kuyruk, bitti: {}) }
        return ekran
    }

    private var kupaYoluSekmesi: some View {
        let nesne: UygulamaYoneticisi = yonetici
        return KabukKupaYoluSekmesi(sec: { nesne.kesfetKartiSecildi(.kupaYolu) })
    }
}

// Üst çubuğu harita modeline bağlar: geri düğmesi yalnızca harita sekmesinde bir kısım açıkken
// görünür (Android: PartSelectionFragment.openMapForPart -> lessonPartBackButton VISIBLE;
// MainActivity.updateCurrencyPanelVisibility -> MapFragment dışında GONE).
// Ayrı görünüm olmasının nedeni: kabuk yalnızca yöneticiyi gözler, modelin `seciliPart`
// değişikliği burada gözlenmezse üst çubuk yeniden çizilmez.
private struct KabukUstCubukBaglayici: View {
    @ObservedObject var harita: HaritaModeli
    @ObservedObject var oturum: OturumDurumu
    let haritaSekmesi: Bool
    let magazaAc: () -> Void
    let seriAc: () -> Void

    var body: some View {
        let geriGorunur: Bool = haritaSekmesi && harita.seciliPart != nil
        return UstCubuk(
            durum: oturum,
            magazaAc: magazaAc,
            seriAc: seriAc,
            geriGorunur: geriGorunur,
            geri: { harita.kisimSeciminDon() }
        )
    }
}

// Alt çubuğu oturuma bağlar (öğretmende sohbet sekmesinin simgesi Sınıflarım).
private struct KabukAltCubukBaglayici: View {
    @ObservedObject var oturum: OturumDurumu
    @Binding var secili: Sekme
    let ayniSekmeyeDokunuldu: (Sekme) -> Void

    var body: some View {
        AltCubuk(secili: $secili, ogretmen: oturum.ogretmenMi, ayniSekmeyeDokunuldu: ayniSekmeyeDokunuldu)
    }
}

/// Ders paneli açıkken üst ve alt çubuğun (ve telefonun şeritlerinin) karartması; dokununca
/// panel kapanır (Android: LessonAdapter.addChromeDims + dimSystemBars, alfa 0,7).
private struct KabukKarartma: View {
    @ObservedObject var harita: HaritaModeli
    let aktif: Bool
    let kenar: Edge.Set

    var body: some View {
        ZStack {
            if aktif && harita.panel != nil {
                Color.black.opacity(KabukOlculeri.karartma)
                    .ignoresSafeArea(.all, edges: kenar)
                    .contentShape(Rectangle())
                    .onTapGesture { harita.paneliKapat() }
                    .transition(.opacity)
            }
        }
        .animation(.easeOut(duration: 0.18), value: harita.panel?.id)
    }
}

/// Sohbet sekmesi: öğrencide Sobi sohbeti (SobiChatFragment → SobiSohbet/SobiSohbetEkrani; bağlantılar
/// Yonetim/YonetimSobiSohbetAkisi.swift), öğretmende Sınıflarım (TeacherClassesFragment; onay bekleyen öğretmende
/// NotificationFragment; henüz yazılmadı, yer tutucu).
private struct KabukSohbetSekmesi: View {
    @ObservedObject var oturum: OturumDurumu
    let yonetici: UygulamaYoneticisi
    /// Sohbetteki ders düğmesi harita sekmesine geçer (Android openLessonPart: menüde R.id.map seçilir).
    let haritayaGec: () -> Void

    var body: some View {
        if oturum.ogretmenMi {
            YakindaEkrani(sekme: .bildirim, ogretmen: true, androidKarsiligi: "TeacherClassesFragment")
        } else {
            SobiSohbetEkrani(
                model: yonetici.sobiSohbetModeli,
                gecisler: yonetici.sobiSohbetGecisleri(haritayaGec: haritayaGec)
            )
        }
    }
}

/// Kupa Yolu sekmesi (Android: TasksFragment(MODE_CUP) → listede tek kart "cup_path").
/// Kart görünümü GunlukSoru/ klasörünün Kupa Yolu kartıdır; dokununca yönetici Kupa Yolu
/// panelini açar. Boşluklar fragment_tasks.xml ile aynı (yatay 16, üst 8 + kart 10, alt 16 + 10).
struct KabukKupaYoluSekmesi: View {
    let sec: () -> Void

    var body: some View {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(spacing: 20) {
                GunlukSoruKesfetKartGorunumu(tur: .kupaYolu, dokunuldu: sec)
            }
            .padding(.horizontal, 16)
            .padding(.top, 18)
            .padding(.bottom, 26)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color("background_color"))
    }
}
