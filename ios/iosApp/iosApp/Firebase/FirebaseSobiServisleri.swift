import FirebaseAuth
import FirebaseFirestore
import FirebaseFunctions
import Foundation
import Shared

// Firebase kipinin (`-ortam firebase`) Sobi servisleri, Aşama D (ios/docs/FIREBASE_BAGLANTI_PLANI.md, 3.6 ve 7).
// Galeri ve sahte kip değişmez: bu nesneler yalnızca firebase kipinde seçilir (SahteOrtam.sobiSohbetServisi,
// SobiTestOrtak.servis, SobiAnalizHizmetleri.gercek, FirebaseOrtam.yazanlariBagla).
//
// Callable'lar (functions/, istek ve yanıt alanları Android ile birebir; app/src/main/java/com/example/app/):
//   sobiChat           genel: {message, mode:"genel", sessionId?, suggestion?, lang}   ServerSobi.sendGeneral:148-159
//                      ders içi: {message, context, sessionId?, suggestion?, lang}      ServerSobi.send:126-141
//                      → {sessionId, reply, actions, suggestions, fellBack, turnsLeft, remainingToday, freeLimit,
//                         credits, messageIndex, source} | {turnLimitReached} | {unavailable}  sobi/callable.js:120-311
//   sobiSessions       {action:"list"} | {action:"get"|"delete", sessionId}            ServerSobi:81-120, sobi/sessions.js:33-80
//   sobiBalance        (gövde yok) → {plan, freeLimit, freeLeft, credits, monthCount, monthCreditsUsed, extraTestKeys}
//                                                                                      ServerSobi.balance:265-279, sobi/wallet.js:116-130
//   sobiFeedback       {sessionId, messageIndex, value, comment?} | {…, report:true}   ServerSobi:198-215, sobi/feedback.js:41
//   recordSobiLevels   {levels: {kural: seviye}} → {success, levels}                   SobiDailyTest.saveLevels:239-250, index.js:4747
//   startSobiExtraTest {testIndex} → {success, cost, keys, reason}; anahtar yetmezse failed-precondition
//                                                                                      ServerSobi.startExtraTest:286-298, sobi/wallet.js:136-167
//   recordRuleTally    {tally: {kural: {c, w}}, q: {c, w}} → {success, written}; 3 sn sıklık sınırı (resource-exhausted)
//                                                                                      SobiRuleStats.flush:168-204, index.js:4728
//   startSobiExample   (gövde yok) → {paidWith, remainingToday, freeLimit, credits}; hak+kredi yoksa resource-exhausted
//                                                                                      ServerSobi.startExample:305-321, sobi/wallet.js:176-198
//
// Kredi harcayan / yazan çağrılar:
//   sobiChat           model cevabı 1 günlük hak ya da 1 kredi + Anthropic maliyeti; hazır cevap ("krediler" balonu,
//                      öğreticinin hazır açıklaması) ve yedek metin ücretsiz. Her durumda sohbet kaydı yazar.
//   startSobiExample   1 günlük hak ya da 1 kredi (model yok).  startSobiExtraTest: Pro değilse 3 anahtar.
//   sobiFeedback, recordSobiLevels, recordRuleTally, sobiSessions delete: ücretsiz, yazar.
//   sobiBalance        ücretsiz; users/{uid}.sobiCredits gösterim kopyası asıl bakiyeden farklıysa DÜZELTİR (yazar).
//   sobiSessions list/get: ücretsiz, yazmaz.
//
// Hata eşlemesi (Android ServerSobi.isDailyLimit / isRestricted / isNotEnoughKeys):
//   resource-exhausted → SobiSohbetHatasi.dailyLimit, permission-denied → .restricted, diğerleri → .network.
// Zaman aşımı: sobiChat 120 sn (sunucunun timeoutSeconds değeri; Android SDK varsayılanı 70 sn ile çağırıyor).
// Günlüğe mesaj ve cevap METNİ yazılmaz; uzunluklar, sayılar, anahtar adları, hata kodu ve süre yazılır.

/// Sobi çağrılarının ortak yardımcıları.
enum FirebaseSobiCagri {
    /// sobiChat istemci zaman aşımı (sn).
    static let sohbetZamanAsimi: TimeInterval = 120

    /// Functions hata kodu (FunctionsErrorCode ham değeri); Functions hatası değilse nil.
    static func kod(_ hata: Error) -> Int? {
        let ns: NSError = hata as NSError
        return ns.domain == "com.firebase.functions" ? ns.code : nil
    }

    /// resource-exhausted (8) → günlük hak + kredi bitti, permission-denied (7) → kısıtlı, diğerleri → ağ.
    static func sohbetHatasi(_ hata: Error) -> SobiSohbetHatasi {
        switch kod(hata) {
        case .some(8): return SobiSohbetHatasi.dailyLimit
        case .some(7): return SobiSohbetHatasi.restricted
        default: return SobiSohbetHatasi.network
        }
    }

    /// Sunucunun bildirdiği Sobi kredisi ve günlük ücretsiz hak sınırı cüzdana (mağaza, sohbet bakiye satırı).
    /// Android'de üst panel `users.sobiCredits` dinleyicisinden, mağaza `sobiBalance`'tan okur; ikisi aynı değeri
    /// taşır (sunucu kopyayı eşitler).
    @MainActor
    static func cuzdanaYaz(kredi: Int?, sinir: Int?) {
        let servis: MagazaSahteCuzdanServisi = SahteOrtam.ortak.cuzdan
        var yeni: MagazaCuzdan = servis.cuzdan
        if let k = kredi {
            yeni.sobiKredisi = k
        }
        if let s = sinir, s > 0 {
            yeni.sobiUcretsizSinir = s
        }
        if yeni != servis.cuzdan {
            servis.hesabinCuzdaniniYukle(yeni)
        }
    }
}

// MARK: - Sobi sohbeti (Sobi sekmesi, Sobi analiz penceresi, öğreticinin Sobi'si)

/// `SobiSohbetServisi`'nin gerçek uygulaması. Bütün yanıtlar ana iş parçacığında döner.
final class FirebaseSobiSohbetServisi: SobiSohbetServisi {

    /// iOS'ta StoreKit yok: Pro denemesi sunulmaz (sahte servisle aynı).
    var proDenemesiGunu: Int? { return nil }

    // MARK: sobiChat

    func gonder(
        oturumKimligi: String?,
        mesaj: String,
        oneri: String?,
        tamam: @escaping (Result<SobiSohbetYaniti, SobiSohbetServisHatasi>) -> Void
    ) {
        let govde: [String: Any] = SobiSohbetCozucu.shared.generalPayload(
            sessionId: oturumKimligi, message: mesaj, suggestion: oneri, lang: Metin.dil
        )
        sohbet(govde, tur: "genel", mesajUzunlugu: mesaj.count, tamam: tamam)
    }

    func dersIciGonder(
        oturumKimligi: String?,
        mesaj: String,
        oneri: String?,
        baglam: SobiDersIciBaglami,
        tamam: @escaping (Result<SobiSohbetYaniti, SobiSohbetServisHatasi>) -> Void
    ) {
        let govde: [String: Any] = SobiDersIciBaglami.companion.payload(
            sessionId: oturumKimligi, message: mesaj, suggestion: oneri, context: baglam, lang: Metin.dil
        )
        sohbet(govde, tur: "ders içi", mesajUzunlugu: mesaj.count, tamam: tamam)
    }

    private func sohbet(
        _ govde: [String: Any],
        tur: String,
        mesajUzunlugu: Int,
        tamam: @escaping (Result<SobiSohbetYaniti, SobiSohbetServisHatasi>) -> Void
    ) {
        Task { @MainActor in
            let ham: [String: Any]
            do {
                ham = try await FirebaseSobiSohbetServisi.sohbetCagir(govde, tur: tur, mesajUzunlugu: mesajUzunlugu)
            } catch {
                tamam(.failure(SobiSohbetServisHatasi(tur: FirebaseSobiCagri.sohbetHatasi(error))))
                return
            }
            // Android: sessionId yoksa "sobiChat geçersiz yanıt döndü" → hata.
            guard let yanit = SobiSohbetCozucu.shared.reply(data: ham) else {
                FirebaseVeri.yaz("sobi sohbet (\(tur)) geçersiz yanıt: sessionId yok")
                tamam(.failure(SobiSohbetServisHatasi(tur: SobiSohbetHatasi.network)))
                return
            }
            FirebaseSobiCagri.cuzdanaYaz(kredi: FirebaseVeri.tamSayi(ham["credits"]), sinir: FirebaseVeri.tamSayi(ham["freeLimit"]))
            tamam(.success(yanit))
        }
    }

    /// Ham `sobiChat` çağrısı (120 sn): yanıt sözlüğü; günlüğe yalnızca uzunluk ve sayılar.
    /// DEBUG `-testSenaryo sobiMesaj` de bunu kullanır.
    @MainActor
    static func sohbetCagir(_ govde: [String: Any], tur: String, mesajUzunlugu: Int) async throws -> [String: Any] {
        let baslangic: Date = Date()
        do {
            let ham: [String: Any] = try await FirebaseCagri.cagir("sobiChat", govde, zamanAsimi: FirebaseSobiCagri.sohbetZamanAsimi)
            FirebaseVeri.yaz("sobi sohbet (\(tur)) tamam: \(yanitOzeti(ham, mesajUzunlugu: mesajUzunlugu)) \(FirebaseVeri.ms(baslangic)) ms")
            return ham
        } catch {
            let tur2: SobiSohbetHatasi = FirebaseSobiCagri.sohbetHatasi(error)
            FirebaseVeri.yaz("sobi sohbet (\(tur)) HATA → \(tur2.name) mesaj \(mesajUzunlugu) karakter \(FirebaseVeri.ms(baslangic)) ms")
            throw error
        }
    }

    /// Yanıtın metinsiz özeti: cevap uzunluğu, eylem/öneri sayısı, kalan tur, bakiye sayıları, kaynak.
    static func yanitOzeti(_ ham: [String: Any], mesajUzunlugu: Int) -> String {
        let cevap: Int = (ham["reply"] as? String)?.count ?? 0
        let eylem: Int = (ham["actions"] as? [Any])?.count ?? 0
        let oneri: Int = (ham["suggestions"] as? [Any])?.count ?? 0
        func sayi(_ ad: String) -> String {
            if let n = FirebaseVeri.tamSayi(ham[ad]) { return String(n) }
            return "-"
        }
        func mantik(_ ad: String) -> String {
            return ((ham[ad] as? NSNumber)?.boolValue ?? false) ? "evet" : "hayır"
        }
        let kaynak: String = (ham["source"] as? String) ?? "-"
        return "mesaj \(mesajUzunlugu) karakter, cevap \(cevap) karakter, eylem \(eylem), öneri \(oneri), turnsLeft \(sayi("turnsLeft")), "
            + "remainingToday \(sayi("remainingToday"))/\(sayi("freeLimit")), credits \(sayi("credits")), messageIndex \(sayi("messageIndex")), "
            + "source \(kaynak), fellBack \(mantik("fellBack")), unavailable \(mantik("unavailable")), turnLimitReached \(mantik("turnLimitReached"))"
    }

    // MARK: sobiSessions

    func oturumlar(tamam: @escaping ([SobiSohbetOturumu]?) -> Void) {
        Task { @MainActor in
            guard let ham = try? await FirebaseSobiSohbetServisi.oturumListesiCagir() else {
                tamam(nil)
                return
            }
            tamam(SobiSohbetCozucu.shared.sessions(data: ham))
        }
    }

    /// `sobiSessions {action:"list"}` (ücretsiz, yazmaz). Günlüğe sohbet sayısı ve toplam tur.
    @MainActor
    static func oturumListesiCagir() async throws -> [String: Any] {
        let ham: [String: Any] = try await FirebaseCagri.cagir("sobiSessions", ["action": "list"])
        let liste: [Any] = (ham["sessions"] as? [Any]) ?? []
        var tur: Int = 0
        for oge in liste {
            if let satir = oge as? [String: Any] {
                tur += FirebaseVeri.tamSayi(satir["turns"]) ?? 0
            }
        }
        FirebaseVeri.yaz("sobi sohbet listesi: \(liste.count) sohbet, toplam \(tur) tur")
        return ham
    }

    func oturumuYukle(_ kimlik: String, tamam: @escaping ([SobiSohbetKaydi]?) -> Void) {
        Task { @MainActor in
            do {
                let ham: [String: Any] = try await FirebaseCagri.cagir("sobiSessions", ["action": "get", "sessionId": kimlik])
                let kayitlar: [SobiSohbetKaydi] = SobiSohbetCozucu.shared.messages(data: ham)
                FirebaseVeri.yaz("sobi sohbet yüklendi: \(kayitlar.count) satır")
                tamam(kayitlar)
            } catch {
                tamam(nil)
            }
        }
    }

    func oturumuSil(_ kimlik: String, tamam: @escaping (Bool) -> Void) {
        Task { @MainActor in
            do {
                _ = try await FirebaseCagri.cagir("sobiSessions", ["action": "delete", "sessionId": kimlik])
                tamam(true)
            } catch {
                tamam(false)
            }
        }
    }

    // MARK: sobiBalance

    func bakiye(tamam: @escaping (SobiSohbetBakiyesi?) -> Void) {
        #if DEBUG
        if FirebaseTestSenaryosu.sobiBakiyesiKapali {
            // `-testSenaryo sobiOku`: sobiBalance users/{uid}.sobiCredits'i düzeltirken yazabildiği için çağrılmaz.
            FirebaseVeri.yaz("sobi sobiBalance atlandı (sobiOku: yazabilen çağrı)")
            DispatchQueue.main.async { tamam(nil) }
            return
        }
        #endif
        Task { @MainActor in
            do {
                let ham: [String: Any] = try await FirebaseCagri.cagir("sobiBalance", [:])
                let b: SobiSohbetBakiyesi = SobiSohbetCozucu.shared.balance(data: ham)
                FirebaseVeri.yaz("sobi bakiye: plan \(b.plan), freeLeft \(b.freeLeft)/\(b.freeLimit), credits \(b.credits), monthCount \(b.monthCount), extraTestKeys \(b.extraTestKeys)")
                FirebaseSobiCagri.cuzdanaYaz(kredi: Int(b.credits), sinir: Int(b.freeLimit))
                tamam(b)
            } catch {
                tamam(nil)
            }
        }
    }

    // MARK: sobiFeedback (sonuç çocuğa gösterilmez; başarısızlık yalnızca günlükte)

    func oyla(oturumKimligi: String, mesajSirasi: Int, deger: Int, yorum: String?) {
        var govde: [String: Any] = ["sessionId": oturumKimligi, "messageIndex": mesajSirasi, "value": deger]
        if let metin = yorum, !metin.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            govde["comment"] = metin
        }
        Task { @MainActor in
            _ = try? await FirebaseCagri.cagir("sobiFeedback", govde)
        }
    }

    func bildir(oturumKimligi: String, mesajSirasi: Int, yorum: String?) {
        var govde: [String: Any] = ["sessionId": oturumKimligi, "messageIndex": mesajSirasi, "report": true]
        if let metin = yorum, !metin.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            govde["comment"] = metin
        }
        Task { @MainActor in
            _ = try? await FirebaseCagri.cagir("sobiFeedback", govde)
        }
    }
}

// MARK: - Sobi testi

/// `SobiTestVeriServisi`'nin gerçek uygulaması (Android SobiDailyTest.loadStats / saveLevels, SobiTestSheet.pay).
/// Rol ve onay FirebaseOrtam'ın cüzdan dinleyicisinden gelir (`rolUygula`).
final class FirebaseSobiTestServisi: SobiTestVeriServisi {
    static let ortak: FirebaseSobiTestServisi = FirebaseSobiTestServisi()

    private var ogretmen: Bool = false
    private var onayli: Bool = false

    /// Android SobiAccess (rol TEACHER → Sobi yok) ve MainActivity.isApprovedTeacher.
    func rolUygula(rol: String?, ogretmenOnayli: Bool) {
        ogretmen = rol == AuthRules.shared.ROLE_TEACHER
        onayli = ogretmenOnayli
    }

    var kullaniciKimligi: String? { return Auth.auth().currentUser?.uid }

    var proMu: Bool {
        return PlanStatus.shared.isProPlan(plan: SahteOrtam.ortak.cuzdan.cuzdan.plan)
    }

    var onayliOgretmen: Bool { return ogretmen && onayli }

    var sobiAcik: Bool { return !ogretmen }

    var anahtar: Int { return SahteOrtam.ortak.cuzdan.cuzdan.anahtar }

    var proTeklifiUygun: Bool { return !proMu }

    /// `homeworkRuleStats/{uid}` (kural: isSelf okuma; yazım yalnızca sunucu). Belge yoksa boş veri, hata → nil.
    func sunucuVerisiniOku(tamam: @escaping (SobiTestSunucuVerisi?) -> Void) {
        guard let uid = kullaniciKimligi else {
            DispatchQueue.main.async { tamam(nil) }
            return
        }
        Task { @MainActor in
            let veri: [String: Any]?
            do {
                veri = try await FirebaseSobiTestServisi.kuralBelgesiniOku(uid: uid)
            } catch {
                tamam(nil)
                return
            }
            let puanlar: [SobiTestPlanner.RuleScore] = SobiDailyTest.shared.scoresOf(data: veri)
            let seviyeler: [String: Int] = SobiTestOrtak.sozluk(SobiDailyTest.shared.levelsOf(data: veri))
            tamam(SobiTestSunucuVerisi(puanlar: puanlar, seviyeler: seviyeler))
        }
    }

    /// Belgeyi okur (yoksa nil); günlüğe var/yok ve alan adları. DEBUG `-testSenaryo sobiOku` de kullanır.
    @MainActor
    static func kuralBelgesiniOku(uid: String) async throws -> [String: Any]? {
        let baslangic: Date = Date()
        do {
            let anlik: DocumentSnapshot = try await Firestore.firestore().collection("homeworkRuleStats").document(uid).getDocument()
            guard anlik.exists, let ham = anlik.data() else {
                FirebaseVeri.yaz("sobi homeworkRuleStats okundu: yok \(FirebaseVeri.ms(baslangic)) ms")
                return nil
            }
            let veri: [String: Any] = FirebaseVeri.duzlestir(ham)
            FirebaseVeri.yaz("sobi homeworkRuleStats okundu: var, \(FirebaseVeri.alanAdlari(veri)) \(FirebaseVeri.ms(baslangic)) ms")
            return veri
        } catch {
            FirebaseVeri.yaz("sobi homeworkRuleStats HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            throw error
        }
    }

    /// `recordSobiLevels {levels}` (Android: başarısızlık yalnızca günlükte; seviye cihazda kalır, sonraki okumada
    /// SobiDailyTest.unsentLevels ile yeniden gider).
    func seviyeleriGonder(_ seviyeler: [String: Int]) {
        guard kullaniciKimligi != nil, !seviyeler.isEmpty else { return }
        Task { @MainActor in
            _ = try? await FirebaseCagri.cagir("recordSobiLevels", ["levels": seviyeler])
        }
    }

    /// `startSobiExtraTest {testIndex}`: anahtar bedelini sunucu düşer (Pro, onaylı öğretmen ve aynı sıra ücretsiz).
    /// Kalan anahtar hemen cüzdana (Android UserWalletFirestore.cacheKeys); canlı dinleyici de getirir.
    func ekTestiBaslat(sira: Int, tamam: @escaping (SobiTestEkTestSonucu) -> Void) {
        Task { @MainActor in
            do {
                let ham: [String: Any] = try await FirebaseCagri.cagir("startSobiExtraTest", ["testIndex": sira])
                let cuzdan: MagazaSahteCuzdanServisi = SahteOrtam.ortak.cuzdan
                let kalan: Int = FirebaseVeri.tamSayi(ham["keys"]) ?? cuzdan.cuzdan.anahtar
                let bedel: Int = FirebaseVeri.tamSayi(ham["cost"]) ?? 0
                FirebaseVeri.yaz("sobi ek test: sıra \(sira), bedel \(bedel) anahtar, neden \((ham["reason"] as? String) ?? "-")")
                if kalan != cuzdan.cuzdan.anahtar {
                    cuzdan.sunucuDegistirdi(altinFarki: 0, anahtarFarki: kalan - cuzdan.cuzdan.anahtar, sobiFarki: 0)
                }
                tamam(.tamam(kalanAnahtar: kalan))
            } catch {
                // Android ServerSobi.isNotEnoughKeys: failed-precondition (9).
                tamam(FirebaseSobiCagri.kod(error) == 9 ? .anahtarYetmedi : .agHatasi)
            }
        }
    }
}

// MARK: - Kural sayımı (recordRuleTally)

/// Android SobiRuleStats.scheduleFlush / flush: son kayıttan FLUSH_DELAY_MS (4 sn) sonra bekleyen sayım gönderilir;
/// başarılıysa gönderilen kadarı düşülür, sınıra (SEND_MAX) değen varsa kalan da gönderilir; başarısızsa sayım bekler
/// (sonraki kayıtla yeniden). Bekleyen sayım ortak koddaki SobiRuleStatsStore'da (SahteSobiAnalizKuralDeposu.ortak).
final class FirebaseKuralSayaci {
    static let ortak: FirebaseKuralSayaci = FirebaseKuralSayaci()

    private var bekleyen: DispatchWorkItem? = nil
    private var gonderiliyor: Bool = false

    func zamanla(_ depo: SobiRuleStatsStore) {
        bekleyen?.cancel()
        let parca = DispatchWorkItem { [weak self] in
            Task { @MainActor in
                await self?.gonder(depo)
            }
        }
        bekleyen = parca
        let gecikme: Double = Double(SobiRuleStats.shared.FLUSH_DELAY_MS) / 1000.0
        DispatchQueue.main.asyncAfter(deadline: .now() + gecikme, execute: parca)
    }

    func birak() {
        bekleyen?.cancel()
        bekleyen = nil
    }

    @MainActor
    private func gonder(_ depo: SobiRuleStatsStore) async {
        guard !gonderiliyor, Auth.auth().currentUser != nil, let yuk = depo.pendingTally() else { return }
        gonderiliyor = true
        let govde: [String: Any] = [
            "tally": yuk.tally,
            "q": ["c": Int(yuk.questionCorrect), "w": Int(yuk.questionWrong)],
        ]
        do {
            _ = try await FirebaseCagri.cagir(SobiRuleStats.shared.FUNCTION_NAME, govde)
            depo.markSent(payload: yuk)
            gonderiliyor = false
            FirebaseVeri.yaz("sobi kural sayımı gönderildi: \(yuk.tally.count) kural")
            if yuk.hasMore {
                zamanla(depo)
            }
        } catch {
            gonderiliyor = false
        }
    }
}

// MARK: - Sobi analizinde yeni örnek (startSobiExample)

/// Android MistakeReviewDialog.payForExample: oturum yoksa ücretsiz; varsa 1 günlük hak ya da 1 kredi. Bakiye
/// cüzdana yazılır (Android showBalance). Hak ve kredi bitince (resource-exhausted) örnek açılmaz.
final class FirebaseSobiOrnekOdemesi: SobiAnalizOrnekOdemesi {
    func ornekIcinOde(_ tamam: @escaping (Bool) -> Void) {
        guard Auth.auth().currentUser != nil else {
            tamam(true)
            return
        }
        Task { @MainActor in
            do {
                let ham: [String: Any] = try await FirebaseCagri.cagir("startSobiExample", [:])
                FirebaseVeri.yaz("sobi örnek ödendi: \((ham["paidWith"] as? String) ?? "-"), remainingToday \(FirebaseVeri.tamSayi(ham["remainingToday"]) ?? -1)")
                FirebaseSobiCagri.cuzdanaYaz(kredi: FirebaseVeri.tamSayi(ham["credits"]), sinir: FirebaseVeri.tamSayi(ham["freeLimit"]))
                // Android payForExample → logSobiExample(paidWith); ServerSobi varsayılanı "none".
                UygulamaOlcumu.sobiOrnegi(odeme: (ham["paidWith"] as? String) ?? "none")
                tamam(true)
            } catch {
                if FirebaseSobiCagri.kod(error) == 8 {
                    // Android ServerSobi.isDailyLimit → logSobiLimit(SOBI_SCREEN_LESSON).
                    UygulamaOlcumu.sobiSiniri(ekran: "lesson")
                    FirebaseSobiCagri.cuzdanaYaz(kredi: 0, sinir: nil)
                }
                tamam(false)
            }
        }
    }
}
