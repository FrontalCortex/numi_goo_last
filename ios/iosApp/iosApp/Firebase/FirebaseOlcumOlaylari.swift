import FirebaseAuth
import Foundation
import Shared
import UIKit

// Uygulama ölçüm olaylarının tipli kapısı (Android AnalyticsLogger.kt'nin olay fonksiyonları). Olay ve parametre adları
// burada tek yerde; gönderim `FirebaseOlcum.olay` (Firebase/FirebaseOlcum.swift) üzerinden: toplama kapalıysa ya da
// ortam Firebase değilse (galeri, `-ortam sahte`) yalnızca günlüğe "olcum <ad> [parametre adları]" yazılır.
//
// Parametre türleri Android ile AYNI (GA4'te özel boyut kotası dolu; boyut olan sayılar METİN gider):
//   METİN  part_id, position, step, fail_streak, chest_stars, at_tap, question_no, is_correct ("true"/"false"),
//          lesson_id, lessons_this_session (kova), kaynak/tür adları
//   Long   elapsed_ms, duration_ms, server_wait_ms, animation_ms, reward_amount, wait_seconds, energy_left,
//          energy_after, amount, badge_level, goal_minutes, challenge_days, reminder_hour, streak_days,
//          missed_days, streak_saved/can_afford/used_random (1/0), changed_parts
//   Double answer_success_rate
// Kişisel veri (uid, e-posta, ad, serbest metin) hiçbir parametreye konmaz.
enum UygulamaOlcumu {

    // MARK: - Oturum

    /// Android'de ders istatistik olayları yalnızca oturum açıkken gider (FirebaseAuth.currentUser != null).
    /// Firebase dışı ortamda (galeri, sahte) true: olay zaten yalnızca günlüğe yazılır.
    private static var oturumAcik: Bool {
        guard UygulamaOrtami.secili == .firebase else { return true }
        return Auth.auth().currentUser != nil
    }

    // MARK: - Ders istatistikleri (Android LessonSuccessRateRepository)

    /// lesson_question_entry: soru ekranına her giriş (Android recordQuestionEntry; part 1–8, oturum açık).
    static func dersSoruGirisi(partId: Int, sira: Int) {
        dersAdimOlayi("lesson_question_entry", partId: partId, sira: sira)
    }

    /// lesson_abandon_no_answer: soru ekranı hiç cevap verilmeden terk edildi (Android recordAbandonWithoutAnswer).
    static func dersCevapsizTerk(partId: Int, sira: Int) {
        dersAdimOlayi("lesson_abandon_no_answer", partId: partId, sira: sira)
    }

    /// `step` Android'deki gibi bellekteki öğenin `currentStep`'i (ekran açıkken haritadaki kısım bellekte).
    private static func dersAdimOlayi(_ ad: String, partId: Int, sira: Int) {
        let kisim = Int32(clamping: partId)
        let konum = Int32(clamping: sira)
        let kurallar = LessonSuccessRateRepository.shared
        guard kurallar.shouldLogEvent(partId: kisim, isLoggedIn: oturumAcik) else { return }
        let adim: Int32 = LessonManager.shared.getLessonItem(position: konum)?.currentStep ?? 1
        var p: [String: Any] = [
            "part_id": String(partId),
            "position": String(sira),
            "step": String(adim),
        ]
        if let kimlik = kurallar.stableIdOf(partId: kisim, position: konum) {
            p["lesson_id"] = kimlik
        }
        FirebaseOlcum.olay(ad, p)
    }

    /// lesson_step_pass / lesson_step_fail: transaction "ilk kez" dedikten SONRA (Android recordPass / recordFail
    /// addOnSuccessListener). `gecenMs` yalnızca geçişte (Long), `basariOrani` yalnızca başarısızlıkta (Double; part 1–6).
    static func dersAdimSonucu(
        gecti: Bool,
        partId: Int32,
        sira: Int32,
        adim: Int32,
        dersKimligi: String?,
        failStreak: Int64,
        gecenMs: Int64?,
        basariOrani: Float?
    ) {
        var p: [String: Any] = [
            "part_id": String(partId),
            "position": String(sira),
            "step": String(adim),
            "fail_streak": String(failStreak),
        ]
        if let kimlik = dersKimligi {
            p["lesson_id"] = kimlik
        }
        if gecti {
            if let ms = gecenMs {
                p["elapsed_ms"] = ms
            }
            FirebaseOlcum.olay("lesson_step_pass", p)
        } else {
            if let oran = basariOrani {
                p["answer_success_rate"] = Double(oran)
            }
            FirebaseOlcum.olay("lesson_step_fail", p)
        }
    }

    /// lesson_item_finish: ders/sandık ilk kez tamamen bitti (Android recordItemFirstFinish). `chest_stars` metin.
    static func dersBitti(partId: Int32, sira: Int32, sandikYildizi: Int?) {
        let kurallar = LessonSuccessRateRepository.shared
        guard kurallar.shouldLogEvent(partId: partId, isLoggedIn: oturumAcik) else { return }
        var p: [String: Any] = ["part_id": String(partId), "position": String(sira)]
        if let kimlik = kurallar.stableIdOf(partId: partId, position: sira) {
            p["lesson_id"] = kimlik
        }
        if let yildiz = sandikYildizi {
            p["chest_stars"] = String(yildiz)
        }
        FirebaseOlcum.olay("lesson_item_finish", p)
    }

    /// lesson_item_replay: bitmiş öğe yeniden çözüldü (Android recordItemReplay).
    static func dersTekrari(partId: Int32, sira: Int32) {
        let kurallar = LessonSuccessRateRepository.shared
        guard kurallar.shouldLogEvent(partId: partId, isLoggedIn: oturumAcik) else { return }
        var p: [String: Any] = ["part_id": String(partId), "position": String(sira)]
        if let kimlik = kurallar.stableIdOf(partId: partId, position: sira) {
            p["lesson_id"] = kimlik
        }
        FirebaseOlcum.olay("lesson_item_replay", p)
    }

    // MARK: - Anahtarla ders kilidi (Android LessonAdapter)

    /// lesson_unlock_offer: kilitli ders paneli "1 anahtarla kilidi aç" teklifiyle açıldı.
    static func dersKilidiTeklifi(partId: Int32, dersKimligi: String) {
        FirebaseOlcum.olay("lesson_unlock_offer", kilitParametreleri(partId, dersKimligi))
    }

    /// lesson_unlock_key: anahtar sunucuda düşüldükten SONRA; ayrıca `key_unlocker` kullanıcı özelliği.
    static func dersKilidiAcildi(partId: Int32, dersKimligi: String) {
        FirebaseOlcum.olay("lesson_unlock_key", kilitParametreleri(partId, dersKimligi))
        FirebaseOlcum.kullaniciOzelligi("key_unlocker", "true")
    }

    /// lesson_unlock_no_keys: anahtar yetmedi; ardından mağaza açılıyor.
    static func dersKilidiAnahtarYok(partId: Int32, dersKimligi: String) {
        FirebaseOlcum.olay("lesson_unlock_no_keys", kilitParametreleri(partId, dersKimligi))
    }

    private static func kilitParametreleri(_ partId: Int32, _ dersKimligi: String) -> [String: Any] {
        var p: [String: Any] = ["part_id": String(partId)]
        if !dersKimligi.isEmpty {
            p["lesson_id"] = dersKimligi
        }
        return p
    }

    // MARK: - Can (Android LessonAdapter.spendLessonEnergyThen, ShopFragment)

    /// energy_blocked: can yetmedi (duvar). Ayrıca `energy_wall_hit` kullanıcı özelliği ("true", bir daha değişmez).
    static func enerjiDuvari(kaynak: String, partId: Int32?, dersKimligi: String?) {
        let durum: MagazaEnerjiDurumu = MagazaBagimliliklar.sahte.enerji.durum()
        var p: [String: Any] = [
            "block_source": kaynak,
            "wait_seconds": max(Int64(0), durum.sonrakiCanaKalanMs / 1000),
            "lessons_this_session": oturumKovasi(),
        ]
        if let kisim = partId {
            p["part_id"] = String(kisim)
        }
        if let kimlik = dersKimligi, !kimlik.isEmpty {
            p["lesson_id"] = kimlik
        }
        FirebaseOlcum.olay("energy_blocked", p)
        FirebaseOlcum.kullaniciOzelligi("energy_wall_hit", "true")
    }

    /// energy_spent: can harcandı (sonsuz canda çağrılmaz). `energy_left` harcamadan SONRA kalan can (Long).
    static func enerjiHarcandi(kaynak: String, partId: Int32?, dersKimligi: String?) {
        let durum: MagazaEnerjiDurumu = MagazaBagimliliklar.sahte.enerji.durum()
        var p: [String: Any] = [
            "spend_source": kaynak,
            "energy_left": Int64(durum.enerji),
            "lessons_this_session": oturumKovasi(),
        ]
        if let kisim = partId {
            p["part_id"] = String(kisim)
        }
        if let kimlik = dersKimligi, !kimlik.isEmpty {
            p["lesson_id"] = kimlik
        }
        FirebaseOlcum.olay("energy_spent", p)
    }

    /// energy_refill: mağazada can alındı ("keys" / "ad"). `energy_after` Long.
    static func canDoldu(kaynak: String) {
        let durum: MagazaEnerjiDurumu = MagazaBagimliliklar.sahte.enerji.durum()
        FirebaseOlcum.olay("energy_refill", ["refill_source": kaynak, "energy_after": Int64(durum.enerji)])
    }

    /// Android EnergySessionCounter.onLessonStarted: olaylar gönderildikten SONRA (değer "bu dersten önce kaç ders").
    static func dersBasladi() {
        oturumGozleminiKur()
        oturumDersSayisi += 1
    }

    // Android EnergySessionCounter: oturum içi ders sayısı; 30 dakikadan uzun arka planda kalınca sıfırlanır (GA4 oturumu).
    private static var oturumDersSayisi: Int = 0
    private static var arkaPlanAni: Date? = nil
    private static var gozlemKuruldu: Bool = false

    private static func oturumGozleminiKur() {
        if gozlemKuruldu { return }
        gozlemKuruldu = true
        let merkez: NotificationCenter = NotificationCenter.default
        _ = merkez.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { _ in
            UygulamaOlcumu.arkaPlanAni = Date()
        }
        _ = merkez.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { _ in
            if let an = UygulamaOlcumu.arkaPlanAni, Date().timeIntervalSince(an) >= 30 * 60 {
                UygulamaOlcumu.oturumDersSayisi = 0
            }
        }
    }

    /// Android EnergySessionCounter.bucket: "0", "1-2", "3-4", "5+".
    private static func oturumKovasi() -> String {
        oturumGozleminiKur()
        let n: Int = oturumDersSayisi
        if n <= 0 { return "0" }
        if n <= 2 { return "1-2" }
        if n <= 4 { return "3-4" }
        return "5+"
    }

    // MARK: - Altın / anahtar harcaması (Android UserWalletFirestore.logSpend)

    /// gold_spent / key_spent: sunucu harcamayı ONAYLADIKTAN sonra; yalnızca WalletReason.SPEND. Kimlik yoksa "unknown".
    /// Onaylı öğretmenin harcaması gerçek değil (Android: isUnlimited) → gönderilmez.
    static func harcama(urunKimligi: String?, altinFarki: Int, anahtarFarki: Int) {
        if FirebaseOlcum.onayliOgretmen { return }
        let urun: String = urunKimligi ?? "unknown"
        if anahtarFarki < 0 {
            FirebaseOlcum.olay("key_spent", ["spend_item": urun, "amount": Int64(-anahtarFarki)])
        }
        if altinFarki < 0 {
            FirebaseOlcum.olay("gold_spent", ["spend_item": urun, "amount": Int64(-altinFarki)])
        }
    }

    // MARK: - Sandık (Android NewChestFragment)

    /// chest_open_start: sunucu sonucu hazır.
    static func sandikBasladi(baslangicNadirligi: String, sonNadirlik: String, kaynak: String) {
        FirebaseOlcum.olay("chest_open_start", [
            "rarity_start": baslangicNadirligi,
            "rarity_final": sonNadirlik,
            "chest_source": kaynak,
        ])
    }

    /// chest_open_complete: ödül görüldü. Süreler ms (Long), `reward_amount` Long.
    static func sandikAcildi(
        sonNadirlik: String,
        odulTuru: String,
        odulMiktari: Int,
        sureMs: Int64,
        sunucuBeklemeMs: Int64,
        animasyonMs: Int64,
        kaynak: String
    ) {
        FirebaseOlcum.olay("chest_open_complete", [
            "rarity_final": sonNadirlik,
            "reward_type": odulTuru,
            "reward_amount": Int64(odulMiktari),
            "duration_ms": sureMs,
            "server_wait_ms": sunucuBeklemeMs,
            "animation_ms": animasyonMs,
            "chest_source": kaynak,
        ])
    }

    /// chest_abandoned: ödül görülmeden kapandı. `at_tap` metin; `server_wait_ms` yoksa sunucu cevabı hiç gelmedi.
    static func sandikBirakildi(dokunus: Int, sureMs: Int64, sunucuBeklemeMs: Int64?, kaynak: String) {
        var p: [String: Any] = [
            "at_tap": String(dokunus),
            "duration_ms": sureMs,
            "chest_source": kaynak,
        ]
        if let bekleme = sunucuBeklemeMs {
            p["server_wait_ms"] = bekleme
        }
        FirebaseOlcum.olay("chest_abandoned", p)
    }

    // MARK: - Görev (Android MissionsProgressStore.markMissionRewardClaimed)

    /// mission_claimed: `mission_id` = "<daily|weekly>_<görev kimliği>".
    static func gorevOdulu(_ satir: GorevlerSatiri) {
        let kimlik: String = satir.pencere.name.lowercased() + "_" + satir.gorevKimligi
        FirebaseOlcum.olay("mission_claimed", ["mission_id": kimlik])
    }

    // MARK: - Günün sorusu (Android TasksFragment, BlindingLessonFragment)

    /// daily_question_start: `question_no` metin (1–3).
    static func gunlukSoruBasladi(soruNo: Int) {
        FirebaseOlcum.olay("daily_question_start", ["question_no": String(soruNo)])
    }

    /// daily_question_result: `is_correct` "true" / "false".
    static func gunlukSoruSonucu(soruNo: Int, dogru: Bool) {
        FirebaseOlcum.olay("daily_question_result", [
            "question_no": String(soruNo),
            "is_correct": FirebaseOlcum.metin(dogru),
        ])
    }

    /// daily_question_claim: günün ödülü alındı (parametresiz).
    static func gunlukSoruOdulu() {
        FirebaseOlcum.olay("daily_question_claim")
    }

    // MARK: - Rozet (Android BadgeProgressFirestore.logLevelUps)

    /// badge_level_up: kuyruktaki her kademe ayrı olay. Öğe "MODE|from|to|target"; `badge_id` BadgeKind adının küçük
    /// harflisi (yoksa mod adı), `badge_level` = target (Long).
    static func rozetKademeleri(_ kuyruk: [String]) {
        for oge in kuyruk {
            let parcalar: [String] = oge.components(separatedBy: "|")
            guard parcalar.count >= 4, let hedef = Int64(parcalar[3]) else { continue }
            let modAdi: String = parcalar[0]
            var kimlik: String = modAdi.lowercased()
            for tur in BadgeKind.entries where tur.mode.name == modAdi {
                kimlik = tur.name.lowercased()
                break
            }
            FirebaseOlcum.olay("badge_level_up", ["badge_id": kimlik, "badge_level": hedef])
        }
    }

    // MARK: - Günlük seri (Android StreakRepository, StreakFragment, UserInfoFragment, NewStreakFragment)

    /// Ortak koddaki seri deposunun kuyruğa yazdığı olaylar (streak_day_done, streak_broken, streak_challenge_done,
    /// streak_freeze_used); parametrelerin hepsi Long.
    static func seriOlaylari(_ olaylar: [StreakAnalyticsEvent]) {
        for olay in olaylar {
            var p: [String: Any] = [:]
            for (ad, deger) in olay.longParams {
                p[ad] = deger.int64Value
            }
            FirebaseOlcum.olay(olay.name, p)
        }
    }

    /// streak_setup_step: `streak_stage` (goal, roadmap, challenge_intro, challenge, reminder, new_run_intro,
    /// new_run_challenge).
    static func seriKurulumAdimi(_ asama: String) {
        FirebaseOlcum.olay("streak_setup_step", ["streak_stage": asama])
    }

    /// streak_goal_set: `goal_minutes` Long, `source` (onboarding / settings).
    static func seriHedefi(dakika: Int, kaynak: String) {
        FirebaseOlcum.olay("streak_goal_set", ["goal_minutes": Int64(dakika), "source": kaynak])
    }

    /// streak_challenge_set: `challenge_days` Long, `source` (onboarding / new_run).
    static func seriMeydanOkumasi(gun: Int, kaynak: String) {
        FirebaseOlcum.olay("streak_challenge_set", ["challenge_days": Int64(gun), "source": kaynak])
    }

    /// streak_reminder_set: `reminder_hour` Long; seçim yes/later; izin granted/denied/not_needed/not_asked.
    static func seriHatirlatmasi(saat: Int, kaynak: String, secim: String, izin: String) {
        FirebaseOlcum.olay("streak_reminder_set", [
            "reminder_hour": Int64(saat),
            "source": kaynak,
            "reminder_choice": secim,
            "notif_permission": izin,
        ])
    }

    /// streak_freeze_offer_shown: mağazadaki kart alınabilir hâlde görüldü; `can_afford` 1/0 (Long).
    static func seriDondurmaTeklifi(alabilir: Bool) {
        FirebaseOlcum.olay("streak_freeze_offer_shown", ["can_afford": Int64(alabilir ? 1 : 0)])
    }

    // MARK: - Avatar (Android AvatarCustomFragment)

    /// avatar_part_changed: ekran ömrü başına parça başına bir kez (tekilleştirme çağıranda).
    static func avatarParcasi(_ parca: String, config: String) {
        FirebaseOlcum.olay("avatar_part_changed", ["avatar_part": parca, "avatar_style": avatarStili(config)])
    }

    /// avatar_saved: `changed_parts` Long, `used_random` 1/0 (Long).
    static func avatarKaydedildi(degisenParca: Int, rastgele: Bool, config: String) {
        FirebaseOlcum.olay("avatar_saved", [
            "changed_parts": Int64(degisenParca),
            "used_random": Int64(rastgele ? 1 : 0),
            "avatar_style": avatarStili(config),
        ])
    }

    /// Avatar dizgesi "<stil anahtarı>|<parça=değer;…>" (ortak kod AvatarConfig.encode); stil anahtarı baştaki parça.
    private static func avatarStili(_ config: String) -> String {
        return config.components(separatedBy: "|").first ?? ""
    }

    // MARK: - Sosyal (Android AddFriendFragment, FollowersFollowingFragment, ProfileFragment)

    /// friend_added_search / friend_added_list / friend_added_profile (parametresiz; kırılım olay adında).
    static func arkadasEklendi(yer: String) {
        FirebaseOlcum.olay("friend_added_" + yer)
    }

    /// friend_search_hit / friend_search_empty: yalnızca ilk arama ("daha fazla yükle" sayılmaz).
    static func arkadasAramasi(sonucVar: Bool) {
        FirebaseOlcum.olay(sonucVar ? "friend_search_hit" : "friend_search_empty")
    }

    static func takipBirakildi() {
        FirebaseOlcum.olay("friend_removed")
    }

    static func baskaProfilGoruldu() {
        FirebaseOlcum.olay("profile_other_viewed")
    }

    // MARK: - Sobi (Android SobiChatFragment, MistakeReviewDialog)

    /// sobi_tab_open (parametresiz).
    static func sobiSekmesi() {
        FirebaseOlcum.olay("sobi_tab_open")
    }

    /// sobi_message_tab / sobi_message_lesson.
    static func sobiMesaji(ekran: String) {
        FirebaseOlcum.olay("sobi_message_" + ekran)
    }

    /// sobi_limit_tab / sobi_limit_lesson: hak ve kredi bitti.
    static func sobiSiniri(ekran: String) {
        FirebaseOlcum.olay("sobi_limit_" + ekran)
    }

    /// sobi_btn_<tur> (sunucunun düğme türü: test, kredi, pro, ders, goster, alistirma).
    static func sobiDugmesi(tur: String) {
        FirebaseOlcum.olay("sobi_btn_" + FirebaseOlcum.metniTemizle(tur))
    }

    /// sobi_example_<paidWith> (sunucu yanıtı; yoksa "none").
    static func sobiOrnegi(odeme: String) {
        FirebaseOlcum.olay("sobi_example_" + FirebaseOlcum.metniTemizle(odeme))
    }

    // MARK: - Pro paneli ve plan ekranı (Android ProDiffirentFragment, PlanFragment, ProFlow)

    /// Pro akışının açıldığı kapı (Android ProFlow; açılmadıysa "unknown").
    private static var proKapisi: String = "unknown"

    /// pro_panel_shown: `pro_entry_point` (shop / sobi_trial …). Sonraki plan olayları bu kapıyı taşır.
    static func proPaneli(kapi: String) {
        proKapisi = kapi
        FirebaseOlcum.olay("pro_panel_shown", ["pro_entry_point": kapi])
    }

    /// plan_shown: plan seçme sayfası açıldı; kapı son Pro panelininki.
    static func planGosterildi() {
        FirebaseOlcum.olay("plan_shown", ["pro_entry_point": proKapisi])
    }

    // MARK: - Kayıt hunisi (Android LoginStartActivity, UserInfoFragment, RegisterActivity, ParentConsentFragment,
    // OtpVerificationFragment)

    /// signup_step: `signup_stage` (start, intro, age, source, soroban, email, teacher_form, parent_consent, otp_sent,
    /// otp_wrong, completed), `signup_role` (student / teacher).
    static func kayitAdimi(_ asama: String, ogretmen: Bool) {
        FirebaseOlcum.olay("signup_step", ["signup_stage": asama, "signup_role": ogretmen ? "teacher" : "student"])
    }

    /// Yanlış kod: yalnızca kayıt akışında (Android isRegistration; rol Android'de hep "student").
    static func kayitKoduYanlis(_ tur: GirisKodTuru) {
        switch tur {
        case .kayit, .veli, .cocukEpostasi:
            kayitAdimi("otp_wrong", ogretmen: false)
        default:
            break
        }
    }

    /// acquisition_source: olay + aynı adlı kullanıcı özelliği (Android logAcquisitionSource). Boşsa gönderilmez.
    static func edinimKaynagi(_ kaynak: String?) {
        guard let deger = kaynak, !deger.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        FirebaseOlcum.olay("acquisition_source", ["source": deger])
        FirebaseOlcum.kullaniciOzelligi("acquisition_source", deger)
    }

    /// age_group kullanıcı özelliği kayıtta, hesap açılmadan (Android UserInfoFragment → setAgeGroup).
    static func yasGrubu(dogumYili: Int) {
        FirebaseOlcum.kullaniciOzelligi("age_group", FirebaseOlcum.yasGrubu(dogumYili: dogumYili))
    }

    /// soroban_level kullanıcı özelliği (Android SorobanLevel.savePending → setSorobanLevel).
    static func sorobanSeviyesi(_ seviye: String) {
        FirebaseOlcum.kullaniciOzelligi("soroban_level", seviye)
    }
}
