# iOS ↔ Firebase bağlantı planı

Tarih: 29.11.2026. Durum: **plan**; bu belge yazılırken hiçbir kod değişmedi.

Hedef: `ios/iosApp` uygulamasını, Android'in bağlı olduğu `numigo-new` Firebase projesine bağlamak.
İş, Codemagic bulut simülatöründe tek derlemede doğrulanabilen aşamalarla yürür. Bir derleme yaklaşık
20 dakika sürüyor, `max_build_duration` 45 dakika. Mac ve Apple Developer hesabı yok.

İlgili belgeler:

- `ios/README.md`: "Hâlâ sahte olanlar", "Verilen kararlar", "Apple ile giriş" ve "StoreKit" bölümleri.
- `ios/iosApp/GELISTIRME.md`.
- `ios/iosApp/iosApp/Yonetim/SahteOrtam.swift`.

Verilen kararlar (README, 26.11.2026) bu plan için de geçerli:

- Resmî Firebase iOS SDK, Swift tarafında kullanılır. Ortak Kotlin kodu yalnızca kuralları hesaplar, okuma ve yazmayı Swift yapar.
- Hesaplar platformlar arasında ortaktır.
- App Store ürün kimlikleri Play ile aynıdır.

Kısaltmalar:

- **CF**: Cloud Function.
- **callable**: `httpsCallable` ile çağrılan CF.
- **R / L / W**: okuma (get) / dinleme (snapshot listener) / yazma.

---

## 0. Özet: en önemli bulgular

1. **App Check zorlanmıyor.**
   - `functions/` içinde `enforceAppCheck` ve `consumeAppCheckToken` yok.
   - `firestore.rules` içinde App Check ya da platforma bağlı bir koşul yok.
   - Android'in Gradle notuna göre konsoldaki zorlama kapalı (app/build.gradle.kts:196-203).
   - Bu yüzden App Check'siz iOS istemcisi bugün hiçbir çağrıda reddedilmez.
   - Tek etki: OTP ve veli kodu gönderimi (`sendStudentVerificationCode` ve veli akışı, functions/index.js:363, 1002, 1063) App Check jetonu olmayan istekleri `global:unverified` kovasına sayar. Bu kovanın günlük sınırı 100 (`OTP_UNVERIFIED_PER_DAY`, index.js:158). Sınır Android'deki eski, App Check'siz sürümlerle paylaşılır.
2. **Functions bölgesi varsayılan, yani `us-central1`.**
   - Android `FirebaseFunctions.getInstance()` ile bölge vermeden çağırıyor.
   - Sunucuda `.region()` ya da `setGlobalOptions` yok (firebase-functions v1 API'si, Node 22).
   - iOS'ta `Functions.functions()` bölge argümanı olmadan kullanılır.
3. **Google ile giriş için iOS istemci kimliği hazır.**
   - `GoogleService-Info.plist` içinde `CLIENT_ID` ve `REVERSED_CLIENT_ID` var, `IS_SIGNIN_ENABLED` true.
   - Yani konsolda iOS OAuth istemcisi oluşmuş.
   - Eksik olan yalnızca uygulama tarafı: URL şeması (`REVERSED_CLIENT_ID`) ve GoogleSignIn-iOS paketi.
   - Android eski `GoogleSignIn` API'sini web istemci kimliğiyle kullanıyor (`requestIdToken(default_web_client_id)`). Aynı proje olduğu için Firebase Auth iOS istemcisinin kimlik jetonunu da kabul eder.
4. **Android'e bağlı varsayımlar sunucuda iOS'u kıracak iki yerde var. İkisi de onay gerektiriyor (bölüm 9).**
   - **Remote Config `min_version_code`:** Android `versionCode` ile karşılaştırılıyor. iOS bu anahtarı kendi derleme numarasıyla (`CURRENT_PROJECT_VERSION` = 1) karşılaştırırsa uygulama **zorunlu güncelleme kilidine düşer**. iOS ayrı bir anahtar okumalı.
   - **FCM bildirimleri yalnızca veri (data-only) olarak gidiyor.** `apns` ya da `notification` bloğu yok (index.js:~6067). Bu yüzden iOS'ta uygulama arka plandayken bildirim görünmez.
5. **Tek cihaz oturumu canlı hesabı etkiler.**
   - iOS test hesabıyla giriş yaptığında `oturumuBuCihazaAl` (Android `SessionDeviceManager`) aynı hesabın Android oturumunu düşürür.
   - Test hesabı, kullanıcının telefonunda açık olan hesap olmamalı.

Yan bulgu (iOS dışı): Android `createTeacherInvite` callable'ını çağırıyor (AuthManager:963), ama `functions/` içinde bu adla bir export bulunamadı. Sunucuda karşılığı olmayabilir.

İlk aşama önerisi bölüm 7'de, Aşama A olarak. Kısaca:

- SDK + `FirebaseApp.configure`
- Başlatma argümanıyla açılan, şifreli test hesabı girişi
- `users/{uid}` okuması

Bunlar tek derlemede, Codemagic günlüğünden doğrulanır.

---

## 1. Android'in Firebase kullanım envanteri

Kaynak: `app/build.gradle.kts`, `app/src/main/java/com/example/app/**`, `functions/**`, `firestore.rules`, `storage.rules`.

### 1.1 Ürünler

| Ürün | Android | Not / iOS karşılığı |
|---|---|---|
| BoM | `firebase-bom:32.7.0` (build.gradle.kts:178) | iOS'ta ayrı sürüm hattı |
| Auth | e-posta+şifre, Google (eski `GoogleSignIn`, `play-services-auth:21.4.0`), **özel jeton** (OTP: `verifyLoginCode` / `verifyRegistrationCode` → `signInWithCustomToken`) | Anonim, telefon, e-posta bağlantısı ve Apple **kullanılmıyor**. iOS: `FirebaseAuth` + `GoogleSignIn` |
| Firestore | doğrudan okuma/yazma/dinleme (1.2) | `FirebaseFirestore` |
| Functions | ~55 callable, bölge **us-central1 (varsayılan)** | `FirebaseFunctions` |
| Analytics | `firebase-analytics-ktx`; rıza `AgeConsentManager.kt:78`; `setUserId` çağrılmıyor | `FirebaseAnalytics`. Plist'teki `IS_ANALYTICS_ENABLED=false` eski bir bayrak, SDK bağlanınca Analytics çalışır |
| Messaging | `MyFirebaseMessagingService.kt`; jeton `users/{uid}.fcmDevices[]`, `fcmToken`; konu aboneliği yok | APNs anahtarı gerekir (Apple hesabı), bölüm 8 |
| Remote Config | tek anahtar `min_version_code` (`ForceUpdateManager.kt:58-80`) | iOS için ayrı anahtar (bölüm 9) |
| Storage | soru ekran görüntüsü/videosu, hata raporu görseli, `tutorial_audio/*` (herkese açık okuma) | iOS'ta şimdilik gerekmiyor. Öğretici sesi ileride gerekebilir |
| App Check | release Play Integrity, debug `DebugAppCheckProviderFactory` (`app/src/{release,debug}/.../AppCheckInstaller.kt`); zorlama kapalı | bölüm 2 |
| Crashlytics | `firebase-crashlytics-ktx` + `recordNonFatal` | iOS'ta dSYM yükleme betiği gerekir; TestFlight'a kadar ertelenir |
| Performance, Dynamic Links | yok | — |
| Ödeme | Play Billing 8.0.0 + sunucu doğrulaması | App Store doğrulaması sunucuda yok (bölüm 8) |
| AdMob | `play-services-ads` + SSV uç noktası `admobRewardCallback` (onRequest) | iOS reklam birimi ayrı (kapsam dışı) |

### 1.2 Firestore yolları

Kısaltmalar: `U` = `users/{uid}`.

**Hesap ve profil**

| Yol | İşlem | Android dosyası | Kural notu |
|---|---|---|---|
| `U` | R, W, L | AuthManager, AccountSettings, AgeConsentManager, EditProfile, SessionDeviceManager (L :82), UserWalletFirestore (L :196), MyFirebaseMessagingService, TimeTracker | Oluşturma: `role` STUDENT ya da TEACHER, `keys == 1`, `currency == 0`, sunucu alanları yasak (rules :156-176). Güncellemede `serverOnlyFields` yasak (keys, currency, plan*, energy_full_time, sobiCredits, teacherApproved, admin…) |
| `publicProfiles/{uid}` | R | AddFriend, FollowersFollowing, Profile, LessonLeaderboardRepository | yazımı `mirrorPublicProfile` tetikleyicisi yapar |
| `U/followers`, `U/following` | R, W | AddFriend, FollowersFollowing, Profile | sayaçları tetikleyiciler tutar |
| `U/weeklyStats/{hafta}` | R, W | WeeklyCardRepository | |
| `feedback` | add | FeedbackFragment | |
| `ratingFeedback/{uid}` | set | AppRatingManager | |
| `teacherInvites/{kod}` | R, W | AuthManager | |

**Ders ilerlemesi ve oyun**

| Yol | İşlem | Android dosyası | Kural notu |
|---|---|---|---|
| `U/lessonProgress/{partId}/items/{id}` | R, W, L | GlobalLessonData:318 | |
| `U/lessonSuccessRateState/{anahtar}` | R, W | LessonSuccessRateRepository | |
| `U/lessonMilestones/{partId_stableId}` | R, W | LessonMilestones | |
| `U/badgeProgress/state` | R, W, L | BadgeProgressFirestore, MainActivity:2780 | |
| `U/missionProgress/state` | R, W, L | MissionsProgressStore:147 | |
| `U/dailyQuestion/current` ve `U/successRate/dailyQuestionSuccessRate/generatorForPart{N}Chest/…` | R, W, sil | DailyQuestionRepository | |
| `U/abacusCustomization/state` | R, W | AbacusCustomizationFirestore | |
| `U/haveBead/{id}`, `U/haveFrame/{tip}` | R, W | BeadPurchaseFirestore, FramePurchaseFirestore | |
| `U/cupWayProgress/progress` | R | CupRepository, CupHistory, Profile | yazımı `submitCupResult` yapar |
| `U/cupHistory` | R | CupHistoryRepository | |
| `U/cupPathRewards/progress` | R | CupPathRewardRepository | yazımı `claimCupPathChest` yapar |
| `U/streak/state` | R | StreakSyncService | yazımı seri CF'leri yapar |
| `lessonLeaderboards/{id}/entries` | R, L | LessonLeaderboardRepository:186, 214 | yazımı `submitLeaderboardScore` yapar |

**Sobi, sınıf ve ödev**

| Yol | İşlem | Android dosyası | Kural notu |
|---|---|---|---|
| `homeworkRuleStats/{uid}`, `…/months` | R | HomeworkRuleStats, SobiDailyTest, WeeklyCardRepository | yazımı `recordRuleTally` / `recordSobiLevels` yapar |
| `questionPanelTutorial/{part}/{ders}/{soruN}/text/{uid}` | W | TutorialQuestionPanelFragment | öğretici sonu anketi |
| `questionPanel/{part}/{ders}/{soruN}/text/{uid}` | W | QuestionPanelFragment | |
| `classes/{id}`, `…/members`, `classInvites` | R, L | CourseClasses:85-141, 250 | iOS'ta henüz ekran yok |
| `homeworks`, `homeworks/{id}/studentProgress/{uid}` | R, L, W | homework/Homeworks.kt:70-132 | iOS'ta henüz ekran yok |
| `sobiChats/{uid}/**` | — | — | **kurallarda yok, yani istemciye kapalı**. Yalnızca Sobi CF'leri üzerinden |

**Soru-cevap ve hata raporu**

| Yol | İşlem | Android dosyası | Kural notu |
|---|---|---|---|
| `questions/{id}`, `…/messages`, `messageReports` | R, L, W | QuestionChat, Notification | öğretmene soru; iOS'ta yok |
| `bugReports` | R, L, sil | BugReports.kt | iOS'ta yok |

### 1.3 Callable'lar (tümü `functions.https.onCall`, v1, us-central1)

İstek ve yanıt alanları `functions/` kaynağından doğrulandı. Aksi belirtilmedikçe dosya `functions/index.js`.

**Giriş ve kayıt**

| Ad | Android çağıranı | İstek | Yanıt | Kaynak |
|---|---|---|---|---|
| `checkEmailRegistered` | AuthManager:282 | `email` | `registered, uid, role` | :99 |
| `findTeacherEmailByUserId` | AuthManager:367 | `userId` | `email` | :122 |
| `sendStudentVerificationCode` | AuthManager:996 | `email, purpose, lang, uid, google` | `emailed` | :313 (App Check'e duyarlı oran sınırı) |
| `verifyLoginCode` | AuthManager:381 | `email, code` | `token` (özel jeton) | :530 |
| `verifyRegistrationCode` | AuthManager:1074, 1187 | `email, code, name, password, role, birthYear, acquisitionSource, parentEmail, parentalStep, lang` | `token` ya da `emailVerified` | :639 |
| `confirmParentalConsent` | AuthManager:1123 | `code, firstTutorialShown` | `ok` | :1068 |
| `verifyTeacherPasswordResetCode` | AuthManager:157 | `email, code` | `valid` | :1210 |
| `resetTeacherPassword` | AuthManager:175 | `email, code, newPassword` | `success` | :1242 |

**Cüzdan, can ve plan**

| Ad | Android çağıranı | İstek | Yanıt | Kaynak |
|---|---|---|---|---|
| `updateUserWallet` | UserWalletFirestore:266 | `keys, currency, reason, rollbackToken` | `keys, currency, rollbackToken` | :1966 |
| `spendEnergy` | EnergyManager:347 | `amount` | `success` + can durumu | :7969 |
| `claimAdEnergy` | ServerEnergy:49 | `adNonce` | `success` + durum | :7985 |
| `buyEnergyWithKeys` | ServerEnergy:86 | — | `success, keys` + durum | :8006 |
| `checkWelcomeCreditEligibility` | WelcomeCreditEligibility:53 | `deviceKey` | `eligible, checked` | :5188 |
| `redeemGooglePlayPurchase` | BillingManager:549 | `productId, purchaseToken` | `keys, currency, credits, sobiCredits` | :2750 (yalnızca Play) |
| `redeemGooglePlaySubscription` | BillingManager:549 | `productId, purchaseToken, deviceKey` | abonelik durumu | :5200 (yalnızca Play) |

**Kupa, sezon ve sandık**

| Ad | Android çağıranı | İstek | Yanıt | Kaynak |
|---|---|---|---|---|
| `getSeasonInfo` | SeasonClock:148 | — | `serverNowMs, season, millisUntilSeasonEnds` | :2165 |
| `submitLeaderboardScore` | LessonLeaderboardRepository:135 | `partId, lessonKey, lessonIndex, recordScore, titleUnit` | `success, season, boardId` (öğretmende `skipped`) | :2185 |
| `submitCupResult` | CupScoreService:49 | `cupField, dayId, difficultyLevel, isMultiplication, won` | `success, cupField, delta, oldScore, newScore` | :6559 |
| `openChest` | ServerRewards:122 | `adNonce, startRarity` | `success, startRarity, rarityPath, finalRarity, rewardType, rewardAmount, keys, currency` | :6205 |
| `claimCupPathChest` | ServerRewards:176 | `cupField, milestone` | `openChest` alanları + `cupField, milestone` | :6404 |
| `openCrystalReward` | ServerRewards:205 | — | `success, videoName, rewardType, rewardAmount, keys, currency` | :6666 (iOS'ta kristal yok) |

**Seri**

| Ad | Android çağıranı | İstek | Yanıt | Kaynak |
|---|---|---|---|---|
| `submitStreakDay` | StreakSyncService:186 | `today, days, utcOffsetMinutes, goalMinutes, reminderHour, challengeDays` | `success, current, longest, lastDay, claimed, recentDays, goalMinutes…` (ayrıntı `shared/.../seri/StreakSync.kt`) | :7032 |
| `buyStreakFreeze` | StreakSyncService:281 | `today` | `success` + durum | :7248 |
| `claimStreakReward` | StreakSyncService:398 | `kind, milestone` | `success, milestone, challengeDays, rewardKeys, rewardGold, keys, currency` | :7319 |

**Sobi**

| Ad | Android çağıranı | İstek | Yanıt | Kaynak |
|---|---|---|---|---|
| `recordRuleTally` | SobiRuleStats:189 | `homework.sanitizeExtraTally` biçimi (`tally{kural:{c,w}}`, `q{c,w}`) | `success, written` (3 sn sıklık sınırı) | :4728 |
| `recordSobiLevels` | SobiDailyTest:247 | `homework.sanitizeSobiLevels` biçimi | `success, levels` (3 sn sınırı) | :4747 |
| `sobiChat` | ServerSobi:165 | `message, mode` (`'genel'` ya da ders içi)`, lang, context, suggestion, sessionId` | `sessionId, reply, actions, suggestions, fellBack, turnsLeft, messageIndex, source` + bakiye | sobi/callable.js:120 (120 sn zaman aşımı, Anthropic gizli anahtarı) |
| `sobiSessions` | ServerSobi:113 | `action: list` ya da `get/delete` + `sessionId` | `sessions[{id,title,updatedAt,turns}]` ya da sohbet / silindi | sobi/sessions.js:33 |
| `sobiFeedback` | ServerSobi:202, 212, 228 | `sessionId, messageIndex, value (1/-1/0), report, comment, local` | `ok` | sobi/feedback.js:41 |
| `sobiBalance` | ServerSobi:267 | — | bakiye + `extraTestKeys` | sobi/wallet.js:116 |
| `startSobiExtraTest` | ServerSobi:288 | `testIndex` | `success, cost, keys, reason` | sobi/wallet.js:136 |
| `startSobiExample` | ServerSobi:307 | — | `paidWith, remainingToday, freeLimit, credits` | sobi/wallet.js:176 |

**Diğer**

| Ad | Android çağıranı | İstek | Yanıt | Kaynak |
|---|---|---|---|---|
| `recordNotificationOpen` | MainActivity:4095 | `topic` | `ok` | :6100 |
| `getReferralCode`, `claimReferral` | WeeklyCardShare:48, ReferralAttribution:120 | `device` / `code, source, device` | kod / talep sonucu | referrals.js:265, 278 |
| Sınıf ve ödev: `createClass`, `joinClassByCode`, `respondClassInvite`, `leaveMyClass`, `createHomework`… | CourseClasses, Homeworks | — | — | :4264–4766 (iOS'ta ekranı yok) |
| Soru ve hata raporu: `askTeacherQuestion`, `resendTeacherQuestion`, `submitBugReport`, `reviewBugReport`, `claimBugReportReward` | — | — | — | (iOS'ta yok) |

Tetikleyiciler (istemci çağırmaz; iOS yazınca kendiliğinden çalışır):

- `mirrorPublicProfile` ve `syncTeacherClaim` (`users/{uid}`).
- `grantLaunchGiftOnSignup` (users onCreate).
- `grantReferralRewardOnLesson`.
- Takipçi sayaçları.
- `onHomeworkProgressWritten`.
- `cleanupUserOnDelete` (Auth silme; `sobiChats` dahil temizler).
- Zamanlanmış görevler: seri, can, sezon ve sandık bildirimleri; `finalizeSeasonLeaderboardMedals`; `reconcileVoidedPurchases`.
- Play RTDN.

---

## 2. App Check

**Sunucu:**

- `functions/` (betikler hariç) içinde `enforceAppCheck`, `consumeAppCheckToken` ya da `request.app` kontrolü **yok**.
- Tek kullanım yumuşak bir kullanım: `Boolean(context.app)` değeri `checkOtpRateLimits`'e `appVerified` olarak gider (index.js:197-259; çağıranlar :363, :1002, :1063).
- Doğrulanmamış istek ek olarak `otpRateLimits/global:unverified` kovasına sayılır. Bu kovanın sınırı günde 100; genel sınır 400. E-posta başına sınırlar ise saatte 5 ve iki istek arası 30 sn. Bunlar App Check'ten bağımsız.

**Kurallar:** `firestore.rules` içinde `app_check`, platform ya da `sign_in_provider` koşulu yok. Kurallar yalnızca `request.auth`, `isSelf`, `isTeacher` ve özel claim'lere (`admin`, `teacherApproved`) bakıyor.

**Konsol:** zorlama durumu koddan okunamaz. Android'in Gradle notu kapalı olduğunu söylüyor. **Kullanıcı konsolda doğrulamalı** (App Check → APIs: Firestore, Functions, Storage, Auth → "Unenforced"). Açık sorular, madde 1.

**iOS simülatöründe anlamı:**

- iOS'un üretim sağlayıcıları App Attest (iOS 14+) ve DeviceCheck. İkisi de gerçek cihaz ve Apple ekip kimliği (entitlement) ister, yani Apple hesabı olmadan çalışmaz.
- Simülatörde tek seçenek `AppCheckDebugProviderFactory`.
  - Debug sağlayıcı açılışta günlüğe bir debug jetonu basar.
  - Jeton konsolda App Check → uygulama → *Manage debug tokens* ekranına girilince doğrulanmış sayılır.
  - Codemagic'te her derleme yeni bir simülatör açar ve jeton değişir. Kalıcı olması için jeton `FIRAAppCheckDebugToken` ortam değişkeni ya da başlatma argümanıyla sabitlenmelidir.
- **Bugün gerekli değil:** zorlama kapalı olduğu için App Check'siz iOS istemcisi reddedilmez. Bedeli yalnızca OTP isteklerinin 100'lük kovaya sayılması.
- **Karar:** App Check, Apple hesabı açılınca App Attest ile birlikte bağlanır (Aşama G). Erken bağlamak simülatörde ek bir jeton yönetimi yükü getirir ve bugün hiçbir şey kazandırmaz.
- Konsolda zorlama ileride açılacaksa, iOS'un yayınlanan **ilk** sürümünde App Check SDK'sı bulunmalı (Android'deki ilkenin aynısı).

---

## 3. iOS servis eşlemesi: protokol ↔ sahte uygulama ↔ gerçek uygulama

Kök: `ios/iosApp/iosApp/`. Gerçek uygulamalar için önerilen yer `Firebase/` klasörü, dosya adları `Firebase…Servisi.swift`.

### 3.1 Giriş ve hesap

`Giris/KimlikServisi.swift` (`KimlikServisi`) → sahte `Giris/SahteKimlikServisi.swift` → gerçek `FirebaseKimlikServisi`.

| Yöntem | Gerçek karşılığı |
|---|---|
| `mevcutOturum` | `Auth.auth().currentUser` + `U` belgesi |
| `cikisYap()` | `Auth.signOut()`, `GIDSignIn.signOut()`, FCM jetonunu temizleme (Android `clearCurrentTokenFromFirestore`) |
| `epostaKayitliMi` | `checkEmailRegistered` |
| `dogrulamaKoduGonder` | `sendStudentVerificationCode` |
| `girisKodunuDogrula` | `verifyLoginCode` → `signIn(withCustomToken:)` |
| `kayitKodunuDogrula` | `verifyRegistrationCode` → `signIn(withCustomToken:)` |
| `veliKayitKoduGonder`, `cocukEpostasiniDogrula`, `saglayiciVeliOnayiIste` | `sendStudentVerificationCode` ve `verifyRegistrationCode`'un veli adımları (`parentEmail`, `parentalStep`) |
| `saglayiciVeliOnayiniDogrula` | `confirmParentalConsent` |
| `yarimKaydiSil` | `currentUser.delete()` (Android'deki gibi) |
| `sifreIleGiris` | `signIn(withEmail:password:)` |
| `sifreIleKayit` | `createUser(withEmail:password:)` + `U` oluşturma |
| `sifreSifirlamaKodunuDogrula`, `sifreyiSifirla` | `verifyTeacherPasswordResetCode`, `resetTeacherPassword` |
| `sifreSifirlamaEpostasiGonder` | `sendPasswordReset(withEmail:)` |
| `googleIleGiris` | `GIDSignIn.sharedInstance.signIn(withPresenting:)` → `GoogleAuthProvider.credential(withIDToken:accessToken:)` → `signIn(with:)` |
| `appleIleGiris` | **Apple hesabı gerekir** (bölüm 8) |
| `tekCihazVerisi`, `oturumuBuCihazaAl` | `U` R/W (`SessionDeviceRules.claimUpdate`) |

Aynı bölümdeki diğer servisler:

| Protokol (dosya) | Sahte | Gerçek | Firestore / callable |
|---|---|---|---|
| `KullaniciKayitServisi` (`Giris/KullaniciKayitServisi.swift`) | `SahteKullaniciKayitServisi` (aynı dosya) | `FirebaseKullaniciKayitServisi` | `U` get/set/update. `users where userId == …` `.limit(1)` sorgusu. `createdAt` ms'den `Timestamp`'e çevrilir. Oluşturmada `keys == 1`, `currency == 0` kuralı geçerli |
| `GirisSurumServisi` (`Giris/GirisServisleri.swift`) | `SahteGirisSurumServisi` | `FirebaseSurumServisi` | Remote Config. **`min_version_code` değil**, iOS'a ayrı anahtar (bölüm 9) |
| `GirisBildirimServisi` (aynı dosya) | `SahteGirisBildirimServisi` | `UNUserNotificationCenter` izni | sunucu yok. FCM kaydı Apple hesabından sonra |

### 3.2 Profil, özelleştirme, plan

| Protokol (dosya) | Sahte | Gerçek | Firestore / callable |
|---|---|---|---|
| `ProfilDeposu` (`Profil/ProfilVeri.swift`) | `SahteProfilDeposu` (`Profil/ProfilSahteDepo.swift`) | `FirebaseProfilDeposu` | `U`, `publicProfiles/{uid}`, `U/badgeProgress/state`, `U/cupWayProgress/progress`, `U/abacusCustomization/state`, `U/haveBead`, `U/followers` ve `U/following` (W), `publicProfiles` arama sorgusu, `feedback` (add). Ad ve parola: `updatePassword` + `U.name`. Hesap silme: Android `AccountDeletionHelper` sırasıyla, `cleanupUserOnDelete` tetikleyicisi |
| `OzellestirmeSahiplikServisi` (`Ozellestirme/OzellestirmeServisler.swift`) | `OzellestirmeSahteSahiplikServisi` (`SahteOrtamSahiplikleri` hesap başına) | `FirebaseSahiplikServisi` | `U/haveBead/{id}`, `U/haveFrame/{tip}`, `U/abacusCustomization/state`. Altın düşümü `updateUserWallet` ile |
| `PlanHosgeldinKredisiKaynagi` (`Plan/PlanModeli.swift`) | `SahtePlanHosgeldinKredisi` | `FirebaseHosgeldinKredisi` | `checkWelcomeCreditEligibility(deviceKey)`. iOS `deviceKey` kaynağı: `identifierForVendor`, bkz. açık sorular |

### 3.3 Cüzdan, can, mağaza

Protokollerin hepsi `Magaza/MagazaServisler.swift` içinde.

| Protokol | Sahte | Gerçek | Firestore / callable |
|---|---|---|---|
| `MagazaCuzdanServisi` | `MagazaSahteCuzdanServisi.ortak` | `FirebaseCuzdanServisi` | `U` L (`currency, keys, plan, questionCredits, sobiCredits`) + `updateUserWallet` |
| `MagazaEnerjiServisi` | `MagazaSahteEnerjiServisi.ortak` | `FirebaseEnerjiServisi` | `U.energy_full_time` (L) + `spendEnergy`, `claimAdEnergy`, `buyEnergyWithKeys`. Kural hesabı ortak `EnergyManager`'da |
| `MagazaSeriServisi` | sahte (seri üzerinden) | seri servisine bağlanır | `buyStreakFreeze` |
| `MagazaOdemeServisi` | sahte | **StoreKit 2, Apple hesabı gerekir** | yeni sunucu fonksiyonu (bölüm 8) |
| `MagazaReklamServisi` | sahte | kapsam dışı (AdMob iOS) | `claimAdEnergy` / `openChest` `adNonce` |

Bağlantılar: `SahteOrtamKupaEnerjisi` ve `SahteOrtamKorDersEnerjisi` (`Yonetim/SahteOrtam.swift`) gerçek can servisine bağlanır. Değişen yalnızca kaynak.

### 3.4 Kupa, lider tablosu, rozet

Kupa protokollerinin hepsi `Kupa/KupaServisler.swift` içinde.

| Protokol | Sahte | Gerçek | Firestore / callable |
|---|---|---|---|
| `KupaSkorDeposu` | `SahteKupaDeposu` | `FirebaseKupaDeposu` | `U/cupWayProgress/progress` R + `submitCupResult` |
| `KupaYolBelgeDeposu` | `SahteKupaDeposu` | aynı | `U/cupWayProgress/progress`, `U/cupPathRewards/progress` R |
| `KupaGecmisDeposu` | `SahteKupaDeposu` | aynı | `U/cupHistory` R (gün kimliği `yyyy-MM-dd`) |
| `KupaKilitKaynagi` | `SahteKupaDeposu` | ilerleme deposundan | `U/lessonProgress` |
| `KupaSezonSaatiKaynagi` | `SahteKupaSezonSaati` | `FirebaseSezonSaati` | `getSeasonInfo` |
| `KupaLiderlikDeposu` | `SahteKupaLiderlikDeposu` | `FirebaseLiderlikDeposu` | `lessonLeaderboards/{id}/entries` L. Skor gönderimi `submitLeaderboardScore` |
| `KupaRozetDeposu` | `SahteKupaRozetDeposu` | `FirebaseRozetDeposu` | `U/badgeProgress/state` R |
| `RozetKazanimServisi` (`Kupa/RozetKutlamaServisi.swift`) | `SahteRozetKazanimServisi` | aynı | `U/badgeProgress/state` W (Android `BadgeProgressFirestore`; sayaç kuralı ortak kodda) |
| `KupaSesCalici` | — | yerel ses | Firebase yok |

### 3.5 Ders ilerlemesi, görevler, günlük soru, sandık, seri

**Ders ilerlemesi ve görevler**

| Protokol (dosya) | Sahte | Gerçek | Firestore / callable |
|---|---|---|---|
| `HaritaIlerlemeKaynagi` (`Harita/HaritaModeli.swift`) | `YonetimIlerlemeDeposu` (`Yonetim/YonetimIlerlemeDeposu.swift`, yalnızca bellek) | `YonetimIlerlemeDeposu` + `FirebaseIlerlemeEsitleyici` | `U/lessonProgress/{partId}/items/{id}` (L ve toplu yazım), `U/lessonMilestones`. Bellek modeli kalır, Firestore'dan yüklenir ve değişiklik yazılır |
| `KorDersKayitServisi` (`KorDers/KorDersServisleri.swift`) | `SahteKorDersKayitServisi` | `FirebaseKorDersKayitServisi` | kupa deltası: `submitCupResult`. Günlük soru sonucu: aşağıdaki depo. Öğrenme süresi: `U/missionProgress/state` (Android `MissionsProgressStore.recordLearningDurationMs`). Soru girişi ve terk: `U/lessonSuccessRateState` |
| `GorevlerVeriKaynagi`, `GorevlerOdulServisi` (`Gorevler/GorevlerVeri.swift`) | `SahteGorevlerVeriKaynagi`, `SahteGorevlerOdulServisi` | `FirebaseGorevlerDeposu` | `U/missionProgress/state` R/W/L. Ödül: sandık ön isteği, ardından `openChest` |

**Günlük soru, sandık ve seri**

| Protokol (dosya) | Sahte | Gerçek | Firestore / callable |
|---|---|---|---|
| `GunlukSoruDeposu`, `GunlukSoruCuzdani`, `GunlukSoruOdulServisi` (`GunlukSoru/GunlukSoruVeri.swift`) | `SahteGunlukSoru…` | `FirebaseGunlukSoruDeposu` | `U/dailyQuestion/current`, `U/successRate/dailyQuestionSuccessRate/…`. Anahtar harcama: `updateUserWallet`. Rozet: `U/badgeProgress/state` |
| `SandikOdulServisi` (`Sandik/SandikGirdisi.swift`) | `SahteSandikOdulServisi` | `FirebaseSandikServisi` | `openChest(startRarity, adNonce)`, `claimCupPathChest(cupField, milestone)` |
| `SeriServisi` (`Seri/SeriServisi.swift`) | `SahteSeriServisi` (`Seri/SahteSeriServisi.swift`) | `FirebaseSeriServisi` | `U/streak/state` R + `submitStreakDay`, `buyStreakFreeze`, `claimStreakReward` (README sözleşmesi) |
| `SeriHatirlatmaServisi` (aynı dosya) | `SahteSeriHatirlatmaServisi` | yerel bildirim | sunucunun `sendStreakReminders` FCM'i Apple hesabından sonra |

### 3.6 Sobi ve öğretici

**Sobi**

| Protokol (dosya) | Sahte | Gerçek | Firestore / callable |
|---|---|---|---|
| `SobiSohbetServisi` (`SobiSohbet/SobiSohbetServisi.swift`) | `SahteSobiSohbetServisi` | `FirebaseSobiSohbetServisi` | `gonder` / `dersIciGonder`: `sobiChat` (`mode: 'genel'` ya da ders içi + `context`). `oturumlar`: `sobiSessions{action:'list'}`. `oturumuYukle` / `oturumuSil`: `sobiSessions{action:'get'/'delete', sessionId}`. `bakiye`: `sobiBalance`. `oyla` / `bildir`: `sobiFeedback`. İstemci zaman aşımı en az 120 sn olmalı (`Functions.httpsCallable(...).timeoutInterval`) |
| `SobiTestVeriServisi` (`SobiTest/SobiTestServisleri.swift`) | `SahteSobiTestVeriServisi` | `FirebaseSobiTestServisi` | `homeworkRuleStats/{uid}` R, `recordSobiLevels`, `startSobiExtraTest(testIndex)`, `sobiBalance` |
| `SobiAnalizKuralDeposu` (`SobiAnaliz/SobiAnalizHizmetleri.swift`) | `SahteSobiAnalizKuralDeposu` | `FirebaseKuralSayaci` | `recordRuleTally` (3 sn sınırı: toplu gönderilmeli) |
| `SobiAnalizOrnekOdemesi` (aynı dosya) | `SahteSobiAnalizOrnekOdemesi` | aynı | `startSobiExample` |
| `SobiAnalizSeslendirici`, `SobiAnalizSesEfektleri` | sahte | `AVSpeechSynthesizer` / yerel | Firebase yok |

**Öğretici**

| Protokol (dosya) | Sahte | Gerçek | Firestore / callable |
|---|---|---|---|
| `OgreticiAnketServisi` (`Ogretici/OgreticiAnketEkrani.swift`) | `SahteOgreticiAnketServisi` | `FirebaseAnketServisi` | `questionPanelTutorial/{part}/{ders}/question3/text/{uid}` set |
| `OgreticiOlcumServisi` (`Ogretici/OgreticiOlcumKoprusu.swift`) | `SahteOgreticiOlcumServisi` | `FirebaseOlcumServisi` | `Analytics.logEvent(ad, parameters:)`. GA4 notu: sayısal parametreler metin olarak gönderilir, boyut kotası dolu (yeni parametre adı açılmaz). Rıza: `AgeConsentManager` karşılığı `setAnalyticsCollectionEnabled` |
| `OgreticiSesCalici` | sahte | yerel ses (`tutorial_audio` Storage'dan gelirse `FirebaseStorage`) | — |

### 3.7 Firebase'siz kalanlar

Bu servisler Firebase'e bağlanmaz:

- `RehberKayitDeposu` (`Rehber/RehberDeposu.swift`; UserDefaults).
- `AbakusDersHizmetleri`, `AbakusBoncukSesi`.
- `KorDersSesServisi`, `SandikSesCalar`, `SonucSesCalar`, `SandikReklamServisi` (reklam kapsam dışı).

---

## 4. Swift paketleri (SPM)

### 4.1 Paketler

| Paket | Ürünler | Aşama |
|---|---|---|
| `https://github.com/firebase/firebase-ios-sdk` | `FirebaseAuth`, `FirebaseFirestore`, `FirebaseFunctions` | A |
| aynı | `FirebaseAnalytics` (ölçüm), `FirebaseRemoteConfig` (sürüm kilidi) | E |
| aynı | `FirebaseAppCheck`, `FirebaseMessaging`, `FirebaseCrashlytics` | G (Apple hesabı) |
| `https://github.com/google/GoogleSignIn-iOS` | `GoogleSignIn` | F |

`FirebaseStorage` şimdilik eklenmez.

### 4.2 Sürüm sabitleme

- `exactVersion:` ile sabitlenir (lottie'deki `from:` değil). Firebase sürümleri arasında davranış ve bağımlılık değişiyor; Codemagic'in `xcode: latest` olması zaten bir değişken.
- Sürüm, Aşama A'nın ilk derlemesinde güncel kararlı sürüm olarak seçilir ve bu belgeye ile README'ye yazılır.
- firebase-ios-sdk 11 ve sonrası iOS 13–15 ve üstünü ister, yani iOS 16 hedefi yeterli. Yeni Xcode sürümü de ister; `xcode: latest` bunu karşılar.
- `Package.resolved` depoya girmiyor. Xcode projesi XcodeGen ile her derlemede yeniden üretildiği için alt bağımlılık sürümleri (abseil, gRPC, leveldb, nanopb, GoogleUtilities, GTMSessionFetcher, AppCheckCore, Promises) değişebilir.
  - İstenirse ilk başarılı derlemeden sonra `Package.resolved` artifakt olarak alınır.
  - Sonra `iosApp.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/` yoluna, `xcodegen generate` sonrası bir adımla kopyalanır.
  - Bu sonraki bir iyileştirme.

### 4.3 project.yml örneği

Taslak; yalnızca Aşama A'da uygulanır:

```yaml
packages:
  Lottie:
    url: https://github.com/airbnb/lottie-spm.git
    from: 4.6.1
  Firebase:
    url: https://github.com/firebase/firebase-ios-sdk
    exactVersion: <A aşamasında seçilen sürüm>
targets:
  iosApp:
    dependencies:
      - package: Lottie
      - package: Firebase
        product: FirebaseAuth
      - package: Firebase
        product: FirebaseFirestore
      - package: Firebase
        product: FirebaseFunctions
    settings:
      base:
        # Firebase'in Objective-C kategorileri için (Analytics/Messaging eklenince şart).
        OTHER_LDFLAGS: "$(inherited) -framework Shared -ObjC"
```

`GoogleService-Info.plist` zaten `iosApp/iosApp/` altında. `sources: - path: iosApp` onu kaynak paketine kopyalar; ayrı ayar gerekmez. İlk derlemede `.app` içinde olduğu, `ls`/`plutil` adımıyla günlükten doğrulanır.

### 4.4 Derleme süresi riski (45 dk sınırı)

**Bugün:** derleme yaklaşık 20 dk sürüyor. Bunun bir kısmı galeri ekran görüntüleri: yaklaşık 130 açılış × 5 sn ≈ 11 dk.

**Riskler:**

- **SPM çözümlemesi:** firebase-ios-sdk deposu büyük ve SPM tam geçmişiyle klonlar. İlk çözümleme 3–8 dk sürebilir; gRPC/abseil ikili paketleri de iner. Önbellek kapalı olduğu için (codemagic.yaml notu) bu süre her derlemede tekrar eder.
- **Derleme:**
  - Analytics (GoogleAppMeasurement) ikili gelir.
  - Firestore'un C++ çekirdeği güncel sürümlerde SPM'de **hazır derlenmiş ikili** (`FirebaseFirestoreInternal`) olarak gelir. `FIREBASE_SOURCE_FIRESTORE` ortam değişkeni verilmedikçe kaynaktan derlenmez.
  - Auth, Functions ve GoogleSignIn kaynaktan derlenir ama küçükler.
- **Beklenen ek süre:** +5–12 dk. Bu sayı bir tahmin, ölçülmedi. Aşama A derlemesinin süresi ölçülüp buraya yazılacak.

**Azaltma:**

1. Yalnızca gereken ürünler. Target'a bağlanmayan ürünler derlenmez ama paket yine de çözümlenir.
2. `xcodebuild -clonedSourcePackagesDirPath build/spm` + Codemagic `cache_paths: [ios/iosApp/build/spm]`. Bu, yalnızca SPM klonlarını önbellekler (tüm `dd` değil; o 4–5 dk yükleme süresi yüzündendi). Kazanç ilk ölçümden sonra kararlaştırılır.
3. Galeri döngüsünü Firebase aşamalarında kısaltmak, ör. bir `GALERI=kisa` ortam değişkeniyle yalnızca etkilenen ekranlar. Bu, 45 dk sınırına karşı en büyük kaldıraç.
4. Son çare olarak ikili dağıtım: Firebase'in resmî zip'indeki `.xcframework`'ler depoya ya da bir sürüm artifaktına konur. Çözümleme tamamen kalkar, ama boyut yüzlerce MB tutar ve güncelleme elle yapılır. Ancak 2–3 işe yaramazsa.
5. `max_build_duration` 45'ten 60'a çıkarılabilir (codemagic.yaml). Ücretsiz katmanda aylık 500 dakikadan yer, bu yüzden kullanıcı kararı.

### 4.5 Google ile giriş ayrıntısı

- `REVERSED_CLIENT_ID` plist'te **var**, yani iOS OAuth istemcisi konsolda oluşturulmuş.
- Firebase Auth'ta Google sağlayıcısı Android için zaten açık. Aynı projenin iOS istemcisi otomatik olarak izinli; konsolda ek işlem gerekmez. Ancak Google Cloud'daki OAuth onay ekranı yayın durumu kontrol edilmeli: "Testing" durumundaysa yalnızca test kullanıcıları giriş yapabilir.
- **URL şeması:** `GENERATE_INFOPLIST_FILE: YES` ile `CFBundleURLTypes` `INFOPLIST_KEY_` olarak verilemez. XcodeGen'de target'a `info:` eklenir; XcodeGen Info.plist dosyasını kendisi yazar:

```yaml
    info:
      path: iosApp/Info.plist
      properties:
        CFBundleURLTypes:
          - CFBundleURLSchemes: ["<REVERSED_CLIENT_ID değeri>"]
        GIDClientID: "<CLIENT_ID değeri>"
```

  `GIDClientID` yerine kodda `GIDConfiguration(clientID: FirebaseApp.app()!.options.clientID!)` da verilebilir. Bu durumda yalnızca URL şeması gerekir.
- `onOpenURL { GIDSignIn.sharedInstance.handle($0) }`, `UygulamaKokGorunumu`'na eklenir.
- **Simülatör:** Google girişi `ASWebAuthenticationSession` ile çalışır ve Apple hesabı gerektirmez. Ama Codemagic'te etkileşim yok. Otomatik doğrulama yalnızca "düğmeye basınca Google sayfası açıldı" ekran görüntüsüne kadar gider. Gerçek giriş elle denenmeli (bulut Mac ya da Apple hesabından sonra TestFlight).
- **App Store kuralı 4.8:** Google girişi sunulunca Apple ile girişi sunmak zorunlu. Google, App Store'a gönderimden önce Apple ile birlikte açılmalı.

### 4.6 Simülatör imzası ve anahtar zinciri (keychain) riski

- Firebase Auth oturumu anahtar zincirinde tutar.
- Codemagic derlemesi `CODE_SIGNING_ALLOWED=NO` ile imzasız yapılıyor. İmzasız simülatör uygulamalarında `SecItemAdd` `errSecMissingEntitlement` (-34018) dönebilir. Bu durumda Auth "keychain error" verir ya da oturum kalıcı olmaz.
- **Önlem (Aşama A'da):** derleme ad hoc yerel imzayla yapılır: `CODE_SIGN_IDENTITY=-`, `CODE_SIGNING_ALLOWED=YES`, `CODE_SIGNING_REQUIRED=NO`, takım yok. Apple hesabı gerektirmez.
- Hata çıkarsa ilk bakılacak yer burası.

---

## 5. Sahte ↔ gerçek geçiş anahtarı

### 5.1 Bugünkü durum

- `SorobitApp` içinde `EkranGalerisi.istenenAd` (yani `-ekran <ad>`) varsa galeri açılıyor. Galeri **SahteOrtam'ı kullanmıyor**, kendi örnek verileriyle kuruluyor (`ornekKipi` / `girisAtla`).
- Yoksa `UygulamaKokGorunumu` açılıyor ve bütün servisler `SahteOrtam.ortak`'tan geliyor.
- `-oturum acik` yalnızca sahte hazır öğrenci hesabını açıyor.

### 5.2 Öneri: tek bir çalışma anı seçimi

Yeni dosya: `Yonetim/UygulamaOrtami.swift`.

```swift
enum UygulamaOrtami { case sahte, firebase }
// Seçim sırası:
//   1) `-ekran <ad>`  → galeri; Firebase HİÇ yapılandırılmaz (FirebaseApp.configure çağrılmaz).
//   2) `-ortam sahte` → SahteOrtam (bugünkü davranış; `-oturum acik` yalnız burada geçerli).
//   3) `-ortam firebase` → gerçek servisler.
//   4) argüman yok → Aşama A–D boyunca `sahte`; Aşama E'den sonra `firebase` (tek satırlık değişiklik).
```

**Neden derleme bayrağı değil:**

- Tek bir derleme hem galeri görüntülerini hem gerçek akışı Codemagic'te aynı oturumda üretebilmeli.
- Her bayrak ayrı bir 20 dakikalık derleme demek.
- SPM paketleri her iki kipte de bağlı kalır. Yalnızca `configure` ve servis seçimi değişir.

**Kurulum yeri:**

- `SorobitApp.init()` içinde `if UygulamaOrtami.secili == .firebase { FirebaseApp.configure() }`.
- Galeri kipinde Firebase'e hiç istek gitmez, yani canlı veriye dokunulmaz.

**SahteOrtam ile ilişki:**

- SahteOrtam'ın yaptığı iki iş korunur ve protokol türlerine çevrilir: "tek veri kaynağı" ve "hesap değişiminde servisleri değiştirme".
- Bunun için `UygulamaServisleri` adlı bir kap (protokol türünde alanlar) önerilir. `SahteOrtam.ortak` bunun sahte kurucusu olur, `FirebaseOrtam` ise gerçek kurucusu. `UygulamaYoneticisi` somut `Sahte…` türlerini değil, kabı görür.
- Bugün `SahteOrtam` alanları somut türde tutuyor (`SahteKimlikServisi`, `SahteKupaDeposu?`…). Bu, protokol türüne çevrilecek ilk yer.
- `hesabaGec` mantığı (hesap başına durum saklama) Firebase'de gerekmez, çünkü durum uid'ye bağlı belgelerde. Gerçek ortamda `hesabaGec` yalnızca dinleyicileri yeni uid'ye bağlar.
- Misafir → yeni hesap ilerleme taşıması (Android `tutorial1_login_flow_pending`) gerçek ortamda Firestore'a toplu yazımla yapılır.

**Testler:**

- `shared` testleri Firebase'i hiç görmez.
- Swift tarafında birim test hedefi yok. Galeri, sahte kipin görsel testi olarak kalır.

---

## 6. Test hesabı stratejisi (canlı veritabanı)

Tek Firebase projesi var (`numigo-new`) ve canlıdır; ayrı bir staging projesi yok. Kurallar:

1. iOS geliştirme süresince **yalnızca adı belli test hesapları** kullanılır, ör. `sorobit.ios.test1@…`. Gerçek kullanıcı ya da kullanıcının günlük hesabı kullanılmaz (tek cihaz oturumu Android'i düşürür).
2. **Hesabı kullanıcı açar.** Claude canlı Auth'ta hesap oluşturmaz.
   - **Şifreli test hesabı:** Firebase konsolu → Authentication → *Add user* (e-posta + şifre). Otomatik giriş bununla yapılır. OTP akışı Codemagic'te e-posta okunamadığı için otomatik doğrulanamaz.
   - **`users/{uid}` belgesi:** hesap ilk kez iOS'ta açılınca uygulamanın kayıt akışı kurallara uygun biçimde oluşturur (`role: STUDENT`, `keys: 1`, `currency: 0`, Aşama B). Bunun yerine kullanıcı aynı e-postayla Android'den kayıt da olabilir; OTP akışıyla açılan hesapta şifre olmaz, bu yüzden şifre konsoldan eklenir.
3. **Şifre** Codemagic ortam değişkenine girilir: `IOS_TEST_EPOSTA` ve `IOS_TEST_SIFRE`, *secure* işaretli, ayrı bir grupta. Bunu kullanıcı yapar.
   - codemagic.yaml yalnızca `simctl launch … -ortam firebase -testGiris "$IOS_TEST_EPOSTA" -testSifre "$IOS_TEST_SIFRE"` olarak geçirir.
   - Uygulama bu argümanları **yalnızca DEBUG derlemesinde** okur (`#if DEBUG`).
   - Şifre günlüğe yazılmaz.
4. **Yazan aşamalarda** (C ve sonrası) test hesabının cüzdanı ve ilerlemesi gerçekten değişir; bu kabul edilir.
   - Lider tablosuna skor gönderimi (`submitLeaderboardScore`) gerçek kullanıcıların gördüğü tabloya bir satır ekler. Bu yüzden ya test hesabının adı "Test" yapılır ya da bu çağrı Aşama C'nin sonuna bırakılıp test hesabı için atlanır.
   - Gerekirse kullanıcı `functions/scripts/delete-lesson-leaderboard-seeds.js` benzeri bir temizlik betiğini **onayla** çalıştırır.
5. **Sobi çağrıları** Anthropic kredisi harcar. Aşama D'de derleme başına tek mesajla sınırlı tutulur.
6. **OTP:** derleme başına en fazla bir `sendStudentVerificationCode`. Sınırlar: App Check'siz 100/gün genel kova, e-posta başına 5/saat.

---

## 7. Aşamalı uygulama sırası

Her aşama tek derlemede doğrulanır. Doğrulama araçları:

- Codemagic günlüğü (`build/ilk-acilis.log` içindeki `[sorobit]` satırları).
- Ekran görüntüleri.

Her aşamada galeri döngüsü kısaltılmış çalışır (4.4, madde 3).

### Aşama A: SDK, yapılandırma, şifreli giriş, belge okuma (önerilen ilk adım)

**Yapılacaklar:**

- project.yml'e firebase-ios-sdk (`FirebaseAuth`, `FirebaseFirestore`, `FirebaseFunctions`) eklenir; `-ObjC` ve ad hoc imza ayarlanır.
- `UygulamaOrtami` eklenir. Argümansız açılış **sahte kalır**.
- `-ortam firebase` ile `FirebaseApp.configure()` çağrılır.
- `-testGiris/-testSifre` (yalnızca DEBUG) ile `signIn(withEmail:password:)` yapılır. Sonra `U` get edilir, okunan alan adları ve `role` günlüğe yazılır; değerler yazılmaz.
- Bir de salt okunur callable denenir: `getSeasonInfo`. Bölgeyi ve kimlik doğrulamayı aynı anda kanıtlar, hiçbir şey yazmaz.
- codemagic.yaml'a bir açılış eklenir: `-ortam firebase -testGiris … -testSifre …`. 15 sn sonra günlük ve ekran görüntüsü alınır.

**Doğrulama:** günlükte şu satırlar görünmeli:

- `[sorobit] firebase yapılandırıldı (numigo-new)`
- `giriş tamam uid=…(ilk 6 karakter)`
- `users belgesi: var/yok, alanlar: […]`
- `getSeasonInfo season=…`

Ayrıca:

- Anahtar zinciri hatası olmamalı.
- Derleme süresi ölçülür ve not edilir.
- Galeri görüntüleri öncekiyle aynı kalmalı (sahte kip bozulmadı).

**Canlı veriye yazma:** yok (giriş + okuma).

### Aşama B: Okuyan servisler ve hesap belgesi

**Durum (29.11.2026): uygulandı (derlenmedi).** Dosyalar `iosApp/Firebase/` (`FirebaseKimlikServisi`,
`FirebaseKullaniciKayitServisi`, `FirebaseOrtam` + `FirebaseSezonSaati`, `FirebaseVeri`); ayrıntı ve firebase
kipinde bellekte kalanlar `ios/README.md` "Firebase" bölümünde. Kararlar:

- Okunan belgeler bugünkü bellek modellerine doldurulur (3.5'teki "bellek modeli kalır" yaklaşımı); ekranlar değişmedi.
- DEBUG'da `-testEposta/-testSifre` giriş ekranını atlayıp kabuğu açar. Aşama A denemesi `-firebaseDeneme` ile ayrı kaldı.
- Test hesabının belgesi Android registerStudent'ın istemci yazımıyla açılır (`AuthRules.emailStudentUserData`,
  `verified = false`); tek cihaz yoklaması (60 sn'lik heartbeat) ve başka cihaz dinleyicisi bu aşamada yok.
- Firebase kipinde seri eşitlemesi kapalı (sahte sunucu canlı seriyi ezmesin; gönderim Aşama C).

**Yapılacaklar:**

- `FirebaseKimlikServisi` (şifreli giriş, çıkış, `epostaKayitliMi`).
- `FirebaseKullaniciKayitServisi` (belge yoksa kurallara uygun oluşturma).
- Cüzdan dinleme (`U` L), seri okuma (`U/streak/state`), rozet ve kupa belgeleri, ders ilerlemesi okuma (`U/lessonProgress/*/items`), `getSeasonInfo`.
- Kabuk test hesabıyla açılır; harita gerçek ilerlemeyi gösterir.

**Doğrulama:** kabuk, harita ve profil ekran görüntüleri. Cüzdan değerleri, Android'de aynı hesapta görülenle aynı olmalı.

**Canlı veriye yazma:** yalnızca ilk girişte `U` oluşturma ve tek cihaz alanları (`oturumuBuCihazaAl`).

### Aşama C: Yazan işlemler

**Durum (29.11.2026): uygulandı (derlenmedi).** Dosyalar `iosApp/Firebase/FirebaseYazim.swift` (ayar, callable
yardımcısı, `FirebaseIlerlemeYazici` = `GlobalLessonData.sink`, başarı durumu / kilometre taşı), `FirebaseOyunServisleri.swift`
(can platformu, sandık, görevler, özelleştirme, cüzdan/kupa/seri göndericileri), `FirebaseTestSenaryosu.swift`
(`-testSenaryo ders1`); bağlantı `FirebaseOrtam.yazanlariBagla`. Ayrıntı, bilinçli farklar ve bu kipte hâlâ bellekte
kalanlar `ios/README.md` "Firebase" bölümünde. Kararlar:

- `stepCupIcon` iOS'tan yazılmaz, ilerleme belgeleri `merge` ile yazılır (Android'in sayısı korunur; README açık nokta 1).
- Yalnızca hatasız okunan kısımlara yazılır; boş okunan kısımda varsayılan liste ilk yüklenişte kaydedilir.
- Görev belgesi girişte okunamazsa görev yazımı kapalı (ortak kodun engelleyen okuması Swift'te yok).
- `submitLeaderboardScore` kodu var, `FirebaseAyar.liderTablosuGonder = false` ile kapalı; açmak kullanıcı onayı ister.
- Akışı hâlâ sahte olan sandıklar (reklam, günlük soru, Sobi testi) bellekte. (Sobi ek testinin anahtar bedeli
  Aşama D'de sunucuya geçti: `startSobiExtraTest`.)
- Codemagic: önce senaryo açılışı (40 sn), sonra senaryosuz açılış (kalıcılık).

**Yapılacaklar:**

- Can harcama (`spendEnergy`).
- Ders ilerlemesi yazımı (`lessonProgress`, `lessonMilestones`, `lessonSuccessRateState`, `missionProgress`).
- `openChest`, `submitStreakDay`, `submitCupResult`, `updateUserWallet`.
- Özelleştirme sahiplikleri.
- `submitLeaderboardScore` en sonda (6, madde 4).

**Otomatik doğrulama:**

- `-testSenaryo ders1` (DEBUG) argümanı, ilk dersin sonuç akışını kendiliğinden çalıştırıp sonuçları günlüğe basar.
- İkinci açılışta ilerlemenin kalıcı olduğu okunur.
- Android'de aynı hesap açılıp kayıtların orada da doğru göründüğü kullanıcıyla kontrol edilir. Bu, README'deki `stepCupIcon` notu açısından önemli.

**Canlı veriye yazma:** var, ama yalnızca test hesabında.

### Aşama D: Sobi

**Durum (29.11.2026): uygulandı (derlenmedi).** Dosya `iosApp/Firebase/FirebaseSobiServisleri.swift`
(`FirebaseSobiSohbetServisi`, `FirebaseSobiTestServisi`, `FirebaseKuralSayaci`, `FirebaseSobiOrnekOdemesi`); senaryolar
`FirebaseTestSenaryosu.swift`. Ayrıntı `ios/README.md` "Firebase". Kararlar:

- Plan tablosundaki `recordRuleTally` biçimi düzeltildi: gövde `{tally: {kural: {c, w}}, q: {c, w}}` (Android
  SobiRuleStats.flush, `homework.sanitizeExtraTally` `d.q` okur; `questions` değil).
- `sobiBalance` yazabilir (users.sobiCredits kopyası farklıysa düzeltir, wallet.js:126-128). Bu yüzden otomatik deneme
  `-testSenaryo sobiOku` onu hiç çağırmaz; yalnızca `sobiSessions list` + `homeworkRuleStats` okuması.
- Aşağıdaki "tek mesaj" doğrulaması `-testSenaryo sobiMesaj` olarak yazıldı ama codemagic.yaml'a eklenmedi (kredi ve
  Anthropic maliyeti; kullanıcı onayı bekliyor). `-sobiHazir` ile ücretsiz hazır cevap da denenebilir.
- Sobi kredisi Android üst paneli gibi `users.sobiCredits` dinleyicisinden; mağaza açılınca `sobiBalance`.
- Zaman aşımı yalnızca `sobiChat`'te 120 sn; Android SDK varsayılanı (70 sn) kullanıyor.

**Yapılacaklar:**

- `FirebaseSobiSohbetServisi`: `sobiChat`, `sobiSessions`, `sobiBalance`, `sobiFeedback`.
- Sobi testi: `recordSobiLevels`, `startSobiExtraTest`.
- Sobi analizi: `recordRuleTally`, `startSobiExample`.
- İstemci zaman aşımı 120 sn.

**Doğrulama:** `-testSenaryo sobi` tek mesaj gönderir. Günlükte `reply` uzunluğu ve `turnsLeft` görünür; sohbet listesinin ekran görüntüsü alınır.

**Canlı veriye yazma:** Sobi kredisi ya da günlük hak harcar; Anthropic maliyeti var.

### Aşama C2: Aşama C'den sonra bellekte kalanlar

**Durum (29.11.2026): uygulandı (derlenmedi).** Dosyalar `iosApp/Firebase/FirebaseC2Servisleri.swift`,
`FirebaseProfilDeposu.swift`; ortak kodda `ders/LessonMilestoneRules.kt` (+5 test) ve `gunlukSoruKartiBasariOraniyla`.
Ayrıntı `ios/README.md` "Firebase". Kararlar:

- Rozet sayaçları sunucuda değil, Android gibi istemci transaction'ıyla (`badgeProgress/state`, kurallar sahibine açık).
- Plan tablosundaki düzeltmeler: `claimStreakReward` ya `{milestone}` ya `{kind: "challenge"}` alır; hesap silmenin
  callable'ı yok (Android `AccountDeletionHelper` istemci sırası + `cleanupUserOnDelete` tetikleyicisi).
- StoreKit ve reklam bu kipte kapalı (bedava ödül olmasın); geri bildirim (`feedback`) ve toplam süre yazımı (TimeTracker)
  kapsam dışı.
- Her `-testSenaryo` açılışında C2'nin yazan yolları kapalı; doğrulama `-testSenaryo oku2 -ekranSekme profil` yalnızca okur.

### Aşama E: Ölçüm, anket, sürüm kilidi; varsayılan ortamın Firebase'e çevrilmesi

**Yapılacaklar:**

- `FirebaseAnalytics` + `FirebaseOlcumServisi` (rıza kuralıyla).
- `FirebaseAnketServisi` (`questionPanelTutorial`).
- `FirebaseRemoteConfig` ile iOS sürüm anahtarı. Bölüm 9'daki konsol değişikliği yapılmadan **bağlanmaz**.
- Argümansız açılış artık `firebase`. Codemagic'in argümansız ilk açılışı giriş ekranında durur, misafir modunda veri yazmaz.
  **Yapıldı (29.11.2026, kullanıcı onayıyla):** `UygulamaOrtami.hesapla` varsayılanı `.firebase`; sahte ortam yalnızca `-ortam sahte` ile (Codemagic'in `-oturum acik` açılışı buna geçti). Bu aşamanın diğer üç maddesi (ölçüm, anket, sürüm kilidi) **yapılmadı**; üçü de sahte servisle çalışıyor, yani iOS `min_version_code`'u okumuyor ve kilide düşmez.

**Doğrulama:** Analytics DebugView için `-FIRDebugEnabled` başlatma argümanı verilir. Olaylar konsolda DebugView'da görünür; bunu kullanıcı bakar.

### Aşama F: OTP ve Google girişi, veli onayı

**Durum (29.11.2026): uygulandı (derlenmedi; OTP ve Google girişi elle denenmedi).** Dosyalar `iosApp/Firebase/FirebaseKimlikServisi.swift`
(OTP, veli onayı, yarım kayıt, şifre sıfırlama, Google'ın belge mantığı), `FirebaseGoogleGirisi.swift` (hesap seçimi, URL),
`FirebaseTekCihaz.swift` (60 sn yoklama + başka cihaz dinleyicisi); ayrıntı `ios/README.md` "Firebase". Kararlar:

- GoogleSignIn-iOS **8.0.0** (`exactVersion`; Firebase 11.15 ile GTMSessionFetcher 3.x ve AppCheckCore 11.x aralıkları kesişiyor).
  URL şeması 4.5'teki yöntemle (`info:` → `iosApp/iosApp/Info.plist`, `.gitignore`'da); `GIDClientID` yerine kodda
  `GIDConfiguration(clientID: FirebaseApp.app()!.options.clientID)`. Sürüm anahtarları `info:` içinde derleme ayarlarına bağlandı.
- Tek cihaz yoklaması B'de yoktu, bu aşamada eklendi (Android `SessionDeviceManager`; arka planda bırakma, öne dönüşte karar).
- Apple düğmesi firebase kipinde eskisi gibi hata metni verir (Apple hesabı yok).
- Otomatik doğrulama planlanandan dar: `emailed: true` denemesi YAPILMADI (gerçek e-posta göndermesin diye). Yerine
  `-testSenaryo girisOku` (oturumsuz giriş ekranı, Google yapılandırması, yazmayan `checkEmailRegistered`).
- Yan bulgu: `sendVerificationCodePayload` ortak kodda `lang` içermiyor; Android ekliyor, iOS da ekler.

**Yapılacaklar:**

- `sendStudentVerificationCode`, `verifyLoginCode` / `verifyRegistrationCode` → özel jeton.
- Veli akışı.
- GoogleSignIn paketi + URL şeması.

**Doğrulama:**

- Codemagic'te yalnızca kod gönderimi otomatik denenir (`emailed: true`). Kodu girme ve Google girişi elle yapılır, ör. kullanıcının erişebildiği bir bulut Mac.
- Yeni kayıt testi canlı Auth'ta yeni hesap açar. Kullanıcı onayıyla ve test e-postasıyla yapılır.

### Aşama G: Apple hesabından sonra

Bkz. bölüm 8.

---

## 8. Apple hesabı gerektirenler

| İş | Apple tarafı | Firebase / sunucu tarafı |
|---|---|---|
| **Apple ile giriş** | Developer hesabında *Sign in with Apple* yeteneği, Services ID, anahtar (.p8) | Konsol → Auth → Apple sağlayıcısını açmak (Services ID, Team ID, Key ID, .p8). İstemci: `ASAuthorizationAppleIDProvider` + nonce → `OAuthProvider.appleCredential`. Hesap silmede `Auth.auth().revokeToken(withAuthorizationCode:)` istemcide çağrılır, sunucu gerekmez. "E-postayı gizle" relay adresi: öğretmen ve veli e-posta akışları gözden geçirilir. `checkEmailRegistered` / `findTeacherEmailByUserId` relay adresle çalışır, değişiklik gerekmeyebilir |
| **APNs / FCM** | APNs kimlik anahtarı (.p8) → Firebase konsolu → Cloud Messaging → iOS uygulaması. *Push Notifications* yeteneği. Gerçek cihaz (simülatör uzaktan bildirimi yalnızca sınırlı destekler) | **Sunucu değişikliği:** `sendUserNotification` (index.js:~5990-6075) yalnızca `data` gönderiyor. iOS için `apns: { payload: { aps: { alert: {title, body}, sound, 'mutable-content' } } }` ya da `notification` bloğu eklenmeli. Jeton kaydında platform alanı (`fcmDevices[].platform: 'ios'`) olursa sunucu iOS'a ayrı biçimde gönderebilir. İstemci: `Messaging.messaging().apnsToken`, jetonu `U.fcmDevices`'a Android'deki biçimde yazma |
| **StoreKit 2** | App Store Connect ürünleri (`gold_*`, `keys_*`, `sobi_credits_*`, `pro_monthly`), paylaşılan gizli anahtar yerine App Store Server API anahtarı | **Yeni sunucu işleri:** `redeemAppStorePurchase` callable (JWS `signedTransactionInfo` doğrulama; Apple kök sertifikası ve `@apple/app-store-server-library`; `transactionId` ile idempotans, `processedPurchases` benzeri; aynı `PLAY_PRODUCT_CATALOG` ödülleri). Abonelik için `originalTransactionId` → `plan`, `planExpiresAt`, sahiplik bağlama (`ownsStoredPlan` mantığının Apple karşılığı). App Store Server Notifications v2 için `onRequest` uç noktası (yenileme, iade, iptal; `reconcileVoidedPurchases` karşılığı). Hoş geldin kredisi `deviceKey`. İstemci: işlem sunucu onayından sonra `finish()` |
| **App Check (App Attest)** | App Attest yeteneği, gerçek cihaz | Konsolda iOS uygulamasına App Attest sağlayıcısı. Zorlama açılacaksa iOS ilk sürümünde SDK bulunmalı |
| **Gerçek cihaz / TestFlight** | imzalama, App Store Connect API anahtarı (Codemagic) | Crashlytics dSYM yükleme betiği |

---

## 9. Onay gerektirir

Kullanıcı kuralı: `functions/`, Firestore kuralları ve `firebase.json` onaysız değiştirilmez. Konsol ayarları da kullanıcıya aittir.

**Konsol (kod değil, kullanıcı yapar ya da onaylar):**

1. **Remote Config:** iOS için ayrı sürüm anahtarı, ör. `ios_min_build` (varsayılan 0). İstemci bu anahtarı kendi `CFBundleVersion` değeriyle karşılaştırır. İki seçenek var:
   - `min_version_code`'a "platform = iOS" koşullu değer vermek.
   - Ayrı anahtar açmak. Önerilen bu, daha az karışıklık çıkarır.
   - Hangisi seçilirse seçilsin, iOS istemcisi `min_version_code`'u **okumamalı**.
2. **App Check:** zorlamanın kapalı olduğunun doğrulanması. İleride debug jetonu kaydı gerekebilir.
3. **Test hesabı:** Authentication → Add user. Codemagic gizli değişkenleri.
4. **Google Cloud OAuth onay ekranı:** yayın durumu kontrol edilmeli.
5. **Apple sağlayıcısı ve APNs anahtarı** (bölüm 8).

**`functions/` değişiklikleri (ayrı iş, her biri onayla; push deploy eder):**

1. `sendUserNotification`: `apns` bloğu / `notification` alanı (iOS bildirimleri görünür olsun). Android data-only davranışı bozulmamalı. Bunun için platforma göre ayrı mesaj gerekir; jeton kaydına `platform` alanı eklenir, ya da `apns` bloğu Android'i etkilemediği için tek mesaja eklenebilir.
2. `redeemAppStorePurchase` (+ abonelik karşılığı) ve App Store Server Notifications v2 uç noktası; iade/iptal mutabakatı.
3. (İsteğe bağlı) iOS istemcisinin App Check'siz OTP isteklerinin 100'lük kovaya takılmaması. Normalde App Attest bağlanınca kendiliğinden çözülür; sunucu değişikliği önerilmez.

**`firestore.rules`:**

- Bugünkü kurallarda iOS'u engelleyen bir şey bulunmadı.
- `fcmDevices[].platform` alanı eklenecekse `users` güncelleme kuralında `fcmDevices` alanının biçim kontrolü var mı bakılmalı; varsa kural değişikliği onay ister.
- iOS'a özgü yeni bir belge yolu planlanmıyor.

**`firebase.json`:** değişiklik gerekmiyor.

---

## 10. Açık sorular / kullanıcıdan gereken kararlar

1. **App Check zorlaması** konsolda gerçekten kapalı mı (Firestore, Functions, Auth, Storage)? Açıksa Aşama A'dan önce debug sağlayıcı gerekir.
2. **Test hesabı:** hangi e-posta? Kullanıcı konsoldan şifreli hesap açıp Codemagic'e `IOS_TEST_EPOSTA` ve `IOS_TEST_SIFRE` girmeyi kabul ediyor mu?
3. **Lider tablosu:** test hesabının skorları canlı tabloda görünsün mü, yoksa iOS geliştirme sürecinde `submitLeaderboardScore` test hesabı için atlansın mı?
4. **Remote Config:** iOS için ayrı anahtar (`ios_min_build`) mı, koşullu değer mi?
5. **Derleme süresi:** Firebase eklendikten sonra 45 dk'ya yaklaşılırsa öncelik ne olsun? Seçenekler: galeriyi kısaltmak, SPM önbelleği, `max_build_duration` 60.
6. **Kesin paket kimliği:** `com.sorobit.app` kalıcı mı? Değişirse Firebase'de yeni iOS uygulaması ve yeni plist gerekir; OAuth istemcisi de paket kimliğine bağlı.
7. **`deviceKey` (hoş geldin kredisi, yönlendirme):** iOS'ta `identifierForVendor` mı, anahtar zincirinde saklanan UUID mi? İkincisi uygulama silinip kurulunca da aynı kalır, Android'e daha yakın.
8. **Bildirimler:** iOS yayınından önce sunucuya `apns` bloğu eklenmesi onaylanıyor mu (Apple hesabı açılınca)?
