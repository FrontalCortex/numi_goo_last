import FirebaseAuth
import FirebaseFirestore
import Foundation
import Shared

// Aşama C otomatik doğrulaması (yalnızca DEBUG): `-ortam firebase -testEposta … -testSifre … -testSenaryo ders1`
// (ios/docs/FIREBASE_BAGLANTI_PLANI.md, bölüm 7; codemagic.yaml senaryo açılışı).
//
// Otomatik girişten ve okumalardan SONRA kısım 1'in ilk dersinin ("p1_i01…", liste sırası 1) sonuç akışını arayüze
// dokunmadan, uygulamanın gerçek ders-sonu kod yolundan geçirir:
//   1. can:        UygulamaYoneticisi.dersIcinEnerjiHarca (Android LessonAdapter.spendLessonEnergyThen → spendEnergy;
//                  Pro/sonsuz canda çağrı yok)
//   2. ders sonu:  abakusDersiBitti (%100 başarı, ders puanı 500) → sonuç ekranı → sonucDevam ("Devam et")
//                  → Android LessonResult.claim: ders bitmemişse ChestFragment (updateMapProgress → lessonProgress,
//                  lessonSuccessRateState, gerekirse lessonMilestones, missionProgress) + sandık ekranı (openChest
//                  ekran açılınca kendiliğinden çağrılır); ders zaten bitmişse SKIP_TO_MAP (tekrar oynama, yazım yok)
//   3. seri:       seri.esitle → submitStreakDay (gönderilecek gün/günlük bildirim yoksa çağrı yok)
// Her adım "[sorobit] firebase senaryo …" satırı yazar; yazımların kendileri "[sorobit] firebase lessonProgress …",
// "callable openChest …" gibi satırlardır (belge yolu kalıbı uid'siz, alan adları, sonuç kodu, süre).
//
// İdempotent: her derlemede yeniden çalışınca Android'de aynı dersi yeniden bitirmenin yaptığını yapar (1. çalışma
// 1. adımı, 2. çalışma 2. adımı ve dersi bitirir, sonrakiler tekrar oynamadır). Ders ilerlemesi okunamadıysa hiçbir
// şey yazmadan durur.
//
// Aşama D (Sobi), aynı yerden:
//   `-testSenaryo sobiOku`   yalnızca ücretsiz ve yazmayan okumalar (sobiSessions list, homeworkRuleStats); sobiBalance
//                            bu açılışta hiç çağrılmaz (yazabilir). Codemagic `-ekranSekme sobi` ile açar.
//   `-testSenaryo sobiMesaj` TEK Sobi mesajı (kredi/hak harcar, Anthropic maliyeti; `-sobiHazir` ile ücretsiz hazır
//                            cevap). Yalnızca kullanıcı onayıyla; codemagic.yaml'da YOK.
// Satırlar "[sorobit] firebase sobi …".
//
// Aşama C2: `-testSenaryo oku2` (Codemagic `-ekranSekme profil` ile) yalnızca OKUYAN yeni yollar (kupa geçmişi, lider tablosu,
// günlük soru durumu, kendi publicProfiles belgesi, avatar); satırlar "[sorobit] firebase oku2 …". Her senaryo açılışında
// C2'nin yazan yolları kapalıdır (FirebaseC2.senaryodaKapali; ders1'in rozet sayaçları da) ve hesap silme hiç çalışmaz.
//
// Aşama F: `-testSenaryo girisOku` (test hesabı argümanları OLMADAN) OTURUMSUZ açılır: kalıcı Auth oturumu yalnızca
// yerelde kapatılır (sunucuya yazım yok), öğrenci giriş ekranı açılır, Google yapılandırması (istemci kimliği, URL şeması)
// ve tek bir YAZMAYAN çağrı (`checkEmailRegistered`, var olmayan bir .test adresiyle; functions/index.js:99-119 yalnızca
// `users where email ==` okur) günlüğe yazılır. sendStudentVerificationCode ve Google girişi otomatik ÇAĞRILMAZ.
// Satırlar "[sorobit] firebase giris …".
#if DEBUG
enum FirebaseTestSenaryosu {
    /// `-testSenaryo <ad>` değeri.
    static var istenen: String? {
        let argumanlar: [String] = ProcessInfo.processInfo.arguments
        guard let i = argumanlar.firstIndex(of: "-testSenaryo"), i + 1 < argumanlar.count else { return nil }
        return argumanlar[i + 1].trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    private static var calisti: Bool = false

    /// `-testSenaryo sobiOku`: `sobiBalance` hiçbir yerden çağrılmaz (Sobi sekmesi açılınca da). Sunucu bu çağrıda
    /// `users/{uid}.sobiCredits` gösterim kopyası asıl bakiyeden farklıysa onu düzeltiyor (functions/sobi/wallet.js:126-128),
    /// yani yazabilen bir çağrı; senaryo yalnızca yazmayanları dener.
    static var sobiBakiyesiKapali: Bool {
        return istenen == "sobioku"
    }

    /// FirebaseOrtam hesap bağlanınca çağırır: `sobiOku` ders ilerlemesi okumalarını beklemez (Codemagic 25 sn
    /// bekliyor); cüzdan dinleyicisinin ilk değeri gelsin diye 3 sn sonra bir kez başlar.
    @MainActor
    static func hesapBaglandi() {
        guard istenen == "sobioku", !calisti else { return }
        calisti = true
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 3_000_000_000)
            await sobiOku()
        }
    }

    /// FirebaseOrtam okumaları bitirince çağırır; senaryo istenmişse bir kez başlatır.
    @MainActor
    static func okumalarBitti(yonetici: UygulamaYoneticisi, ilerlemeOkundu: Bool) {
        guard let ad = istenen, ad != "sobioku", ad != "girisoku", !calisti else { return }
        calisti = true
        if ad == "sobimesaj" {
            Task { @MainActor in
                await sobiMesaj()
            }
            return
        }
        if ad == "oku2" {
            Task { @MainActor in
                await oku2()
            }
            return
        }
        guard ad == "ders1" else {
            FirebaseVeri.yaz("senaryo bilinmiyor: \(ad)")
            return
        }
        guard ilerlemeOkundu else {
            FirebaseVeri.yaz("senaryo ders1 İPTAL: ders ilerlemesi buluttan okunamadı (hiçbir şey yazılmadı)")
            return
        }
        Task { @MainActor [weak yonetici] in
            // Kabuk ve harita otursun (yazımlar sırayla günlüğe düşsün).
            try? await Task.sleep(nanoseconds: 1_500_000_000)
            yonetici?.firebaseDers1Senaryosu()
        }
    }

    // MARK: Aşama D — Sobi

    /// `-testSenaryo sobiOku` (Codemagic'te `-ekranSekme sobi` ile): yalnızca ÜCRETSİZ ve YAZMAYAN okumalar.
    ///   - `sobiSessions {action:"list"}` (functions/sobi/sessions.js:39-49: where + select + get; yazım yok, kredi yok)
    ///   - `homeworkRuleStats/{uid}` Firestore okuması (Sobi testinin kural başarısı; kural: isSelf okuma)
    ///   - cüzdandaki Sobi kredisi (`users/{uid}.sobiCredits` gösterim kopyası, dinleyiciden) ve plandan günlük sınır
    /// `sobiBalance` ÇAĞRILMAZ (yukarıda `sobiBalance` notu). Sobi'ye mesaj gönderilmez.
    @MainActor
    private static func sobiOku() async {
        let baslangic: Date = Date()
        FirebaseVeri.yaz("sobi senaryo sobiOku başladı (yalnızca ücretsiz ve yazmayan çağrılar; sobiBalance ve sobiChat yok)")
        guard let uid = Auth.auth().currentUser?.uid else {
            FirebaseVeri.yaz("sobi senaryo sobiOku İPTAL: oturum yok")
            return
        }
        do {
            let ham: [String: Any] = try await FirebaseSobiSohbetServisi.oturumListesiCagir()
            let liste: [SobiSohbetOturumu] = SobiSohbetCozucu.shared.sessions(data: ham)
            let enYeni: Int64 = liste.map { $0.updatedAt }.max() ?? 0
            let yas: String = enYeni > 0 ? "\((GirisYerelDepo.simdiMs() - enYeni) / 60_000) dk önce" : "-"
            FirebaseVeri.yaz("sobi senaryo sobiSessions list: \(liste.count) sohbet çözüldü, en yeni \(yas)")
        } catch {
            FirebaseVeri.yaz("sobi senaryo sobiSessions list HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
        }
        do {
            let belge: [String: Any]? = try await FirebaseSobiTestServisi.kuralBelgesiniOku(uid: uid)
            let puan: Int = SobiDailyTest.shared.scoresOf(data: belge).count
            let seviye: Int = SobiDailyTest.shared.levelsOf(data: belge).count
            FirebaseVeri.yaz("sobi senaryo homeworkRuleStats: \(puan) kural puanı, \(seviye) kural seviyesi")
        } catch {
            // Hata satırını kuralBelgesiniOku yazdı.
        }
        let cuzdan: MagazaCuzdan = SahteOrtam.ortak.cuzdan.cuzdan
        let kredi: String = cuzdan.sobiKredisi.map { String($0) } ?? "-"
        FirebaseVeri.yaz("sobi senaryo kredi (users.sobiCredits kopyası): \(kredi), plan \(cuzdan.plan), günlük ücretsiz sınır \(cuzdan.sobiUcretsizSinir)")
        FirebaseVeri.yaz("sobi senaryo sobiBalance ÇAĞRILMADI: users.sobiCredits farklıysa yazıyor (functions/sobi/wallet.js:126-128)")
        FirebaseVeri.yaz("sobi senaryo sobiOku bitti \(FirebaseVeri.ms(baslangic)) ms")
    }

    /// `-testSenaryo sobiMesaj` — YALNIZCA KULLANICI ONAYIYLA (codemagic.yaml'da yok). Sobi'ye TEK genel mesaj
    /// gönderir (`sobiChat`, mode "genel", yeni sohbet): model cevabı 1 günlük hak ya da 1 Sobi kredisi harcar ve
    /// Anthropic maliyeti vardır; sohbet kaydı `sobiChats/{uid}/sessions` altına yazılır. `-sobiHazir` verilirse
    /// "Krediler nasıl çalışır?" balonu (`suggestion: "krediler"`) gider: sunucu modelsiz hazır cevap döner, hak ve
    /// kredi düşmez, Anthropic çağrısı yok (sohbet kaydı yine yazılır). Ardından sohbet listesi okunur.
    /// Günlüğe mesaj/cevap metni yazılmaz: uzunluklar, turnsLeft, bakiye sayıları, source.
    @MainActor
    private static func sobiMesaj() async {
        let baslangic: Date = Date()
        let hazir: Bool = ProcessInfo.processInfo.arguments.contains("-sobiHazir")
        FirebaseVeri.yaz("sobi senaryo sobiMesaj başladı (\(hazir ? "hazır cevap, ücretsiz" : "model cevabı, hak/kredi harcar"))")
        guard Auth.auth().currentUser != nil else {
            FirebaseVeri.yaz("sobi senaryo sobiMesaj İPTAL: oturum yok")
            return
        }
        let ingilizce: Bool = Metin.dil != "tr"
        let mesaj: String
        if hazir {
            mesaj = ingilizce ? "How do credits work?" : "Krediler nasıl çalışır?"
        } else {
            mesaj = ingilizce ? "How do I show 7 on the abacus?" : "Abaküste 7'yi nasıl gösteririm?"
        }
        let oneri: String? = hazir ? SobiSohbetKurallari.shared.KEY_CREDITS : nil
        let govde: [String: Any] = SobiSohbetCozucu.shared.generalPayload(
            sessionId: nil, message: mesaj, suggestion: oneri, lang: Metin.dil
        )
        do {
            let ham: [String: Any] = try await FirebaseSobiSohbetServisi.sohbetCagir(govde, tur: "genel", mesajUzunlugu: mesaj.count)
            let cozuldu: Bool = SobiSohbetCozucu.shared.reply(data: ham) != nil
            FirebaseVeri.yaz("sobi senaryo sobiChat yanıtı çözüldü: \(cozuldu)")
            FirebaseSobiCagri.cuzdanaYaz(kredi: FirebaseVeri.tamSayi(ham["credits"]), sinir: FirebaseVeri.tamSayi(ham["freeLimit"]))
        } catch {
            FirebaseVeri.yaz("sobi senaryo sobiChat HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
        }
        _ = try? await FirebaseSobiSohbetServisi.oturumListesiCagir()
        FirebaseVeri.yaz("sobi senaryo sobiMesaj bitti \(FirebaseVeri.ms(baslangic)) ms")
    }

    // MARK: Aşama C2 — yalnızca okuyan yeni yollar

    /// `-testSenaryo oku2` (Codemagic'te `-ekranSekme profil` ile): okumalardan sonra Aşama C2'nin YALNIZCA OKUYAN yeni
    /// yolları sırayla denenir; hiçbir şey yazılmaz (C2'nin yazan yolları senaryo açılışında zaten kapalı:
    /// FirebaseC2.senaryodaKapali; günlük soru durumu oluşturmasız okunur). Profil sekmesi açık olduğu için profil
    /// deposunun kendi okumaları (users, tamamlama yüzdesi, rozet, kupa, abaküs) da aynı günlükte görünür.
    /// Satırlar "[sorobit] firebase oku2 …" (+ servislerin kendi satırları); değer yazılmaz (var/yok, sayılar, alan adları).
    @MainActor
    private static func oku2() async {
        let baslangic: Date = Date()
        FirebaseVeri.yaz("oku2 başladı (yalnızca okuma: kupa geçmişi, lider tablosu, günlük soru, publicProfiles, avatar)")
        guard let uid = Auth.auth().currentUser?.uid else {
            FirebaseVeri.yaz("oku2 İPTAL: oturum yok")
            return
        }
        // 1) Kupa geçmişi (users/{uid}/cupHistory) — toplama yolu.
        let gecmis = FirebaseKupaGecmisDeposu()
        let gunler: [KupaGecmisKaydi] = await withCheckedContinuation { (devam: CheckedContinuation<[KupaGecmisKaydi], Never>) in
            gecmis.gecmisiGetir(kullaniciKimligi: uid, alan: "addition_abacus_cup", baslangicKimligi: "") { devam.resume(returning: $0) }
        }
        FirebaseVeri.yaz("oku2 kupa geçmişi (addition_abacus_cup): \(gunler.count) gün")

        // 2) Lider tablosu: kısım 1'in ilk sandık dersi, güncel sezon; ilk değer gelince dinleyici kaldırılır.
        let liste: [LessonItem] = GlobalLessonData.shared.createLessonItems(partId: 1)
        if let sandik = liste.first(where: { $0.type == LessonItem.companion.TYPE_CHEST }) {
            let sezon: Int = Int(SeasonClock.shared.currentSeason(nowUtcMs: SeasonClock.shared.nowUtcMs()))
            let lider = FirebaseLiderlikDeposu()
            let tutamak: FirebaseKutu<KupaDinlemeTutamagi?> = FirebaseKutu(nil)
            let satir: Int = await withCheckedContinuation { (devam: CheckedContinuation<Int, Never>) in
                let bitti: FirebaseKutu<Bool> = FirebaseKutu(false)
                tutamak.deger = lider.dinle(
                    partId: 1, dersAnahtari: sandik.stableId, sezon: sezon,
                    guncelle: { kayitlar in
                        if bitti.deger { return }
                        bitti.deger = true
                        devam.resume(returning: kayitlar.count)
                    },
                    hata: { _, yetki in
                        if bitti.deger { return }
                        bitti.deger = true
                        FirebaseVeri.yaz("oku2 lider tablosu hata (yetki: \(yetki))")
                        devam.resume(returning: -1)
                    }
                )
            }
            tutamak.deger?.iptalEt()
            FirebaseVeri.yaz("oku2 lider tablosu kısım 1 \(sandik.stableId) sezon \(sezon): \(satir) satır")
        } else {
            FirebaseVeri.yaz("oku2 lider tablosu: kısım 1'de sandık dersi yok")
        }

        // 3) Günlük soru durumu (users/{uid}/dailyQuestion/current; oluşturma yok) ve oynanacak sorunun başarı oranı.
        let meydanOkuma: DailyQuestionChallenge? = await withCheckedContinuation {
            (devam: CheckedContinuation<DailyQuestionChallenge?, Never>) in
            FirebaseGunlukSoruDeposu.ortak.durumuOku { devam.resume(returning: $0) }
        }
        if let bulunan = meydanOkuma {
            FirebaseVeri.yaz("oku2 günlük soru: var, \(bulunan.questions.count) soru, çözülen \(bulunan.solvedCount), ödül alındı \(bulunan.rewardClaimed), devam bekliyor \(bulunan.pendingContinueSlotIndex != nil)")
            if let yuva = bulunan.slotForPlay(), let zorluk = DailyQuestionRepository.shared.difficultyKey(difficulty: yuva.difficulty) {
                let oran: Int? = await withCheckedContinuation { (devam: CheckedContinuation<Int?, Never>) in
                    FirebaseGunlukSoruDeposu.basariOraniniOku(yuva: yuva, zorluk: zorluk) { devam.resume(returning: $0) }
                }
                FirebaseVeri.yaz("oku2 günlük soru başarı oranı (\(zorluk)): \(oran == nil ? "yok" : "var")")
            }
        } else {
            FirebaseVeri.yaz("oku2 günlük soru: bu dönem için yok (oluşturulmadı)")
        }

        // 4) Kendi publicProfiles belgesi (mirrorPublicProfile'ın aynası).
        do {
            let anlik: DocumentSnapshot = try await Firestore.firestore()
                .collection(FollowRules.shared.COLLECTION_PUBLIC_PROFILES).document(uid).getDocument()
            if anlik.exists, let ham = anlik.data() {
                let veri: [String: Any] = FirebaseVeri.duzlestir(ham)
                let takipci: Int = (veri["followersCount"] as? NSNumber)?.intValue ?? 0
                let takip: Int = (veri["followingCount"] as? NSNumber)?.intValue ?? 0
                FirebaseVeri.yaz("oku2 publicProfiles kendi: var, \(FirebaseVeri.alanAdlari(veri)), takipçi \(takipci), takip \(takip)")
            } else {
                FirebaseVeri.yaz("oku2 publicProfiles kendi: yok")
            }
        } catch {
            FirebaseVeri.yaz("oku2 publicProfiles HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
        }

        // 5) Avatar (users/{uid}.avatarConfig; cüzdan dinleyicisinin belgesinden) ve toplam süre alanı.
        let belge: [String: Any]? = FirebaseOrtam.ortak.kimlik.belge
        let avatar: String? = belge?[AvatarRules.shared.FIRESTORE_FIELD] as? String
        let cozulur: Bool = avatar.map { AvatarRules.shared.hasAvatar(encoded: $0) } ?? false
        FirebaseVeri.yaz("oku2 avatar: \(avatar == nil ? "yok" : "var (uzunluk \(avatar?.count ?? 0), geçerli \(cozulur))"), totalTimeSpent \(belge?["totalTimeSpent"] == nil ? "yok" : "var")")
        FirebaseVeri.yaz("oku2 bitti \(FirebaseVeri.ms(baslangic)) ms")
    }
}

extension UygulamaYoneticisi {
    @MainActor
    func firebaseDers1Senaryosu() {
        let baslangic: Date = Date()
        FirebaseVeri.yaz("senaryo ders1 başladı")
        guard asama == .kabuk else {
            FirebaseVeri.yaz("senaryo ders1 İPTAL: kabuk açık değil")
            return
        }
        let partId: Int32 = 1
        ilerleme.bellegeYukle(partId: partId)
        guard let oge = ilerleme.dersOgesi(sira: 1), oge.type == LessonItem.companion.TYPE_LESSON else {
            FirebaseVeri.yaz("senaryo ders1 İPTAL: kısım 1, sıra 1'de ders yok")
            return
        }
        let sira: Int32 = ilerleme.haritaSirasi(oge, listeSirasi: 1)
        FirebaseVeri.yaz("senaryo ders1 önce: \(oge.stableId) adım \(oge.currentStep)/\(oge.stepCount), bitti \(oge.stepIsFinish), açık \(oge.isCompleted)")

        // 1) Can (Android: panelin Başla düğmesi).
        let enerji: MagazaEnerjiDurumu = MagazaBagimliliklar.sahte.enerji.durum()
        FirebaseVeri.yaz("senaryo adım 1 can: sonsuz \(enerji.sonsuz), can \(enerji.enerji)/\(enerji.azami)")
        dersIcinEnerjiHarca { [weak self] verildi in
            FirebaseVeri.yaz("senaryo adım 1 sonuç: ders açılabilir \(verildi)")
            guard verildi, let ben = self else {
                FirebaseVeri.yaz("senaryo ders1 durdu: can yok (mağaza açıldı)")
                return
            }
            ben.senaryoDersiniBitir(partId: partId, sira: sira, baslangic: baslangic)
        }
    }

    /// 2) Ders bitti: %100 başarı. Sonuç ekranı açılır, 1 sn sonra "Devam et" (sonucDevam) işlenir.
    private func senaryoDersiniBitir(partId: Int32, sira: Int32, baslangic: Date) {
        ilerleme.bellegeYukle(partId: partId)
        guard let oge = ilerleme.dersOgesi(sira: sira),
              let dersBaslangici = AbakusDersBaslangici.dersOgesinden(oge, partId: Int(partId), haritaSirasi: Int(sira)) else {
            FirebaseVeri.yaz("senaryo ders1 İPTAL: ders başlangıcı kurulamadı")
            return
        }
        let soruSayisi: Int = 10
        let oran: Float = LessonResultLogic.shared.successRate(correctAnswers: Int32(soruSayisi), totalQuestions: Int32(soruSayisi))
        let puan: Int = Int(LessonResultLogic.shared.lessonScore(successRate: oran))
        let sonuc = AbakusDersSonucu(
            partId: Int(partId),
            haritaSirasi: Int(sira),
            dersTuru: Int(oge.type),
            yonlendirme: .dersSonucu,
            dogruSayisi: soruSayisi,
            soruSayisi: soruSayisi,
            basariOrani: oran,
            dersPuani: puan,
            sure: "0:00",
            saniye: 0,
            enKotuKupaSuresi: 0,
            carpan: 1,
            toplamPuan: puan
        )
        let oncekiBitti: Bool = oge.stepIsFinish
        // Katman kimliği 0 hiç kullanılmaz: sonuç ekranı yığına eklenir (ders ekranı açılmadan).
        abakusDersiBitti(sonuc, baslangic: dersBaslangici, katman: 0)
        guard let ust = katmanlar.last, case .sonuc(let girdi, let baglam) = ust.ekran else {
            FirebaseVeri.yaz("senaryo ders1 İPTAL: sonuç ekranı açılmadı")
            return
        }
        FirebaseVeri.yaz("senaryo adım 2 sonuç ekranı: başarı \(Int(oran)), puan \(puan); beklenen dal \(oncekiBitti ? "SKIP_TO_MAP (tekrar)" : "sandık")")
        let katmanNo: Int = ust.id
        Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 1_000_000_000)
            guard let ben = self else { return }
            ben.sonucDevam(girdi, baglam: baglam, katman: katmanNo)
            ben.ilerleme.bellegeYukle(partId: partId)
            if let sonra = ben.ilerleme.dersOgesi(sira: sira) {
                FirebaseVeri.yaz("senaryo adım 2 sonra: adım \(sonra.currentStep)/\(sonra.stepCount), bitti \(sonra.stepIsFinish)")
            }
            var sandikAcik: Bool = false
            if let son = ben.katmanlar.last, case .sandik = son.ekran {
                sandikAcik = true
            }
            FirebaseVeri.yaz("senaryo adım 2 sandık ekranı açık: \(sandikAcik) (açıksa openChest ekranın açılışında çağrılır)")
            ben.senaryoSerisiniGonder(baslangic: baslangic)
        }
    }

    /// 3) Seri: gönderilecek gün ya da günlük bildirim varsa submitStreakDay.
    private func senaryoSerisiniGonder(baslangic: Date) {
        FirebaseVeri.yaz("senaryo adım 3 seri eşitlemesi istendi")
        seri.esitle { [weak self] in
            let gun: Int = Int(self?.seri.durum().current ?? 0)
            FirebaseVeri.yaz("senaryo adım 3 seri: güncel seri \(gun) gün")
            FirebaseVeri.yaz("senaryo ders1 bitti \(FirebaseVeri.ms(baslangic)) ms")
        }
    }
}

// MARK: - Aşama F — giriş ekranı (oturumsuz)

extension FirebaseTestSenaryosu {
    /// `checkEmailRegistered` için kullanılan adres: .test alan adı ayrılmış (RFC 2606), hiçbir hesapta olamaz.
    /// Günlüğe yazılmaz.
    private static let denemeEpostasi: String = "ios.giris.oku@sorobit.test"

    /// Firebase kipinde `-testSenaryo girisOku` istendi mi (GirisModeli açılış yönlendirmesi bunu sorar).
    static var girisEkraniZorlanir: Bool {
        return UygulamaOrtami.secili == .firebase && istenen == "girisoku"
    }

    /// UygulamaOrtami.baslat (FirebaseApp.configure sonrası): önceki açılışlardan kalan kalıcı oturum yalnızca YEREL
    /// olarak kapatılır (Auth.signOut sunucuya yazmaz); senaryo oturumsuz çalışsın.
    static func acilistaHazirla() {
        guard girisEkraniZorlanir else { return }
        let vardi: Bool = Auth.auth().currentUser != nil
        do {
            try Auth.auth().signOut()
        } catch {
            FirebaseVeri.yaz("giris senaryo girisOku: yerel çıkış HATA \(FirebaseVeri.hataKodu(error, ayrinti: false))")
        }
        FirebaseVeri.yaz("giris senaryo girisOku başladı (kalıcı oturum \(vardi ? "vardı, yerelde kapatıldı" : "yoktu"))")
    }

    /// Öğrenci giriş ekranı açıldıktan sonra bir kez: durum satırları + yazmayan tek çağrı.
    @MainActor
    static func girisEkraniAcildi(servis: KimlikServisi) async {
        guard !calisti else { return }
        calisti = true
        let baslangic: Date = Date()
        let oturumYok: Bool = Auth.auth().currentUser == nil && servis.mevcutOturum == nil
        let firebaseServisi: Bool = servis is FirebaseKimlikServisi
        FirebaseVeri.yaz("giris senaryo: öğrenci giriş ekranı açıldı (firebase kimlik servisi \(firebaseServisi), oturum yok \(oturumYok))")
        let istemci: Bool = FirebaseGoogleGirisi.istemciKimligi != nil
        let sema: Bool = FirebaseGoogleGirisi.urlSemasiKayitli
        FirebaseVeri.yaz("giris senaryo: Google istemci kimliği \(istemci ? "var" : "YOK"), REVERSED_CLIENT_ID URL şeması \(sema ? "kayıtlı" : "KAYITLI DEĞİL")")
        let kayit: GirisEpostaKaydi = await servis.epostaKayitliMi(eposta: denemeEpostasi)
        FirebaseVeri.yaz("giris senaryo: checkEmailRegistered (deneme adresi) kayıtlı \(kayit.kayitli), uid \(kayit.uid == nil ? "yok" : "VAR"), rol \(kayit.rol ?? "yok")")
        FirebaseVeri.yaz("giris senaryo girisOku bitti \(FirebaseVeri.ms(baslangic)) ms (sendStudentVerificationCode ve Google girişi çağrılmadı)")
    }
}
#endif
