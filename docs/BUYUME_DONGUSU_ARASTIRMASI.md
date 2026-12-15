# Büyüme döngüsü araştırması — kullanıcının kullanıcı getirmesi (07.11.2026)

Bu belge araştırma ve öneridir; kod yazılmadı. Amaç: Sorobit'in büyümesini "her video X indirme"
doğrusal hâlinden, **kullanıcının yeni kullanıcı getirdiği** bir döngüye çevirmek için uygulamaya
neyin eklenmesi gerektiğini belirlemek.

**Kısa sonuç:** İlk kurulacak döngü **veli paylaşım döngüsü** olmalı (haftalık Sobi karnesi +
meydan okuma bağlantısı → WhatsApp → atıflı kurulum). Gerekçe: hedef kitle (anneler) WhatsApp'ta,
mevcut veri (kural ustalığı, seri, veli paneli) kartın içeriğini zaten üretiyor, Sobi odaklı ürün
yönüyle çatışmıyor ve iki taraflı (öğretmen + veli) bir pazar kurmayı gerektirmiyor. Öğretmen/sınıf
döngüsü teknik olarak en hazır parça ama Türkiye'de taşıyıcısı (okul öğretmeni) yok; bunu
aşağıda dürüstçe tartışıyorum.

---

## 0. Terimler

- **Büyüme döngüsü (growth loop):** bir kullanıcının ürünü kullanırken ürettiği şeyin (paylaşım,
  davet, sınıf) yeni kullanıcı getirmesi; yeni gelenin de aynı şeyi üretmesi. Huniden farkı:
  çıktı tekrar girdiye dönüyor.
- **K-faktörü (viral katsayı):** 100 kullanıcının belli bir sürede getirdiği yeni kullanıcı sayısı
  / 100. `K = i × c` → `i` = kullanıcı başına gönderilen davet/paylaşım, `c` = bir paylaşımın
  kuruluma dönüşme oranı. K = 0,2 demek: 100 kullanıcı 20 yeni kullanıcı getiriyor. K < 1 olan
  döngü kendi başına patlamaz ama **her reklam/videonun etkisini çarpar**: toplam = ilk gelen ×
  1 / (1 − K). K = 0,3 → her 100 organik indirme ~143'e döner.
- **Derin bağlantı (deep link):** uygulamada belirli bir ekranı açan bağlantı. **Ertelenmiş derin
  bağlantı (deferred):** uygulama yüklü değilse önce Play'e gider, kurulumdan sonra ilk açılışta
  yine o ekrana/bağlama düşer.
- **Atıf (attribution):** yeni kullanıcının hangi paylaşımdan, kimin kodundan geldiğini bilmek.
- **Veli kapısı (parent gate):** çocukların kolayca geçemeyeceği küçük bir engel (ör. "yirmi
  yedi çarpı üç kaç?" yazıyla), dışarıya bağlantı/paylaşım/satın almadan önce.

---

## 1. Sorobit'te bugün neler var (döngüye yakınlık)

| Parça | Nerede | Döngüye yakınlık |
|---|---|---|
| Sınıf açma, sınıf kodu, kullanıcı adıyla davet, katılma/ayrılma | `functions/classes.js`, `createClass`/`joinClassByCode`/`inviteStudentToClass`; `TeacherClassesFragment`, `TeacherClassDetailFragment`, `StudentClassFragment` | **Yüksek** (öğretmen döngüsünün çekirdeği hazır) |
| Sınıf kodunu paylaşma | `TeacherClassDetailFragment.kt:165` — yalnızca düz metin `ACTION_SEND` | Orta: bağlantı yok, Play'e götürmüyor, atıf yok |
| Ödev verme + "12 öğrenciden 8'i bitirdi" + bitiş bildirimi | `HomeworkCreateFragment`, `onHomeworkProgressWritten` | Yüksek (öğretmene değer üretiyor) |
| Kural kural başarı, "Bu hafta" kartı, ustalık seviyeleri | `HomeworkRuleStatsFragment`, `RuleProgress.kt`, `homeworkRuleStats/{uid}` | **Yüksek** (haftalık karnenin verisi hazır) |
| Veli paneli | `ParentPanelFragment` + `ParentReportRepository` (biten ders, süre, son 7 gün, seri, en zor ders) | Orta: yalnızca çocuğun telefonunda, velinin ayrı hesabı/bildirimi yok |
| Veli e-postası | `parentalConsents/{uid}.parentEmail` (yalnızca 13 yaş altı kayıtlarda) | **Gizli koz:** veliye doğrudan ulaşılan tek kanal; bugün yalnızca onay kodu için kullanılıyor |
| Arkadaş arama/takip, başkasının profili | `AddFriendFragment`, `FollowersFollowingFragment`, `onFollowerCreated` | Orta: uygulama içi; dışarıdan arkadaş getirmiyor |
| Liderlik, sezon, kupa yarışları | `LessonLeaderboardRepository`, `submitLeaderboardScore`, `CupFragment` (tablolarda sahte oyuncular var) | Düşük: rekabet var ama "arkadaşını yarışa çağır" yok |
| Rozetler, seri kilometre taşları | `BadgeFragment`, `StreakMilestones.kt` | Orta: paylaşılabilir an üretiyor ama paylaşma düğmesi yok |
| Ücretsiz deneme süresi | `BillingManager.freeTrialDays()` (Play'deki teklif) | Ödül olarak kullanılabilir |
| İlk 100'e 1 ay Pro | `functions/launchGift.js` (`giftProUntil`) | **Ödül altyapısı hazır**: "davet ödülü = X gün Pro" aynı alanla verilebilir |
| "Bizi nereden duydun?" | `AnalyticsLogger.logAcquisitionSource` (olay + kullanıcı özelliği) | Kaba atıf; seçeneklerde "arkadaş/veli önerdi", "WhatsApp grubu" olup olmadığına bakılmalı |
| Puan isteme | `AppRatingManager.kt` (1 dersten sonra; yorumda "testing" notu var) | Döngü değil ama mağaza dönüşümünü etkiler |
| Bildirimler | `MyFirebaseMessagingService.kt`, sunucuda sezon/seri/enerji/deneme bildirimleri | Yalnızca çocuğun cihazına gidiyor; veliye gitmiyor |
| Ekran kaydı servisi | `ScreenRecordingService` (öğretmen danışması için, MediaProjection + mikrofon) | İçerik döngüsü için kullanılmamalı (aşağıda) |
| App Links dosyası | `public/.well-known/assetlinks.json` (Firebase Hosting) | **Hatalı:** `package_name` = `com.example.app` (doğrusu `com.numigo.app`), parmak izi büyük ihtimalle Play App Signing'inki değil; manifestte `autoVerify`'li `https` intent-filter yok |
| Kurulum atıfı | Play Install Referrer kütüphanesi yok, Dynamic Links yok | **Eksik:** kimin getirdiği bugün bilinemiyor |
| Paylaşılabilir görsel | Hiçbir ekranda görsel/kart paylaşımı yok (`FileProvider` + `EXTRA_STREAM` yok) | **Eksik** |

Özet: **içerik ve ödül tarafı hazır, dağıtım ve atıf tarafı hiç yok.** Hangi döngü seçilirse
seçilsin ortak altyapı aynı: (1) paylaşılabilir kart/bağlantı, (2) bağlantının Play'e ve kurulumdan
sonra doğru ekrana götürmesi, (3) kimin getirdiğinin kaydı, (4) ödül.

---

## 2. Ortak altyapı (her döngünün ön koşulu) — toplam **M**

1. **Paylaşım bağlantısı:** `https://<hosting-alanı>/d/<kod>` biçiminde kısa bağlantı. Firebase
   Hosting zaten var; küçük bir sayfa (veya Hosting rewrite → Cloud Function) bağlantıyı:
   uygulama yüklüyse App Link ile açar, değilse
   `play.google.com/store/apps/details?id=com.numigo.app&referrer=utm_source%3Dref%26utm_medium%3Dweekly%26utm_campaign%3D<kod>`
   adresine yönlendirir. Sayfa aynı zamanda WhatsApp önizlemesi için `og:image` (kartın görseli)
   taşır. **S–M**
   - Not: Firebase Dynamic Links 25.08.2025'te kapandı, yerine Google bir şey sunmadı
     ([Pragmatic Engineer](https://blog.pragmaticengineer.com/google-shutting-down-firebase-dynamic-links/),
     [BoostOps özeti](https://boostops.io/blog/firebase-dynamic-links-alternatives/)). Ücretli
     servis (Branch, AppsFlyer) bu ölçekte gereksiz; App Links + Install Referrer yeterli.
2. **App Links düzeltmesi:** `assetlinks.json`'da paket adı ve Play Console'daki "Uygulama imzalama
   anahtarı" SHA-256'sı; manifestte `android:autoVerify="true"` + `https` + `/d/` yolu.
   ([Android App Links](https://developer.android.com/training/app-links)) **S**
3. **Install Referrer:** `com.android.installreferrer:installreferrer` ile ilk açılışta referrer
   okunur, `utm_campaign` içindeki kod sunucuya (ör. `claimReferral` callable) gönderilir.
   ([Play Install Referrer](https://developer.android.com/google/play/installreferrer)) Firebase
   Analytics, Play referrer'daki `utm_*` değerlerini `first_open` kampanyasına kendiliğinden
   yazıyor olmalı — **yayından önce bir test bağlantısıyla doğrulanmalı** (doğrulanmadı). **S**
4. **Davet/atıf kaydı (sunucu):** `referralCodes/{kod}` → sahibi `uid`, tür (karne / meydan okuma /
   sınıf); `referrals/{yeniUid}` → kimin kodu, ne zaman, ödül verildi mi. Yeni kullanıcı **ders 2'yi
   bitirince** (kopma analizinde 98 → 14 adımı) ödül verilir; böylece sahte hesapla ödül toplamak
   anlamsızlaşır. `launchGift.js`'deki transaction + defter kalıbı aynen kullanılabilir. **M**
5. **Kart görseli üretimi:** Android'de bir `View`'i bitmap'e çizip `FileProvider` ile
   `EXTRA_STREAM` + metin (bağlantı dahil) paylaşmak. WhatsApp görsel + açıklama metnini birlikte
   alıyor. Paylaşılan uygulamayı öğrenmek için `Intent.createChooser(intent, title, IntentSender)` →
   `EXTRA_CHOSEN_COMPONENT` (ölçüm için). **S–M**
6. **Veli kapısı:** paylaşma düğmesi çocuğun ekranında durur ama dışarıya çıkmadan önce veli kapısı
   açılır (Families politikası: dış bağlantı ve kişisel bilgi alışverişi yetişkin eylemi ister).
   **S**

---

## 3. Döngü 1 — Öğretmen / sınıf döngüsü

### (a) Nasıl çalışır, örnekler

Öğretmen ücretsiz sınıf açar → öğrencileri (genelde 20–30) kurdurur → veli eve giden mektup ya da
bildirimle çocuğun ilerlemesini görür → bir kısmı ücretli paket alır → öğretmen meslektaşına anlatır.
Tek bir öğretmen kararı 20–30 kurulum getirdiği için K bu döngüde en yüksektir.

- **Prodigy Math:** öğretmene tamamen ücretsiz; gelir velinin aldığı üyelikten. Kurucu,
  kayıtlı velilerin %5'ten azının üyelik aldığını ve bunun öğretmen tarafını ücretsiz tuttuğunu
  söylüyor ([Prodigy kurucu röportajı](https://www.prodigygame.com/blog/alex-rohan-interview)).
  Öğretmen panelinde sınıf kodu, veliye "çocuğunun hesabını bağla" akışı
  ([bağlama yardımı](https://prodigygame.zendesk.com/hc/en-us/articles/204983259),
  [öğretmenin veliyi davet etmesi](https://prodigygame.zendesk.com/hc/en-us/articles/360043488672)),
  okulların gönderdiği hazır veli mektupları. Eleştiri: oyun içinde üyelik reklamı çok ağır
  ([bağımsız inceleme](https://nibble-app.com/blog/prodigy-review)). Prodigy'yi taşıyan şey
  **müfredata uygun** olması: öğretmen onu ders saatinde kullanabiliyor.
- **ClassDojo:** büyümesi "%100 organik, ağızdan ağıza" ([Seri C duyurusu](https://prnewswire.com/news-releases/classdojo-raises-35-million-series-c-building-worlds-most-loved-consumer-brand-in-education-300804152.html));
  pazarlamaya para harcamadan öğretmenden öğretmene, okul müdürü üzerinden yayıldı
  ([Business Insider](https://www.businessinsider.in/this-startup-with-a-very-non-silicon-valley-thesis-is-going-viral-among-teachers-and-parents/articleshow/53120621.cms)).
  Öğretmen, veli ve öğrenci için ücretsiz; gelir veliye satılan ClassDojo Plus (~4,99 $/ay,
  [TechCrunch 2019](https://techcrunch.com/2019/02/28/classdojo-an-app-to-help-teachers-and-parents-communicate-better-raises-35m)).
  Asıl kanca: öğretmen **veliyle iletişimi** buradan yapıyor, veli de bu yüzden kurmak zorunda.
- **Kahoot / Seesaw:** Kahoot'ta öğretmen oyunu açar, öğrenci kurulum yapmadan PIN'le girer; her
  ders bir vitrin. Seesaw'da öğrenci çalışması veliye akar (portfolyo). İkisinde de öğretmen
  bedava, okul/bölge lisansı ücretli (genel bilgi; sayı vermiyorum).

Ortak desen: **öğretmen hiç para ödemez; ödeyen veli veya okuldur; öğretmenin zaten yaptığı bir
işi (ödev, veliyle iletişim, sınıf yönetimi) kolaylaştırır.**

### (b) Sorobit'te olanlar

Çekirdek bitmiş: sınıf, kod, davet, ödev, ödev başarısı, öğretmenin öğrenci ilerlemesini görmesi,
öğretmene bildirim. Canlıda tek kurs ("Sennin School") ve tek öğretmen bağlı. Eksik olanlar:
öğretmenin kendi başına kaydolup sınıf açması onaylı öğretmen sürecine bağlı
(`TeacherApprovalGate`), öğretmenin kodu bağlantıyla paylaşamaması, velinin ayrı bir yüzünün
olmaması, öğretmen için hazır veli mektubu/afişi olmaması.

### (c) Eklenmesi gerekenler

| Özellik | Ekran/akış | İş |
|---|---|---|
| Sınıf daveti bağlantısı | Sınıf ekranında "Velilere gönder" → görsel + `/d/<sınıfKodu>` bağlantısı; kurulumdan sonra kod kendiliğinden doluyor (`joinClassByCode`) | S (ortak altyapı üstüne) |
| Basılabilir veli mektubu / QR | Sınıf ekranında PDF/PNG: QR + 3 adım; kurslar sınıfa asar | S |
| Kendi başına öğretmen kaydı | Onay beklemeden "deneme sınıfı" (en çok 30 öğrenci, soru havuzu kapalı) | M |
| Veli haftalık özeti (sınıflı öğrenci) | Döngü 2'deki karne, altında "Öğretmen: X" satırı | Döngü 2 ile ortak |
| Öğretmenden öğretmene | Öğretmen ekranında "Bir meslektaşına öner" (kod + ödül: sınıf kotası artışı) | S |
| Sınıf için toplu Pro | Kurs/okul lisansı: kodu olan sınıfa X ay Pro (sunucuda `giftProUntil` gibi) | M |

### (d) Ölçüm

- Tahmini K: bir öğretmen sınıf açarsa 10–25 kurulum (öğretmen başına). Ama bu K öğretmen
  sayısıyla çarpılır; Türkiye'de görünür soroban/mental aritmetik noktası ~250 (tahmini,
  `docs/SOROBAN_KURS_PAZARI.md`), bireysel eğitmenlerle birkaç kat. Öğretmenden öğretmene yayılma
  katsayısı bilinmiyor.
- GA4 olayları (kırılım olay adında, parametresiz): `class_invite_share`, `class_join_link`
  (bağlantıdan katıldı), `class_join_code` (elle kod), `teacher_refer_share`. Sunucu tarafında
  sınıf başına öğrenci sayısı zaten `members`'tan sayılabiliyor.

### (e) Riskler ve dürüst değerlendirme

- **Ürün yönü kararıyla çatışma:** 01.11.2026 kararı "eğitmen/sınıf/ödev kenarda, açık pencere;
  odak Sobi'nin eksiğe göre ödev/test vermesi". Bu döngü o pencereyi yeniden açmayı gerektirir.
- **Türkiye'de taşıyıcı yok:** Prodigy ve ClassDojo'yu yayan okul öğretmeni. Soroban MEB
  müfredatında yok (MEB onaylı programlarda da yok, aynı belge), dolayısıyla ilkokul öğretmeninin
  bunu ödev aracı yapma sebebi zayıf. Kalan taşıyıcı kurslar: az ve yoğun (Menar + Mega Hafıza
  noktaların ~%60'ı). Bu bir **dağıtım anlaşması** (B2B2C) işidir, kendini besleyen bir döngü
  değil: bir zincirle anlaşma büyük sıçrama getirebilir, ama öğretmenden öğretmene viral yayılma
  beklemek gerçekçi değil (tahmini yargı).
- **Hindistan/Endonezya'da durum farklı olabilir:** orada abaküs kursu zincirleri (UCMAS vb.) çok
  daha büyük; büyük pazara açılırken bu döngü yeniden değerlendirilmeli.
- **Öneri:** Yeni öğretmen özelliği yazma. Yalnızca **sınıf kodu bağlantısı + veli mektubu (S)**
  ortak altyapı bittiğinde ucuza eklenebilir; bir kurs zinciri ilgi gösterirse pencere açılır.
  Sobi'nin verdiği ödev, öğretmen ödeviyle aynı motoru (`HomeworkEngine`) kullandığı için kurs
  geldiğinde ekstra iş az.

---

## 4. Döngü 2 — Veli paylaşım döngüsü (önerilen ilk döngü)

### (a) Nasıl çalışır, örnekler

Uygulama haftada bir (ve büyük anlarda) **gurur duyulacak, gösterilebilir** bir kart üretir → veli
onu sınıf WhatsApp grubuna, aile grubuna veya Instagram hikâyesine koyar → diğer veliler "bu ne?"
diye bağlantıya basar → Play → kurulum → kendi çocukları için kart üretir.

- **Duolingo Yıl Özeti / seri kartları:** ekip bağlantı yerine "paylaşılabilir istatistik kartı"nı
  en verimli seçenek olarak seçmiş; milyonlarca kişi paylaşıyor ve 2021'de kampanyadan sonra yeni
  kullanıcıda belirgin sıçrama görülmüş (şirketin kendi yorumu, kontrollü ölçüm değil)
  ([Duolingo blog](https://blog.duolingo.com/year-in-review-behind-the-scenes),
  [2020 yazısı](https://blog.duolingo.com/duolingo-2020-year-in-review)). Seri kilometre taşlarında
  da paylaşım ekranı var ([seri animasyonu](https://blog.duolingo.com/streak-milestone-design-animation)).
- **Wordle tipi sonuç kartı:** sonucu söyleyip cevabı söylemeyen, merak uyandıran kart (genel bilgi).
- **Türkiye bağlamı:** WhatsApp en çok kullanılan uygulama; TÜİK 2026 araştırmasında 16–74 yaşta
  ~%90 ([Türkgün, TÜİK 2026](https://www.turkgun.com/bilim-teknoloji/turkiyenin-internet-kullanim-orani-yuzde-923e-cikti-en-cok-whatsapp-youtube-ve-instagram-kullaniliyor/390429)).
  İlkokulda sınıf veli grupları çok yaygın (gözlem; sayı bulamadım). Instagram'da takipçilerin
  %35'i kadın ve %40,6'sı Türkiye'de — yani Instagram hedef anneye zayıf ulaşıyor; WhatsApp veli
  grubu doğrudan hedef kitle.

### (b) Sorobit'te olanlar

Kartın içeriği hazır: `homeworkRuleStats` (kural ustalığı, son 7 gün vs önceki 7 gün), seri,
ders sayısı, çalışma süresi (`ParentReportRepository.Summary`), rozet seviye atlamaları
(`logBadgeLevelUp`), Sobi'nin kural seviyeleri (`recordSobiLevels`). Veliye ulaşan tek kanal:
13 yaş altı kayıtlarda `parentalConsents.parentEmail`.

### (c) Eklenmesi gerekenler

| Özellik | Ekran/akış | İş |
|---|---|---|
| **Haftalık Sobi karnesi** | Pazar akşamı (veya ilk açılışta) tam ekran kart: "Bu hafta 5'lik toplamada %62 → %84, 4 gün seri, Sobi: 10'luklara geçmeye hazır". Altında "Veline göster / Paylaş" → veli kapısı → görsel + bağlantı. Görsel kişisel veri içermez: çocuğun takma adı ya da avatarı, soyad/okul yok | M |
| **Başarı anı kartları** | Kural ustası olunca, seri 7/30/100 gün, bölüm bitince, kupa kazanınca; mevcut kutlama ekranına tek "Paylaş" düğmesi | S (karne çatısı üstüne) |
| **"Sen de dene" sayfası** | Bağlantı açılınca (uygulama yoksa web, varsa uygulama) kartın aynısı + "Çocuğunuz bu 5 soruyu kaç saniyede çözer?" + Play düğmesi | S |
| **Veliye haftalık e-posta** | Velinin e-postası olan hesaplara aynı karne; içinde paylaşılabilir bağlantı ve "kapat" bağlantısı. Gizlilik politikasına ve veli onayı metnine madde eklenmeli | M |
| **Veli bildirimi (isteğe bağlı)** | Veli kendi telefonuna Sorobit kurmadan haftalık özet alsın diye e-posta yeterli; ayrı veli uygulaması ŞİMDİLİK yapılmamalı | — |
| **Gelen kullanıcıya karşılama** | Atıflı kurulumda öğretici başında "Ayşe'nin velisi seni davet etti — ilk hafta Pro hediye" (yalnızca takma ad) | S |
| **Getirene ödül** | Getirilen ders 2'yi bitirince getirene X gün Pro (`giftProUntil` uzatma) veya anahtar; yıllık üst sınır | S (ortak altyapı) |
| "Bizi nereden duydun?" seçenekleri | "Başka bir veli / WhatsApp grubu" seçeneği yoksa ekle (strings dosyalarına, 4 dile) | S |

### (d) Ölçüm

- **Tahmini K:** haftalık aktif velilerin %5–10'u paylaşırsa (`i` ≈ 0,05–0,1 paylaşım/kullanıcı/hafta),
  bir grup paylaşımı 25–40 kişiye ulaşır ve %1–3'ü kurarsa (`c` ≈ 0,3–1 kurulum/paylaşım),
  haftalık K ≈ 0,02–0,1, aylık ≈ 0,1–0,4. Tamamen tahmini; ilk 2 haftanın verisiyle düzeltilmeli.
- **GA4 olayları** (kota: olay kapsamlı boyut 46/50 dolu → kırılım olay adında, parametresiz):
  - `share_card_shown_weekly`, `share_card_shown_badge`, `share_card_shown_streak`
  - `share_gate_pass` (veli kapısı geçildi), `share_done_whatsapp`, `share_done_instagram`,
    `share_done_other` (`EXTRA_CHOSEN_COMPONENT` ile)
  - `ref_link_open` (uygulama yüklüyken bağlantı açıldı), `ref_install` (ilk açılışta referrer'da
    kod bulundu), `ref_reward_granted`
  - Kullanıcı kapsamlı özellik `ref_source` (`weekly` / `badge` / `challenge` / `class`) — kullanıcı
    kapsamlı kotada yer var; böylece "davetle gelenlerin tutunması" bütün raporlarda kırılabilir.
  - Web sayfası ziyaretleri Hosting tarafında basit sayaçla (Function log) sayılabilir.
- **Gerçek kaynak sunucu:** K'yı GA4'ten değil `referrals` koleksiyonundan hesapla:
  `K (aylık) = o ay oluşan referrals / o ay aktif kullanıcı`. GA4 tarayıcı/Play kayıplarıyla
  eksik sayar.

### (e) Riskler / politika

- **Families politikası:** dış bağlantı ve kişisel bilgi alışverişi için yetişkin eylemi
  gerekiyor; sosyal özellikleri yetişkin açıp kapatabilmeli
  ([Play Families politikası](https://support.google.com/googleplay/android-developer/answer/9893335)).
  Paylaşım veli kapısının arkasında ve içerik önceden tanımlı (serbest metin yok) olursa risk düşük.
- **KVKK:** kart görseline ad-soyad, fotoğraf, okul, şehir koyma; takma ad + avatar. Veli
  e-postasını haftalık özet için kullanmak "aynı amaç" sayılabilir ama aydınlatma metninde açıkça
  yazılmalı ve tek tıkla kapatılabilmeli (hukuki görüş değil; metin avukata gösterilmeli).
- **Gmail ile toplu e-posta:** bugün `nodemailer` + Gmail kullanılıyor; haftalık yüzlerce e-posta
  Gmail gönderim sınırına takılır ve spam'e düşebilir. Bir işlem e-postası servisi
  (ör. SendGrid/Mailgun/Amazon SES) gerekir (tahmini maliyet: ilk binlerce e-posta ücretsiz katman).
- **Bıktırma:** her ekranda "paylaş" itmek Prodigy'nin eleştirildiği şeyin aynısı; haftada bir
  karne + gerçek kilometre taşlarıyla sınırla.
- **Utandırma:** kötü geçen hafta paylaşılmaz; karne yalnızca ilerleme varsa "paylaş" önerir,
  yoksa "Sobi'nin önerisi" gösterir.

---

## 5. Döngü 3 — Çocuktan çocuğa davet / meydan okuma (veli aracılı)

### (a) Nasıl çalışır, örnekler

"Arkadaşını yarışa çağır": aynı 10 soruluk seti iki çocuk çözer, süreler karşılaştırılır. Davet
eden ve gelen ödül alır. Çocuk uygulamalarında kişisel veri ve serbest mesajlaşma sorunlu olduğu
için çağrıyı **veli** gönderir; çocuklar arasında sohbet yoktur, yalnızca sonuç ve önceden yazılmış
tepkiler ("Tebrikler!", "Rövanş?") olur. Genel örnekler: Duolingo'nun arkadaş görevleri, oyunlardaki
"asenkron rövanş" kalıbı (genel bilgi).

### (b) Sorobit'te olanlar

Kullanıcı adıyla arkadaş arama/takip, başkasının profili, kupa yarışları ve ders liderlikleri,
soru üretici (`MathOperationGenerator`) ve ödev motoru (aynı tohumla aynı soruları üretebilecek
şekilde genişletilebilir). Çocuklar arası mesajlaşma yok (iyi).

### (c) Eklenmesi gerekenler

| Özellik | Ekran/akış | İş |
|---|---|---|
| **Meydan okuma bağlantısı** | Kupa/ders sonucunda "Arkadaşına meydan oku" → veli kapısı → "Bu 10 soruyu 42 sn'de çözdüm, sen?" görsel + `/d/<kod>`; kod soru setinin tohumu ve skoru taşır | M |
| Gelen tarafın akışı | Kurulumdan sonra (Install Referrer) öğretici bittiğinde aynı set açılır; sonunda iki skor yan yana; uygulama yüklüyse doğrudan açılır | M |
| Karşılıklı takip | Meydan okumayı kabul eden iki hesap birbirini otomatik takip etsin mi → **veli onayıyla** (Families: sosyal özellik yetişkin kontrolünde) | S |
| İki tarafa ödül | Gelen: ilk hafta Pro/anahtar; getiren: gelen ders 2'yi bitirince ödül | ortak altyapı |
| Sosyal ayarlar | Ayarlar'da veli kapılı "Arkadaşlık ve meydan okumalar: açık/kapalı" | S |

### (d) Ölçüm

- Tahmini K: meydan okumalar tek kişiye gider (`c` yüksek, ~%5–15 tahmini) ama gönderen az olur;
  aylık K ≈ 0,05–0,2 (tahmini). Var olan kullanıcılar arası meydan okumalar tutunmayı da artırır.
- GA4: `challenge_create`, `challenge_share_done`, `challenge_open_installed`,
  `challenge_open_new` (yeni kurulumdan), `challenge_finish_new`, `challenge_rematch`.
  `ref_source = challenge`.

### (e) Riskler / politika

- Serbest mesaj, fotoğraf, konum **yok**; yabancıyla eşleşme yok (yalnızca bağlantıyı alanla).
  Play'in "yabancılarla sohbet eden uygulama çocukları hedefleyemez" kuralı ve 26.08.2026'dan
  itibaren anonim sohbet uygulamalarına gelen genişleme
  ([politika güncellemeleri](https://support.google.com/googleplay/android-developer/answer/14554575))
  bu tasarımda devreye girmez, çünkü sohbet yok.
- Mevcut kullanıcı adıyla arkadaş arama zaten bir sosyal özellik; içerik derecelendirme anketinde
  doğru beyan edildiğinden ve uygulama içi "çevrimiçi güvenlik" hatırlatması olduğundan emin olun
  (politika sosyal özellikli çocuk uygulamalarında bunu istiyor).
- Ödül kötüye kullanımı: aynı cihazda çok hesap → ödül ders 2 bitince + cihaz başına sınır
  (`SessionDeviceManager` / `DeviceAccountStore` bilgisi kullanılabilir).

---

## 6. Döngü 4 — İçerik döngüsü (veli videoları)

### (a) Nasıl çalışır, örnekler

Velinin çocuğunun zihinden hesap yaptığı kısa videoyu paylaşması ("7 yaşında, 5 basamaklı 10 sayıyı
zihninden topluyor") — soroban'ın en güçlü vitrini zaten budur; Reklam 7'nin ~137 bin izlenmesi de
bunu gösteriyor. Döngü: uygulama paylaşmaya hazır, filigranlı içerik üretir → veli paylaşır →
izleyen veli "hangi uygulama?" → kurulum.

### (b) Sorobit'te olanlar

Flash/hızlı soru akışları (ödevde 0,1 sn'ye kadar hız), kupa yarışları, `ScreenRecordingService`
(öğretmen danışması için ekran + mikrofon kaydı; bu döngüde **kullanılmamalı**: mikrofon ve
ekran kaydı çocuk verisi olarak Families/veri güvenliği beyanını ağırlaştırır).

### (c) Eklenmesi gerekenler

| Özellik | Ekran/akış | İş |
|---|---|---|
| **"Meydan okuma videosu" dışa aktarımı** | Uygulama kameraya hiç dokunmadan 10–15 sn'lik dikey MP4 üretir: sayılar flaş gibi akar, sonda "Cevap? Çocuğunuz kaç saniyede?" + Sorobit filigranı + bağlantı. Veli bunu kendi kamerasıyla çocuğunu çekerken arka planda oynatır ya da doğrudan Reels/Status'a koyar | M–L (MediaCodec ile cihazda video; daha ucuzu: hazır videoları sunucuda üretip indirmek → M) |
| Çocuğun kendi skoruyla video | Aynı video, sonuna "Ayşe (8) bunu 9 sn'de çözdü" yazısı (takma ad, isteğe bağlı) | S (yukarıdakinin üstüne) |
| Uygulama içi kamera kaydı | **Önerilmez:** çocuğun yüzü/sesi = hassas veri; Families ve KVKK yükü büyük, getirisi belirsiz | — |

### (d) Ölçüm

- Tahmini K: çok değişken (tek bir video binlerce izlenme getirebilir ya da hiçbir şey); ortalama
  için tahmin vermiyorum. Atıf zor: Instagram açıklamasında bağlantı tıklanmaz, kullanıcılar mağazada
  adla arar. Bu yüzden "Bizi nereden duydun?" yanıtı ve videoda görünen **kısa kod** birlikte
  kullanılmalı (kişisel bilgi taşımayan rastgele bir kod, ör. `S7K2`; çocuğun adından türetilmemeli).
- GA4: `video_export_start`, `video_export_done`, `video_share_done_*`; `ref_source = video`.

### (e) Riskler

- Videoyu velinin kendisi çekip paylaşması tamamen velinin sorumluluğunda; uygulama içinde çocuk
  görüntüsü işlenmez. Bu en güvenli yol.
- Reels kitlesi bugün %92 erkek 18–34 (reklam7) — içerik döngüsü tek başına hedef anneye ulaşmayabilir;
  WhatsApp Durum'a uygun biçim (dikey, 15 sn altı) seçilmeli.

---

## 7. Karşılaştırma

| Döngü | Tahmini aylık K | İş | Ürün yönüyle uyum | Politika riski | Bugünkü hazırlık |
|---|---|---|---|---|---|
| 2. Veli paylaşımı (karne) | 0,1–0,4 | M (+ ortak M) | **Yüksek** (Sobi karnesi) | Düşük | İçerik hazır |
| 3. Meydan okuma | 0,05–0,2 | M | Orta | Düşük–orta | Yarış/arkadaş var |
| 1. Öğretmen/sınıf | Öğretmen başına 10–25, yayılma belirsiz | S (bağlantı) – L (tam) | **Düşük** (kenarda kararı) | Düşük | Çekirdek hazır |
| 4. İçerik/video | Belirsiz | M–L | Orta | Kameralıysa yüksek | Az |

Hepsi tahmini; ilk ölçümle güncellenmeli.

---

## 8. Önerilen sıra

1. **Ortak altyapı + Döngü 2 (haftalık Sobi karnesi ve başarı kartları).** Tek seçilecek döngü bu:
   - Hedef kitlenin (anne/baba) gerçekten bulunduğu yere (WhatsApp veli grubu) gidiyor; Instagram'ın
     kitle sorunu yok.
   - Kart, Sobi'nin teşhisini ("10'luklara hazır") veliye anlatıyor; yani ürün yönünü güçlendiriyor ve
     veliye Pro'nun değerini de gösteriyor (dönüşüm etkisi).
   - Altyapısı (bağlantı, referrer, atıf, ödül) sonraki üç döngünün de ön koşulu; boşa giden iş yok.
2. **Döngü 3 (meydan okuma)**: altyapı hazır olunca M boyutunda ek.
3. **Döngü 4 (sunucuda üretilmiş meydan okuma videoları)**: Instagram hesabı için de içerik kaynağı.
4. **Döngü 1**: yalnızca sınıf kodu bağlantısı + veli mektubu (S); tam döngü bir kurs zinciri veya
   büyük pazar (Hindistan/Endonezya kursları) talep ederse.

Ücretli reklam en sonda kalmalı; ama K ölçülmüşse reklam bütçesinin gerçek getirisi
`1 / (1 − K)` ile çarpılarak hesaplanabilir.

---

## 9. İlk 4–6 haftalık plan (10.11 yayınından sonra)

Yayın sürümüne dokunmadan, yayından sonraki ilk güncellemeler olarak:

| Hafta | İş | Çıktı |
|---|---|---|
| 1 | `assetlinks.json` düzeltme + manifest App Links; Install Referrer okuma; `utm` ile test bağlantısı → GA4 `first_open` kampanyasında görünüyor mu doğrula; "Bizi nereden duydun?"a "Başka bir veli / WhatsApp" seçeneği | Atıf çalışıyor (henüz paylaşım yok). Ayrıca ilk haftanın taban verisi: gelenlerin ne kadarı "veli/arkadaş" diyor |
| 2 | Sunucu: `referralCodes`, `referrals`, `claimReferral`, ders 2 sonunda ödül (launchGift kalıbı, emülatör testi); Hosting'de `/d/<kod>` sayfası (og:image, Play yönlendirme) | Bağlantı → Play → kurulum → kod sunucuda eşleşiyor |
| 3 | Haftalık Sobi karnesi ekranı + kart görseli + veli kapısı + paylaşım (`EXTRA_CHOSEN_COMPONENT`); başarı anı kartları (kural ustası, seri 7/30) | Kapalı testte/telefonda kart paylaşılıp başka telefonda kurulum denendi |
| 4 | Yayın (Play'e güncelleme); GA4 olayları ve `ref_source`; gizlilik politikası ve veli onayı metnine paylaşım ve (varsa) e-posta maddesi | Gerçek kullanıcıda ilk K ölçümü başlıyor |
| 5 | Veri okuma: kart gösterim → paylaşım → bağlantı açılma → kurulum → ders 2 hunisi. En zayıf halkayı düzelt (kart metni, görsel, ödül miktarı — A/B yok, önce/sonra kıyası `app_version` ile) | K tahmini gerçek sayıyla değişir |
| 6 | Karar noktası: K ≥ 0,15 ise veliye haftalık e-posta (işlem e-postası servisi ile) ve meydan okumaya geç; K < 0,05 ise kartın neden paylaşılmadığını 5–10 veliyle konuşarak öğren (kapalı test velileri) | Sonraki döngü seçimi veriyle |

**Doğrulanması gerekenler (bu belgede varsayım olarak kaldı):** Firebase Analytics'in Play
referrer `utm` değerlerini kendiliğinden kampanyaya yazması; Play App Signing parmak izi;
"Bizi nereden duydun?" seçeneklerinin bugünkü listesi; veli onayı metninin haftalık e-postayı
kapsayıp kapsamadığı; Gmail gönderim sınırı.

---

## Kaynaklar

- Prodigy: [kurucu röportajı (gelir modeli, <%5 veli üyeliği)](https://www.prodigygame.com/blog/alex-rohan-interview),
  [üyelik sayfası](https://www.prodigygame.com/main-en/prodigy-membership/),
  [veli hesabını bağlama](https://prodigygame.zendesk.com/hc/en-us/articles/204983259),
  [öğretmenin veliyi davet etmesi](https://prodigygame.zendesk.com/hc/en-us/articles/360043488672),
  [öğretmen başlangıç SSS](https://prodigygame.zendesk.com/hc/en-us/articles/115005896246-Getting-Started-with-Prodigy-Math-Teacher-FAQ),
  [bağımsız inceleme (ağır satış eleştirisi)](https://nibble-app.com/blog/prodigy-review)
- ClassDojo: [Seri C duyurusu (%100 organik)](https://prnewswire.com/news-releases/classdojo-raises-35-million-series-c-building-worlds-most-loved-consumer-brand-in-education-300804152.html),
  [Business Insider](https://www.businessinsider.in/this-startup-with-a-very-non-silicon-valley-thesis-is-going-viral-among-teachers-and-parents/articleshow/53120621.cms),
  [TechCrunch 2019 (Plus)](https://techcrunch.com/2019/02/28/classdojo-an-app-to-help-teachers-and-parents-communicate-better-raises-35m),
  [Multiples (2022 gelir ~30 M$, ikincil kaynak)](https://multiples.vc/private-comps/classdojo)
- Duolingo: [Yıl özeti perde arkası](https://blog.duolingo.com/year-in-review-behind-the-scenes),
  [2020 yıl özeti](https://blog.duolingo.com/duolingo-2020-year-in-review),
  [seri kilometre taşı tasarımı](https://blog.duolingo.com/streak-milestone-design-animation)
- Google Play: [Families politikası](https://support.google.com/googleplay/android-developer/answer/9893335),
  [politika güncellemeleri](https://support.google.com/googleplay/android-developer/answer/14554575),
  [Play Install Referrer](https://developer.android.com/google/play/installreferrer),
  [Android App Links](https://developer.android.com/training/app-links)
- Dynamic Links kapanışı: [Pragmatic Engineer](https://blog.pragmaticengineer.com/google-shutting-down-firebase-dynamic-links/),
  [alternatifler özeti](https://boostops.io/blog/firebase-dynamic-links-alternatives/)
- Türkiye WhatsApp: [TÜİK 2026 haberi (Türkgün)](https://www.turkgun.com/bilim-teknoloji/turkiyenin-internet-kullanim-orani-yuzde-923e-cikti-en-cok-whatsapp-youtube-ve-instagram-kullaniliyor/390429)
- İç kaynaklar: `docs/SOROBAN_KURS_PAZARI.md`, `docs/DEVAM_NOTU.md` (GA4 kopma analizi, sınıflar,
  ödevler, yayın hediyesi), `functions/classes.js`, `functions/launchGift.js`
