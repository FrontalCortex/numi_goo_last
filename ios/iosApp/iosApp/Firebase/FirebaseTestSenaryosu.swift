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
// Aşama C2: `-testSenaryo yaz2` C2'nin YAZAN yollarını okumalardan sonra birer kez, gerçek servis kod yolundan çalıştırır:
// günlük soru oluşturma, anahtarla can, seri dondurma ve seri ödülleri, avatar (değiştir + geri al), rozet varsayılanları
// ve rozet sayacı. Yalnızca o an çalışan adımın C2 kapısı açılır (yaz2AdimiAcik); hesap silme yine hiç çalışmaz.
// Hariç: günlük soru cevabı (küresel başarı oranı belgesi), ad değiştirme, takip, lider tablosu, özelleştirme satın alma.
// Satırlar "[sorobit] firebase yaz2 …".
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
        if ad == "yaz2" {
            Task { @MainActor in
                // Kabuk otursun (yazımlar sırayla günlüğe düşsün).
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                await yaz2()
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

// MARK: - Aşama C2 — yazan yollar (yaz2)

extension FirebaseTestSenaryosu {
    /// `-testSenaryo yaz2` adımı sürerken açık C2 yazım adları (FirebaseC2.senaryodaKapali'nin `ad` değerleri).
    /// Adım bitince boşaltılır; diğer senaryolarda hep boş.
    private static var yaz2AcikAdlar: Set<String> = []

    /// FirebaseC2.senaryodaKapali sorar: yalnızca `yaz2` açılışında ve yalnızca o an çalışan adımın adı açık.
    static func yaz2AdimiAcik(_ ad: String) -> Bool {
        return istenen == "yaz2" && yaz2AcikAdlar.contains(ad)
    }

    /// `-testSenaryo yaz2`: okumalardan sonra Aşama C2'nin YAZAN yolları, giriş yapmış test hesabıyla, arayüze dokunmadan
    /// gerçek servislerden birer kez. Bir adım hata verirse sonrakine geçilir. Canlıya yazılanlar:
    ///   a) günlük soru   users/{uid}/dailyQuestion/current set (yalnızca bu dönem için belge yoksa; cevap kaydı YOK)
    ///   b) can           (can doluysa önce spendEnergy ile 1 can) → buyEnergyWithKeys (1 anahtar, günde en çok 5)
    ///   c) seri          buyStreakFreeze (4000 altın; elde dondurma varsa sunucu reddeder), claimStreakReward
    ///                    {milestone} ve {kind:"challenge"} (koşul yoksa sunucu reddeder; ret de geçerli sonuçtur)
    ///   d) avatar        users/{uid}.avatarConfig update → rastgele avatar, hemen ardından eski değer (geri alma)
    ///   e) rozet         badgeProgress/state eksik varsayılanlar (merge; eksik yoksa yazım yok) ve roket günlük ders
    ///                    sayacı +1 (transaction + merge)
    /// Satırlar "[sorobit] firebase yaz2 …" (+ servislerin kendi "callable …", "dailyQuestion …" satırları). Değer
    /// yazılmaz: sayılar, var/yok, süreler; hata kodu callable satırında.
    @MainActor
    fileprivate static func yaz2() async {
        let baslangic: Date = Date()
        FirebaseVeri.yaz("yaz2 başladı (günlük soru oluşturma, anahtarla can, seri dondurma/ödül, avatar, rozet)")
        guard let uid = Auth.auth().currentUser?.uid else {
            FirebaseVeri.yaz("yaz2 İPTAL: oturum yok")
            return
        }
        await yaz2GunlukSoru()
        await yaz2Can()
        await yaz2Seri()
        await yaz2Avatar()
        await yaz2Rozet(uid: uid)
        yaz2AcikAdlar = []
        FirebaseVeri.yaz("yaz2 bitti \(FirebaseVeri.ms(baslangic)) ms")
    }

    /// a) Görevler sekmesinin "günlük soru" yüklemesi (FirebaseGunlukSoruDeposu.meydanOkumayiYukle): bu dönemin belgesi
    /// yoksa kurulur ve `set` ile yazılır. Cevap kaydı (soruSonucunuYaz) ÇAĞRILMAZ: küresel başarı oranı belgesine
    /// (successRate/…, bütün kullanıcıların kartı okur) yazar.
    @MainActor
    private static func yaz2GunlukSoru() async {
        let adim: Date = Date()
        let depo: FirebaseGunlukSoruDeposu = FirebaseGunlukSoruDeposu.ortak
        let onceki: DailyQuestionChallenge? = await withCheckedContinuation {
            (devam: CheckedContinuation<DailyQuestionChallenge?, Never>) in
            depo.durumuOku { devam.resume(returning: $0) }
        }
        FirebaseVeri.yaz("yaz2 günlük soru önce: \(onceki == nil ? "yok" : "var, \(onceki?.questions.count ?? 0) soru")")
        yaz2AcikAdlar = ["dailyQuestion oluşturma"]
        let sonuc: GunlukSoruYukleme = await withCheckedContinuation {
            (devam: CheckedContinuation<GunlukSoruYukleme, Never>) in
            depo.meydanOkumayiYukle { devam.resume(returning: $0) }
        }
        yaz2AcikAdlar = []
        switch sonuc {
        case .hazir(let meydanOkuma):
            let ne: String = onceki == nil ? "oluşturuldu (set; onay satırı dailyQuestion yazıldı)" : "zaten vardı (yazım yok)"
            FirebaseVeri.yaz("yaz2 günlük soru tamam \(FirebaseVeri.ms(adim)) ms: \(ne), \(meydanOkuma.questions.count) soru, çözülen \(meydanOkuma.solvedCount)")
        case .havuzBos:
            FirebaseVeri.yaz("yaz2 günlük soru HATA havuz-bos \(FirebaseVeri.ms(adim)) ms (soru havuzu boş ya da belge okunamadı)")
        }
    }

    /// b) Mağazanın "anahtarla can" düğmesi (MagazaSahteEnerjiServisi.anahtarlaCanAl → FirebaseCanSatinAlma). Düğme can
    /// doluyken kapalı olduğu için can doluysa önce 1 can harcanır (spendEnergy, ders açılışındaki yol).
    @MainActor
    private static func yaz2Can() async {
        let adim: Date = Date()
        let enerji: MagazaSahteEnerjiServisi = SahteOrtam.ortak.enerji
        let cuzdan: MagazaSahteCuzdanServisi = SahteOrtam.ortak.cuzdan
        let once: MagazaEnerjiDurumu = enerji.durum()
        let anahtarOnce: Int = cuzdan.cuzdan.anahtar
        FirebaseVeri.yaz("yaz2 can önce: sonsuz \(once.sonsuz), can \(once.enerji)/\(once.azami), anahtar \(anahtarOnce)")
        if once.sonsuz {
            FirebaseVeri.yaz("yaz2 can atlandı: sonsuz can (mağaza düğmesi kapalı; buyEnergyWithKeys çağrılmadı)")
            return
        }
        if anahtarOnce < MagazaStil.canAnahtarBedeli {
            FirebaseVeri.yaz("yaz2 can atlandı: anahtar yetersiz (\(anahtarOnce) < \(MagazaStil.canAnahtarBedeli))")
            return
        }
        if once.enerji >= once.azami {
            let harcandi: Bool = await withCheckedContinuation { (devam: CheckedContinuation<Bool, Never>) in
                enerji.harca(adet: 1) { devam.resume(returning: $0) }
            }
            FirebaseVeri.yaz("yaz2 can dolu: önce 1 can harcandı \(harcandi) (spendEnergy); yanıt için 3 sn")
            try? await Task.sleep(nanoseconds: 3_000_000_000)
        }
        let ara: MagazaEnerjiDurumu = enerji.durum()
        guard ara.enerji < ara.azami else {
            FirebaseVeri.yaz("yaz2 can atlandı: can hâlâ dolu \(ara.enerji)/\(ara.azami) (buyEnergyWithKeys çağrılmadı)")
            return
        }
        let sonuc: MagazaAnahtarCanSonucu = await withCheckedContinuation {
            (devam: CheckedContinuation<MagazaAnahtarCanSonucu, Never>) in
            enerji.anahtarlaCanAl { devam.resume(returning: $0) }
        }
        let sonra: MagazaEnerjiDurumu = enerji.durum()
        let cizgi: String = "can \(ara.enerji)→\(sonra.enerji)/\(sonra.azami)"
        switch sonuc {
        case .verildi(let kalanAnahtar):
            FirebaseVeri.yaz("yaz2 can tamam \(FirebaseVeri.ms(adim)) ms: \(cizgi), anahtar \(anahtarOnce)→\(kalanAnahtar)")
        case .gunlukSinir:
            FirebaseVeri.yaz("yaz2 can HATA resource-exhausted (günlük sınır) \(FirebaseVeri.ms(adim)) ms: \(cizgi)")
        case .hata:
            FirebaseVeri.yaz("yaz2 can HATA (kod: callable buyEnergyWithKeys satırı) \(FirebaseVeri.ms(adim)) ms: \(cizgi)")
        }
    }

    /// c) Seri ekranı / mağaza: dondurma satın alma ve iki ödül talebi (SahteSeriServisi'nin Firebase dalı →
    /// FirebaseSeriCagrisi). Sunucu reddi de geçerli sonuçtur; kodu "callable … HATA" satırında.
    @MainActor
    private static func yaz2Seri() async {
        let servis: SahteSeriServisi = SeriOrtak.servis
        let seriOnce: Int = Int(servis.durum().current)
        let altinOnce: Int = SahteOrtam.ortak.cuzdan.cuzdan.altin
        FirebaseVeri.yaz("yaz2 seri önce: güncel seri \(seriOnce), dondurma var \(servis.dondurmaVar), altın \(altinOnce) (dondurma bedeli \(StreakRules.shared.FREEZE_COST_GOLD))")

        // c1) buyStreakFreeze {today}
        let a1: Date = Date()
        let dondurma: Bool = await withCheckedContinuation { (devam: CheckedContinuation<Bool, Never>) in
            servis.dondurmaSatinAl { (basarili: Bool, _: String?, _: Int?) in
                devam.resume(returning: basarili)
            }
        }
        let altinSonra: Int = SahteOrtam.ortak.cuzdan.cuzdan.altin
        FirebaseVeri.yaz("yaz2 seri dondurma \(dondurma ? "tamam" : "HATA (kod: callable buyStreakFreeze satırı)") \(FirebaseVeri.ms(a1)) ms: dondurma var \(servis.dondurmaVar), altın \(altinOnce)→\(altinSonra)")

        // c2) claimStreakReward {milestone}: toplanabilir ilk kilometre taşı, yoksa listenin ilki (sunucu reddeder).
        let satirlar: [StreakMilestoneRowUi] = servis.ekranVerisi().ui.milestones
        let secilen: StreakMilestoneRowUi? = satirlar.first(where: { $0.claimable }) ?? satirlar.first
        if let satir = secilen {
            let a2: Date = Date()
            let anahtarOnce: Int = SahteOrtam.ortak.cuzdan.cuzdan.anahtar
            let tas: SeriIslemSonucu = await withCheckedContinuation { (devam: CheckedContinuation<SeriIslemSonucu, Never>) in
                servis.kilometreTasiTopla(Int(satir.milestone)) { devam.resume(returning: $0) }
            }
            let anahtarSonra: Int = SahteOrtam.ortak.cuzdan.cuzdan.anahtar
            FirebaseVeri.yaz("yaz2 seri kilometre taşı \(satir.milestone) (toplanabilir \(satir.claimable)) \(tas.basarili ? "tamam" : "HATA (kod: callable claimStreakReward satırı)") \(FirebaseVeri.ms(a2)) ms: anahtar \(anahtarOnce)→\(anahtarSonra)")
        } else {
            FirebaseVeri.yaz("yaz2 seri kilometre taşı atlandı: listede satır yok")
        }

        // c3) claimStreakReward {kind:"challenge"}
        let a3: Date = Date()
        let altinOnce3: Int = SahteOrtam.ortak.cuzdan.cuzdan.altin
        let meydan: SeriIslemSonucu = await withCheckedContinuation { (devam: CheckedContinuation<SeriIslemSonucu, Never>) in
            servis.meydanOkumaOdulunuTopla { devam.resume(returning: $0) }
        }
        let altinSonra3: Int = SahteOrtam.ortak.cuzdan.cuzdan.altin
        FirebaseVeri.yaz("yaz2 seri meydan okuma ödülü \(meydan.basarili ? "tamam" : "HATA (kod: callable claimStreakReward satırı)") \(FirebaseVeri.ms(a3)) ms: altın \(altinOnce3)→\(altinSonra3)")
    }

    /// d) Avatar düzenleme ekranının kaydı (FirebaseProfilDeposu.avatarKaydet): rastgele avatar yazılır, hemen ardından
    /// eski değer geri yazılır. Belgede geçerli avatar yoksa atlanır (alanı "yok"a geri almanın yolu yok).
    @MainActor
    private static func yaz2Avatar() async {
        let adim: Date = Date()
        let depo: FirebaseProfilDeposu = SahteOrtam.firebaseProfili
        let mevcut: String? = FirebaseOrtam.ortak.kimlik.belge?[AvatarRules.shared.FIRESTORE_FIELD] as? String
        guard let eski = mevcut, AvatarRules.shared.hasAvatar(encoded: eski) else {
            FirebaseVeri.yaz("yaz2 avatar atlandı: belgede geçerli avatar yok (geri alınamazdı)")
            return
        }
        var yeni: String = AvatarOrtak.rastgele(eski)
        if yeni == eski {
            yeni = AvatarOrtak.rastgele(eski)
        }
        guard yeni != eski else {
            FirebaseVeri.yaz("yaz2 avatar atlandı: rastgele avatar eskisiyle aynı çıktı")
            return
        }
        do {
            try await depo.avatarKaydet(yeni)
        } catch {
            FirebaseVeri.yaz("yaz2 avatar HATA (kod: avatarConfig satırı) \(FirebaseVeri.ms(adim)) ms")
            return
        }
        FirebaseVeri.yaz("yaz2 avatar değiştirildi: uzunluk \(eski.count)→\(yeni.count), değişen parça \(AvatarOrtak.degisenParcaSayisi(ilk: eski, son: yeni))")
        do {
            try await depo.avatarKaydet(eski)
            FirebaseVeri.yaz("yaz2 avatar tamam \(FirebaseVeri.ms(adim)) ms: eski değer geri yazıldı")
        } catch {
            FirebaseVeri.yaz("yaz2 avatar HATA geri alınamadı (kod: avatarConfig satırı) \(FirebaseVeri.ms(adim)) ms")
        }
    }

    /// e) Profil sekmesinin eksik rozet varsayılanları (ProfilSayfaModeli.rozetleriYukle → rozetVarsayilanlariniYaz) ve
    /// ders sonunun rozet sayacı (SahteRozetKazanimServisi → FirebaseRozetYazici.sayaclariArtir; roket günlük ders +1).
    @MainActor
    private static func yaz2Rozet(uid: String) async {
        let depo: FirebaseProfilDeposu = SahteOrtam.firebaseProfili
        let a1: Date = Date()
        do {
            let belge: [String: Any]? = try await depo.rozetDurumBelgesi(uid: uid)
            let mevcut: Set<String> = Set((belge ?? [:]).keys)
            let eksik: [String: Any] = ProfilOrtak.eksikRozetVarsayilanlari(mevcutAlanlar: mevcut)
            if eksik.isEmpty {
                FirebaseVeri.yaz("yaz2 rozet varsayılanları tamam \(FirebaseVeri.ms(a1)) ms: eksik alan yok, yazım yok (belge \(mevcut.count) alan)")
            } else {
                yaz2AcikAdlar = ["profil rozet varsayılanları"]
                await depo.rozetVarsayilanlariniYaz(uid: uid, alanlar: eksik)
                yaz2AcikAdlar = []
                FirebaseVeri.yaz("yaz2 rozet varsayılanları bitti \(FirebaseVeri.ms(a1)) ms: \(eksik.count) eksik alan (sonuç: profil rozet varsayılanları satırı), belge önce \(mevcut.count) alan")
            }
        } catch {
            FirebaseVeri.yaz("yaz2 rozet varsayılanları HATA \(FirebaseVeri.hataKodu(error, ayrinti: true)) \(FirebaseVeri.ms(a1)) ms")
        }

        let a2: Date = Date()
        var girdi = RozetKazanimGirdisi()
        girdi.roketGunlukDers = true
        let onceBelge: [String: Any] = SahteOrtam.ortak.rozetDeposu?.dokuman ?? [:]
        yaz2AcikAdlar = ["badgeProgress sayaç"]
        let kuyruk: [String] = await withCheckedContinuation { (devam: CheckedContinuation<[String], Never>) in
            SahteRozetKazanimServisi.ortak.sayaclariArtir(girdi) { devam.resume(returning: $0) }
        }
        yaz2AcikAdlar = []
        let sonraBelge: [String: Any] = SahteOrtam.ortak.rozetDeposu?.dokuman ?? [:]
        let degisti: Bool = !(onceBelge as NSDictionary).isEqual(sonraBelge as NSDictionary)
        FirebaseVeri.yaz("yaz2 rozet sayaç (roket günlük ders +1) \(degisti ? "tamam" : "HATA ya da değişiklik yok (ayrıntı: badgeProgress sayaç satırı)") \(FirebaseVeri.ms(a2)) ms: \(kuyruk.count) seviye atlama")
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
