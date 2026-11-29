import FirebaseAuth
import FirebaseFirestore
import Foundation
import Shared
import UIKit

// Firebase kipinde profil sekmesinin deposu (Aşama C2; ios/docs/FIREBASE_BAGLANTI_PLANI.md 3.2). `ProfilDeposu`'nun
// gerçek uygulaması; Android karşılıkları (app/src/main/java/com/example/app/):
//
//   profil belgesi     ProfileFragment.kt:315-440   kendi: users/{uid}, başkası: publicProfiles/{uid} (R)
//                                                    (publicProfiles'ı mirrorPublicProfile yazar, functions/index.js:1604-1630;
//                                                    rules :220-223 okuma imzalı herkese açık, yazma kapalı)
//   tamamlama yüzdesi  GlobalLessonData.kt:148-178  users/{uid}/lessonProgress/{1…6}/items (R) → ortak kod
//   toplam süre        TimeTracker                  users/{uid}.totalTimeSpent (R; yazan FirebaseSureSayaci.swift)
//   rozet / kupa       ProfileFragment.kt:859-867   badgeProgress/state (R; eksik varsayılanlar merge), cupWayProgress/progress (R)
//   avatar             AvatarConfig.kt:82-89        users/{uid}.avatarConfig update (rules :200-203: dizge, < 400)
//   boncuk önizleme    AbacusCustomizationFirestore.setPreviewBeadType:259-272  abacusCustomization/state merge
//   takip              AddFriend / FollowersFollowing / ProfileFragment  users/{hedef}/followers/{ben} + users/{ben}/following/{hedef}
//                                                    tek batch set / delete (rules :473-481); sayaçları tetikleyiciler tutar
//                                                    (functions/index.js:1712-1738)
//   arama              AddFriendFragment.kt:150-285 publicProfiles name/userId önek sorguları
//   ad                 EditProfileFragment.kt:104-141  Auth displayName + users/{uid}.name update (callable yok)
//   parola             EditProfileFragment          Auth updatePassword
//   hesap silme        AccountDeletionHelper.kt     istemci sırası (callable YOK); sunucu cleanupUserOnDelete (index.js:1831)
//
// Yazan yolların hepsi yalnızca kullanıcı eylemiyle çalışır; DEBUG test senaryosu açılışında rozet varsayılanı yazılmaz ve
// hesap silme hiç çalışmaz. Geri bildirim (`feedback` add) bu aşamada KAPSAM DIŞI: yazılmaz (sahte depo gibi).
@MainActor
final class FirebaseProfilDeposu: ProfilDeposu {
    /// Geri bildirim zamanları ve çıkıştaki bellek kimliği için (sahte kipin bağlı deposu).
    private let yedek: SahteProfilDeposu
    /// Cihazdaki avatar kopyası, hesap başına (Android: avatar_prefs `active_{uid}`; burada bellekte).
    private var yerelAvatarlar: [String: String] = [:]
    /// Arama sayfalaması: son sorgu ve iki sorgunun son belgeleri (Android `startAfter(lastDoc)`).
    private var sonArama: String = ""
    private var sonAdBelgesi: DocumentSnapshot? = nil
    private var sonKodBelgesi: DocumentSnapshot? = nil

    /// Kupa Yolu'nun altı alanı (Android profilde eksik olanı 200 gösterir; yazılmaz).
    private static let kupaAlanlari: [String] = [
        "addition_abacus_cup", "extraction_abacus_cup", "impact_abacus_cup",
        "blinding_addition_abacus_cup", "blinding_extraction_abacus_cup", "blinding_impact_abacus_cup"
    ]

    init(yedek: SahteProfilDeposu) {
        self.yedek = yedek
    }

    private var db: Firestore {
        return Firestore.firestore()
    }

    private func kullanici(_ uid: String) -> DocumentReference {
        return db.collection(AuthRules.shared.COLLECTION_USERS).document(uid)
    }

    private var benimUid: String {
        return Auth.auth().currentUser?.uid ?? ""
    }

    private static func ms(_ tarih: Date?) -> Int64? {
        return tarih.map { Int64($0.timeIntervalSince1970 * 1000.0) }
    }

    private static func yil(_ msDegeri: Any?) -> Int? {
        guard let sayi = msDegeri as? NSNumber else { return nil }
        let tarih = Date(timeIntervalSince1970: sayi.doubleValue / 1000.0)
        return Calendar(identifier: .gregorian).component(.year, from: tarih)
    }

    // MARK: Oturum

    var oturum: ProfilOturumBilgisi? {
        guard let k = Auth.auth().currentUser else { return nil }
        let acik: GirisOturumu? = FirebaseOrtam.ortak.kimlik.mevcutOturum
        let olusturma: Date = k.metadata.creationDate ?? Date()
        return ProfilOturumBilgisi(
            uid: k.uid,
            kullaniciKodu: acik?.kullaniciKimligi ?? "",
            ad: acik?.ad ?? (k.displayName ?? ""),
            gorunenAd: k.displayName,
            eposta: k.email,
            saglayicilar: k.providerData.map { $0.providerID },
            kayitYili: Calendar(identifier: .gregorian).component(.year, from: olusturma),
            sonGirisMs: FirebaseProfilDeposu.ms(k.metadata.lastSignInDate)
        )
    }

    // MARK: Profil (ProfileFragment)

    /// ProfileFragmentLogic.profileCollection: kendi profili `users`, başkası `publicProfiles`.
    func profilBelgesi(uid: String, baskasi: Bool) async throws -> ProfilBelgesi? {
        let koleksiyon: String = ProfileFragmentLogic.shared.profileCollection(isOtherUser: baskasi)
        let baslangic: Date = Date()
        let anlik: DocumentSnapshot
        do {
            anlik = try await db.collection(koleksiyon).document(uid).getDocument()
        } catch {
            FirebaseVeri.yaz("profil \(koleksiyon) HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            throw error
        }
        guard anlik.exists, let ham = anlik.data() else {
            FirebaseVeri.yaz("profil \(koleksiyon) okundu: yok (\(baskasi ? "başkası" : "kendi")) \(FirebaseVeri.ms(baslangic)) ms")
            return nil
        }
        let veri: [String: Any] = FirebaseVeri.duzlestir(ham)
        FirebaseVeri.yaz("profil \(koleksiyon) okundu: var (\(baskasi ? "başkası" : "kendi")), \(FirebaseVeri.alanAdlari(veri)) \(FirebaseVeri.ms(baslangic)) ms")
        let kurallar = AuthRules.shared
        // Kendi profilinde plan cüzdanın etkin planı (PlanStatus.effectivePlan; dinleyiciden).
        let plan: String? = baskasi ? (veri["plan"] as? String) : SahteOrtam.ortak.cuzdan.cuzdan.plan
        return ProfilBelgesi(
            uid: uid,
            ad: veri[kurallar.FIELD_NAME] as? String,
            kullaniciKodu: (veri[kurallar.FIELD_USER_ID] as? String) ?? "",
            avatarConfig: veri[AvatarRules.shared.FIRESTORE_FIELD] as? String,
            toplamSureSn: (veri["totalTimeSpent"] as? NSNumber)?.int64Value ?? 0,
            enUzunSeri: ProfileFragmentLogic.shared.longestStreak(rawFieldValue: veri["longestStreak"]),
            plan: plan,
            takipciSayisi: (veri["followersCount"] as? NSNumber)?.intValue ?? 0,
            takipSayisi: (veri["followingCount"] as? NSNumber)?.intValue ?? 0,
            olusturmaYili: FirebaseProfilDeposu.yil(veri[kurallar.FIELD_CREATED_AT]),
            rol: veri[kurallar.FIELD_ROLE] as? String
        )
    }

    /// Android calculateGlobalCompletionPercentage: kısım 1…6 `items` okunur, şablonla birleşir, ortak kod hesaplar.
    func tamamlanmaYuzdesi(uid: String) async -> Int {
        let veri = GlobalLessonData.shared
        var kisimlar: [KotlinInt: Any] = [:]
        for kisim in 1...6 {
            let partId: Int32 = Int32(kisim)
            do {
                let anlik: QuerySnapshot = try await db.collection(veri.itemsCollectionPath(uid: uid, partId: partId)).getDocuments()
                var belgeler: [String: Any] = [:]
                for belge in anlik.documents {
                    belgeler[belge.documentID] = FirebaseVeri.duzlestir(belge.data())
                }
                if let ogeler = veri.lessonItemsFromFirestoreDocs(partId: partId, docs: belgeler) {
                    kisimlar[KotlinInt(int: partId)] = ogeler
                }
            } catch {
                FirebaseVeri.yaz("profil tamamlama kısım \(kisim) HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            }
        }
        let yuzde: Int = Int(veri.calculateGlobalCompletionPercentage(itemsByPart: kisimlar))
        FirebaseVeri.yaz("profil tamamlama: \(kisimlar.count) kısım okundu, %\(yuzde)")
        return yuzde
    }

    /// Android TimeTracker.unsyncedTimeFlow: süre sayacının henüz yazılmamış saniyeleri (Firebase/FirebaseSureSayaci.swift).
    func senkronlanmamisSureSn() -> Int64 {
        return FirebaseSureSayaci.ortak.bekleyenSn
    }

    func rozetDurumBelgesi(uid: String) async throws -> [String: Any]? {
        let ref: DocumentReference = db.document(BadgeProgressFirestore.shared.badgeStateDocumentPath(uid: uid))
        let anlik: DocumentSnapshot = try await ref.getDocument()
        guard anlik.exists, let ham = anlik.data() else { return nil }
        return FirebaseVeri.duzlestir(ham)
    }

    /// ProfileFragment.kt:859-867: kendi profilinde eksik varsayılan alanlar `set(merge)`.
    func rozetVarsayilanlariniYaz(uid: String, alanlar: [String: Any]) async {
        guard !alanlar.isEmpty, uid == benimUid else { return }
        if FirebaseC2.senaryodaKapali("profil rozet varsayılanları") { return }
        let ref: DocumentReference = db.document(BadgeProgressFirestore.shared.badgeStateDocumentPath(uid: uid))
        let veri: [String: Any] = FirebaseVeri.yazimIcin(alanlar, zamanAlanlari: [])
        do {
            try await ref.setData(veri, merge: true)
            FirebaseVeri.yaz("profil rozet varsayılanları yazıldı (merge) alanlar: \(FirebaseVeri.yazilanAlanlar(veri))")
        } catch {
            FirebaseVeri.yaz("profil rozet varsayılanları HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
        }
    }

    /// `cupWayProgress/progress` (rules :380 okuma imzalı herkese açık). Kendi profilinde eksik alan 200 (yalnızca gösterim).
    func kupaIlerlemeBelgesi(uid: String) async throws -> [String: Any]? {
        let anlik: DocumentSnapshot = try await kullanici(uid).collection("cupWayProgress").document("progress").getDocument()
        var belge: [String: Any]? = (anlik.exists ? anlik.data() : nil).map { FirebaseVeri.duzlestir($0) }
        if uid == benimUid {
            var tam: [String: Any] = belge ?? [:]
            for alan in FirebaseProfilDeposu.kupaAlanlari where tam[alan] == nil {
                tam[alan] = 200
            }
            belge = tam
        }
        return belge
    }

    // MARK: Abaküs önizlemesi

    func onizlemeBoncukTipi(uid: String) async -> String? {
        let anlik: DocumentSnapshot? = try? await kullanici(uid).collection("abacusCustomization").document("state").getDocument()
        return anlik?.data()?["previewBeadType"] as? String
    }

    func sahipOlunanBoncuklar(uid: String) async -> [String: Int] {
        guard uid == benimUid else { return [:] }
        let servis = FirebaseSahiplikServisi(uid: uid)
        let kayitlar: [String: OzellestirmeBoncukKaydi] = await withCheckedContinuation {
            (devam: CheckedContinuation<[String: OzellestirmeBoncukKaydi], Never>) in
            servis.boncuklariYukle { sonuc in
                devam.resume(returning: sonuc)
            }
        }
        var adetler: [String: Int] = [:]
        for (tip, kayit) in kayitlar where kayit.adet > 0 {
            adetler[tip] = kayit.adet
        }
        return adetler
    }

    /// Android setPreviewBeadType: `{previewBeadType, updatedAt: Timestamp.now()}` merge (kullanıcı ok dokunuşuyla).
    func onizlemeBoncukTipiniYaz(uid: String, tip: String) async {
        guard uid == benimUid else { return }
        let ref: DocumentReference = kullanici(uid).collection("abacusCustomization").document("state")
        let veri: [String: Any] = ["previewBeadType": tip, "updatedAt": Timestamp(date: Date())]
        do {
            try await ref.setData(veri, merge: true)
            FirebaseVeri.yaz("profil previewBeadType yazıldı (merge)")
        } catch {
            FirebaseVeri.yaz("profil previewBeadType HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
        }
    }

    // MARK: Takip

    func takipEdiyorMuyum(hedefUid: String) async throws -> Bool {
        let ben: String = benimUid
        guard !ben.isEmpty else { return false }
        let anlik: DocumentSnapshot = try await db.document(FollowRules.shared.followerDocPath(targetUid: hedefUid, myUid: ben)).getDocument()
        return anlik.exists
    }

    /// Tek batch: `users/{hedef}/followers/{ben}` = benim kodum/adım, `users/{ben}/following/{hedef}` = hedefin kodu/adı;
    /// alanlar `userId`, `name`, `followedAt` (Timestamp.now()). Merge'süz set (Android ile aynı).
    func takipEt(hedefUid: String, hedefKod: String, hedefAd: String) async throws {
        guard let bilgi = oturum else { throw ProfilHata.diger("Oturum yok") }
        let kurallar = FollowRules.shared
        let simdi = Timestamp(date: Date())
        let benimKayit: [String: Any] = [
            kurallar.FIELD_USER_ID: bilgi.kullaniciKodu, kurallar.FIELD_NAME: bilgi.ad, kurallar.FIELD_FOLLOWED_AT: simdi
        ]
        let hedefKayit: [String: Any] = [
            kurallar.FIELD_USER_ID: hedefKod, kurallar.FIELD_NAME: hedefAd, kurallar.FIELD_FOLLOWED_AT: simdi
        ]
        let toplu: WriteBatch = db.batch()
        toplu.setData(benimKayit, forDocument: db.document(kurallar.followerDocPath(targetUid: hedefUid, myUid: bilgi.uid)))
        toplu.setData(hedefKayit, forDocument: db.document(kurallar.followingDocPath(myUid: bilgi.uid, targetUid: hedefUid)))
        do {
            try await toplu.commit()
            FirebaseVeri.yaz("takip yazıldı (followers + following, batch)")
        } catch {
            FirebaseVeri.yaz("takip HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            throw error
        }
    }

    func takibiBirak(hedefUid: String) async throws {
        let ben: String = benimUid
        guard !ben.isEmpty else { throw ProfilHata.diger("Oturum yok") }
        let toplu: WriteBatch = db.batch()
        for yol in ProfileFragmentLogic.shared.unfollowDeletePaths(myUid: ben, targetUid: hedefUid) {
            toplu.deleteDocument(db.document(yol))
        }
        do {
            try await toplu.commit()
            FirebaseVeri.yaz("takip bırakıldı (batch delete)")
        } catch {
            FirebaseVeri.yaz("takip bırakma HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            throw error
        }
    }

    func takipEttiklerim() async -> Set<String> {
        let ben: String = benimUid
        guard !ben.isEmpty else { return [] }
        let anlik: QuerySnapshot? = try? await kullanici(ben).collection(FollowRules.shared.SUBCOLLECTION_FOLLOWING).getDocuments()
        return Set((anlik?.documents ?? []).map { $0.documentID })
    }

    /// FollowersFollowingFragment.kt:127-195: `orderBy(followedAt, DESC)`; `name` ya da `userId` yoksa atlanır.
    func takipListesi(sekme: Int) async throws -> [ProfilTakipKaydi] {
        let ben: String = benimUid
        guard !ben.isEmpty else { return [] }
        let kurallar = FollowRules.shared
        let koleksiyon: String = sekme == 0 ? kurallar.SUBCOLLECTION_FOLLOWING : kurallar.SUBCOLLECTION_FOLLOWERS
        let anlik: QuerySnapshot = try await kullanici(ben).collection(koleksiyon)
            .order(by: kurallar.FIELD_FOLLOWED_AT, descending: true)
            .getDocuments()
        var liste: [ProfilTakipKaydi] = []
        for belge in anlik.documents {
            let veri: [String: Any] = belge.data()
            guard let ad = veri[kurallar.FIELD_NAME] as? String, let kod = veri[kurallar.FIELD_USER_ID] as? String else { continue }
            liste.append(ProfilTakipKaydi(uid: belge.documentID, ad: ad, kullaniciKodu: kod))
        }
        FirebaseVeri.yaz("takip listesi (\(koleksiyon)) okundu: \(liste.count) kayıt")
        return liste
    }

    /// `publicProfiles/{uid}.avatarConfig`; 30'luk `whereIn(documentId)` parçaları.
    func acikAvatarlar(uidler: [String]) async throws -> [String: String] {
        var sonuc: [String: String] = [:]
        let parcaBoyu: Int = Int(LessonLeaderboardRepository.shared.AVATAR_QUERY_CHUNK)
        var bas: Int = 0
        while bas < uidler.count {
            let parca: [String] = Array(uidler[bas..<min(bas + parcaBoyu, uidler.count)])
            bas += parcaBoyu
            let anlik: QuerySnapshot = try await db.collection(FollowRules.shared.COLLECTION_PUBLIC_PROFILES)
                .whereField(FieldPath.documentID(), in: parca)
                .getDocuments()
            for belge in anlik.documents {
                if let config = belge.data()[AvatarRules.shared.FIRESTORE_FIELD] as? String {
                    sonuc[belge.documentID] = config
                }
            }
        }
        return sonuc
    }

    /// AddFriendFragment.kt:150-285: `name` ve `userId` önek sorguları (`>= q`, `<= FriendSearchRules.queryEnd(q)`),
    /// `limit(sayfaBoyu)`, devamda `startAfter(sonBelge)`. Eksik alanlı ve kendi kaydımız atılır; hatalar yutulur.
    func ara(sorgu: String, sayfaBoyu: Int, devam: Bool) async -> [ProfilAramaSonucu] {
        if !devam || sorgu != sonArama {
            sonArama = sorgu
            sonAdBelgesi = nil
            sonKodBelgesi = nil
        }
        let kurallar = FollowRules.shared
        let son: String = FriendSearchRules.shared.queryEnd(query: sorgu)
        let benimKodum: String = oturum?.kullaniciKodu ?? ""
        let koleksiyon: CollectionReference = db.collection(kurallar.COLLECTION_PUBLIC_PROFILES)
        var sonuclar: [ProfilAramaSonucu] = []
        for alan in [kurallar.FIELD_NAME, kurallar.FIELD_USER_ID] {
            var q: Query = koleksiyon
                .whereField(alan, isGreaterThanOrEqualTo: sorgu)
                .whereField(alan, isLessThanOrEqualTo: son)
                .limit(to: sayfaBoyu)
            let onceki: DocumentSnapshot? = alan == kurallar.FIELD_NAME ? sonAdBelgesi : sonKodBelgesi
            if devam, let sonBelge = onceki {
                q = q.start(afterDocument: sonBelge)
            }
            guard let anlik = try? await q.getDocuments() else { continue }
            if let sonBelge = anlik.documents.last {
                if alan == kurallar.FIELD_NAME {
                    sonAdBelgesi = sonBelge
                } else {
                    sonKodBelgesi = sonBelge
                }
            }
            for belge in anlik.documents {
                let veri: [String: Any] = belge.data()
                guard let ad = veri[kurallar.FIELD_NAME] as? String,
                      let kod = veri[kurallar.FIELD_USER_ID] as? String,
                      kod != benimKodum else { continue }
                sonuclar.append(ProfilAramaSonucu(
                    uid: belge.documentID, ad: ad, kullaniciKodu: kod,
                    avatarConfig: veri[AvatarRules.shared.FIRESTORE_FIELD] as? String
                ))
            }
        }
        FirebaseVeri.yaz("arkadaş arama: \(sonuclar.count) sonuç (sorgu uzunluğu \(sorgu.count))")
        return sonuclar
    }

    // MARK: Avatar ve profil düzenleme

    var yerelAvatar: String? {
        get { return yerelAvatarlar[benimUid] }
        set { yerelAvatarlar[benimUid] = newValue }
    }

    /// AvatarStore.save: `users/{uid}.update("avatarConfig", …)`; hata olursa yerel kopya kalır (çağıran tutar).
    func avatarKaydet(_ config: String) async throws {
        let ben: String = benimUid
        guard !ben.isEmpty else { throw ProfilHata.diger("Oturum yok") }
        do {
            try await kullanici(ben).updateData([AvatarRules.shared.FIRESTORE_FIELD: config])
            FirebaseVeri.yaz("avatarConfig yazıldı (update), uzunluk \(config.count)")
        } catch {
            FirebaseVeri.yaz("avatarConfig HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            throw ProfilHata.veritabani
        }
    }

    /// EditProfileFragment.kt:104-141: önce Auth displayName (hata `.kimlik`), sonra `users/{uid}.name` (hata `.veritabani`).
    func adGuncelle(_ ad: String) async throws {
        guard let k = Auth.auth().currentUser else { throw ProfilHata.kimlik }
        let istek: UserProfileChangeRequest = k.createProfileChangeRequest()
        istek.displayName = ad
        do {
            try await istek.commitChanges()
        } catch {
            FirebaseVeri.yaz("ad güncelleme (Auth) HATA \(FirebaseVeri.hataKodu(error, ayrinti: false))")
            throw ProfilHata.kimlik
        }
        do {
            try await kullanici(k.uid).updateData([AuthRules.shared.FIELD_NAME: ad])
            FirebaseVeri.yaz("ad güncellendi (Auth + users.name)")
        } catch {
            FirebaseVeri.yaz("ad güncelleme (users) HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            throw ProfilHata.veritabani
        }
    }

    /// Auth updatePassword; son giriş eskiyse (17014 requiresRecentLogin) `.yenidenGirisGerekli`.
    func parolaGuncelle(_ parola: String) async throws {
        guard let k = Auth.auth().currentUser else { throw ProfilHata.diger("Oturum yok") }
        do {
            try await k.updatePassword(to: parola)
            FirebaseVeri.yaz("parola güncellendi")
        } catch {
            let ns: NSError = error as NSError
            FirebaseVeri.yaz("parola güncelleme HATA \(FirebaseVeri.hataKodu(error, ayrinti: false))")
            if ns.domain == "FIRAuthErrorDomain" && ns.code == 17014 {
                throw ProfilHata.yenidenGirisGerekli
            }
            throw ProfilHata.diger(ns.localizedDescription)
        }
    }

    // MARK: Hesap

    /// AuthManager.logout karşılığı: gerçek oturum kapanır (yönetici ayrıca dinleyicileri söker). FCM jetonu iOS'ta yok.
    func cikisYap() {
        yedek.cikisYap()
        FirebaseOrtam.ortak.kimlik.oturumuKapat()
    }

    /// AccountDeletionHelper.performCompleteAccountDeletion (yeniden giriş denetimi ekranda yapıldı):
    ///   1. takipçilerimin `following/{ben}` kaydı, 2. takip ettiklerimin `followers/{ben}` kaydı (hatalar yutulur),
    ///   3. kendi alt koleksiyonlarım (followers, following, lessonProgress/*/items + kısım belgesi, tek belgeliler,
    ///      düz koleksiyonlar; AccountDeletionRules; 450'lik batch'ler; hatalar yutulur),
    ///   4. `users/{ben}` silinir (hata → işlem başarısız), 5. Auth kaydı silinir (17014 → yeniden giriş).
    /// Sunucu `cleanupUserOnDelete` (index.js:1831) gerisini temizler. DEBUG test senaryosu açılışında ÇALIŞMAZ.
    func hesabiSil() async -> ProfilHesapSilmeSonucu {
        #if DEBUG
        if let senaryo = FirebaseTestSenaryosu.istenen {
            FirebaseVeri.yaz("hesap silme REDDEDİLDİ: test senaryosu (\(senaryo)) açılışında hiçbir zaman çalışmaz")
            return .hata("Test senaryosunda hesap silme kapalı.")
        }
        #endif
        guard let k = Auth.auth().currentUser else {
            return .hata(AccountDeletionRules.shared.MESSAGE_USER_NOT_FOUND)
        }
        let ben: String = k.uid
        let kurallar = AccountDeletionRules.shared
        let benimBelgem: DocumentReference = kullanici(ben)
        FirebaseVeri.yaz("hesap silme başladı (kullanıcı eylemi)")

        // 1–2. Karşı taraftaki takip kayıtları.
        if let takipciler = try? await benimBelgem.collection(kurallar.SUBCOLLECTION_FOLLOWERS).getDocuments() {
            for belge in takipciler.documents {
                try? await db.document(kurallar.followingRefPath(followerUid: belge.documentID, myUid: ben)).delete()
            }
        }
        if let takipEdilenler = try? await benimBelgem.collection(kurallar.SUBCOLLECTION_FOLLOWING).getDocuments() {
            for belge in takipEdilenler.documents {
                try? await db.document(kurallar.followerRefPath(followingUid: belge.documentID, myUid: ben)).delete()
            }
        }

        // 3. Kendi alt koleksiyonları.
        await koleksiyonuSil(benimBelgem.collection(kurallar.SUBCOLLECTION_FOLLOWERS))
        await koleksiyonuSil(benimBelgem.collection(kurallar.SUBCOLLECTION_FOLLOWING))
        if let kisimlar = try? await benimBelgem.collection(kurallar.SUBCOLLECTION_LESSON_PROGRESS).getDocuments() {
            for kisim in kisimlar.documents {
                await koleksiyonuSil(kisim.reference.collection(kurallar.SUBCOLLECTION_LESSON_PROGRESS_ITEMS))
                try? await kisim.reference.delete()
            }
        }
        for cift in kurallar.SINGLE_DOC_SUBCOLLECTIONS {
            guard let koleksiyon = cift.first.map({ $0 as String }), let belge = cift.second.map({ $0 as String }) else { continue }
            try? await benimBelgem.collection(koleksiyon).document(belge).delete()
        }
        for koleksiyon in kurallar.LEAF_SUBCOLLECTIONS {
            await koleksiyonuSil(benimBelgem.collection(koleksiyon))
        }

        // 4. users/{uid}.
        do {
            try await benimBelgem.delete()
        } catch {
            FirebaseVeri.yaz("hesap silme users belgesi HATA \(FirebaseVeri.hataKodu(error, ayrinti: true))")
            return .hata("Kullanıcı Firestore belgesi silinemedi: \(error.localizedDescription)")
        }
        // 5. Auth kaydı.
        do {
            try await k.delete()
        } catch {
            let ns: NSError = error as NSError
            FirebaseVeri.yaz("hesap silme Auth HATA \(FirebaseVeri.hataKodu(error, ayrinti: false))")
            if ns.domain == "FIRAuthErrorDomain" && ns.code == 17014 {
                return .yenidenGirisGerekli
            }
            return .hata("Kullanıcı Auth hesabı silinemedi: \(ns.localizedDescription)")
        }
        yerelAvatarlar[ben] = nil
        FirebaseVeri.yaz("hesap silme tamam")
        return .basarili
    }

    /// Android deleteAllDocsInCollection: okunamazsa dönülür; 450'lik batch'lerle silinir, hatalar yutulur.
    private func koleksiyonuSil(_ koleksiyon: CollectionReference) async {
        guard let anlik = try? await koleksiyon.getDocuments(), !anlik.documents.isEmpty else { return }
        let boy: Int = Int(AccountDeletionRules.shared.DELETE_BATCH_SIZE)
        var bas: Int = 0
        while bas < anlik.documents.count {
            let toplu: WriteBatch = db.batch()
            for belge in anlik.documents[bas..<min(bas + boy, anlik.documents.count)] {
                toplu.deleteDocument(belge.reference)
            }
            bas += boy
            try? await toplu.commit()
        }
    }

    // MARK: Geri bildirim (kapsam dışı)

    var geriBildirimZamanlari: String {
        get { return yedek.geriBildirimZamanlari }
        set { yedek.geriBildirimZamanlari = newValue }
    }

    /// Kapsam dışı (Aşama C2): `feedback` koleksiyonuna YAZILMAZ; sahte depo gibi belge yalnızca kurulur.
    func geriBildirimGonder(mesaj: String) async throws {
        FirebaseVeri.yaz("geri bildirim kapsam dışı: canlıya yazılmadı (uzunluk \(mesaj.count))")
        try await yedek.geriBildirimGonder(mesaj: mesaj)
    }
}
