# Zincir gelir takibi: öğrenci → kurs → zincir eşleştirmesi

Tarih: 30.11.2026. Bağlam: Endonezya zincir teklifi (`endonezya_zincir_teklifi.md`, bölüm 5.0). Teklif şu: abone olan her öğrencinin net gelirinin %80'i zincire verilir. Bu belge, bunun bugünkü kodla ölçülüp ölçülemeyeceğine bakıyor.

## Kısa cevap

**Bugün güvenilir biçimde yapılamıyor.** Öğrencinin şu anki kursu biliniyor, satın almanın hangi kullanıcıya ait olduğu da biliniyor, ama ikisi birbirine bağlanmıyor. Zincir (üst kurum) kavramı ise hiç yok. Teklif gönderilebilir, ancak ilk zincir öğrencisi abone olmadan önce aşağıdaki "en basit çözüm" yapılmalı. Yoksa geçmiş ayların geliri sonradan doğru kursa yazılamaz.

## Bugün ne var

| Katman | Nerede | Ne tutuluyor |
|---|---|---|
| Kurs | `courses/{courseId}` | `name`, `createdAt`, bağımsız öğretmen için `independent: true`. `tools/kurs/kurs_ogretmeni_ata.js` açıyor. |
| Öğretmen → kurs | `users/{öğretmenUid}.courseId` | Yalnızca script yazar, istemci yazamaz. |
| Sınıf | `classes/{classId}` | `courseId` (öğretmenden kopya), `ownerUid`, `teacherUids[]`, `joinCode`, `studentCount` (`functions/index.js` `createClass`). |
| Öğrenci → sınıf | `users/{öğrenciUid}` | `classId`, `courseId`, `classTeacherUids[]`, `classJoinedAt`. Bir öğrenci aynı anda tek sınıfta. |
| Satın alma kaydı | `processedPurchases/{purchaseToken}` | `uid`, `productId`, `type`. Tek seferlikte `orderId` var, abonelikte `subscriptionState` ve `expiryTime` var. |
| İadeler | `reconcileVoidedPurchases` (günlük) | Kayda `voided`, `voidedAt` yazılıyor. |
| GA4 | `purchase` olayı | `transaction_id` (orderId), `value`, `currency`. Bu liste fiyatı, gerçekte ödenen tutar değil. Yalnızca uygulama içindeki ilk alımı sayıyor. |

Not: Soru ve ödev kayıtları (`questions`, `homeworks`) zaten o anki `classId` ve `courseId` değerlerini kopyalıyor. Satın alma için de aynı kalıp kullanılabilir.

## Ne eksik

1. **Satın alma ↔ kurs bağı yok.** `processedPurchases` içinde `classId` ya da `courseId` yok. Sonradan `uid → users.courseId` ile birleştirme yapılabilir, ama bu yalnızca öğrencinin *bugünkü* sınıfını verir:
   - Sınıftan ayrılan öğrencinin geçmiş geliri kaybolur. `leaveClass` alanları siliyor, geçmiş tutulmuyor.
   - `deleteClass` sınıfı ve üyeleri kalıcı siliyor, tüm öğrencilerin bağı gidiyor.
   - Kurs değiştiren öğrencinin eski ödemeleri yeni kursa yazılır.
2. **Zincir kimliği yok.** `chainId` benzeri bir alan hiçbir yerde yok. Model iki katmanlı: kurs → öğretmen → sınıf.
3. **Ödeme olayı yok.** Abonelik kaydı token başına tek belge ve her yenilemede üzerine yazılıyor. Ayrı yenileme ödemeleri, fiyat, para birimi ve aboneliğin `orderId` değeri tutulmuyor. "Bu ay kaç ödeme alındı" sorusu sunucu verisinden cevaplanamıyor.
4. **Net gelir verisi yok.** Google payı, vergi ve kur farkı düşülmüş gerçek tutar yalnızca Play Console'un aylık kazanç raporunda (Earnings CSV) var. O rapor kullanıcıyı değil, **sipariş numarasını** (`GPA.xxxx..0`, `..1` …) gösteriyor.
5. **Rapor yok.** Aylık zincir başı gelir raporu üreten bir script yok.

## Uygulama durumu (30.11.2026, commit/deploy edilmedi)

- `functions/purchasePayments.js` + `functions/index.js`: her ödemede `purchasePayments/{orderId}` yazılıyor. Kapsam: tek seferlik alımlar, abonelik ilk ödemesi ve her yenileme (RTDN). Kayıtta o anki `classId`, `courseId` ve `chainId` var. Kayıt bir kez yazılır, sonra ezilmez. Hata satın almayı bozmaz. Test: `node functions/scripts/test-purchase-payments.js`.
- `tools/kurs/kurs_ogretmeni_ata.js --zincir <id>`: şubeyi zincire bağlar. Var olan bir şube için `--kurs x --zincir y --yaz` yeterli.
- `tools/kurs/zincir_gelir_raporu.js <earnings.csv> [--zincir id] [--pay 0.8] [--kesinti 0]`:
  - Zincir ve şube başına net tutarı, payı ve eşleşmeyen siparişleri listeler.
  - Yanına iki CSV yazar: özet ve sipariş dökümü.
  - `--kesinti`: vergi/stopaj kesintisi paydan önce düşülecekse kullanılır (bkz. `zincir_odeme_yontemi.md`).
- Gerçek bir Play Earnings CSV ile henüz denenmedi. Sütun adları bellekten alındı, ilk ayın raporunda kontrol edilmeli.
- Bu değişiklik deploy edilmeden önce yapılan ödemeler raporda "eşleşmeyen" olarak çıkar.

### Operasyon akışı

1. **Bir kerelik:** Bu değişiklik deploy edilir (ilk zincir öğrencisinden önce).
2. **Her anlaşmada:** Öğretmen hesabını açar ve kullanıcı adını verir. `kurs_ogretmeni_ata.js` scripti `--zincir` seçeneğiyle çalıştırılır (önce kuru çalışma, sonra `--yaz`). Bu, öğretmen sınıf açmadan önce yapılmalı.
   **Öğretmen onayı ayrı adım:** Sınıf açmak için kurs bağı yetmez, `teacherApproved` da true olmalı (`functions/classes.js` `isApprovedTeacher`); kayıtta hep false açılır ve `kurs_ogretmeni_ata.js` onay vermez, yalnızca uyarı basar. İlk 20 kurs teklifinde `--ucretsiz-pro` da eklenir. (30.11.2026)
3. **Öğrenciler:** Sınıf koduyla katılır. Ayrıca bir iş gerekmez.
4. **Her ay / 3 ayda bir:** Play Console'dan kazanç CSV'si indirilir, `zincir_gelir_raporu.js` çalıştırılır, pay ödenir.

### Claude'a yazılacak mesaj şablonları

**Anlaşma sonrası, öğretmen hesabı açılınca** (her öğretmen için bir satır, sınıf açılmadan önce):

```
Yeni kurs:
Öğretmen kullanıcı adı: <ör. 123456AB>
Kurs (şube) adı: <ör. Sempoa Kreatif Bekasi>
Zincir: <ör. Sempoa Kreatif — tek şubeyse "bağımsız">
Anlaşma tarihi: <gg.aa.yyyy>
```

Claude önce kuru çalışmayı gösterir. Sen onaylayınca `--yaz` ile kaydeder ve "öğretmen artık sınıf açabilir" der.

**Dönem sonunda pay hesabı:**

```
Zincir raporu:
Dönem: <ör. Aralık 2026>
Dosya: <Play Console'dan indirilen kazanç CSV'sinin yolu>
Zincir: <hepsi | ör. Sempoa Kreatif>
Kesinti: <yok | ör. %15 stopaj paydan önce düşülsün>
```

Play Console'da CSV şurada: **Raporu indir → Finansal → Kazançlar (Earnings)** → ilgili ay. Claude zincir ve şube başına net tutarı, ödenecek %80'i ve eşleşmeyen siparişleri çıkarır.

## En basit çözüm önerisi (4 adım)

Amaç: Play kazanç raporundaki her satırı (sipariş no → net tutar) bir kursa ve zincire bağlamak.

1. **Zincir kimliği.** `courses/{id}.chainId` alanı eklenir (ör. `sempoa-kreatif`). Her şube bir `courses` belgesi olur. Zincir bilgisi `kurs_ogretmeni_ata.js` scriptine bir `--zincir` seçeneği eklenerek yazılır. Uygulamaya dokunmak gerekmez.
2. **Ödeme anında damga.** `redeemGooglePlayPurchase`, `syncSubscriptionForToken` ve RTDN yenilemesinde, öğrencinin o anki `classId`, `courseId` ve `chainId` değerleri bir ödeme kaydına yazılır. Bu kayıt `purchasePayments/{orderId}` olabilir. Alanlar: `uid`, `productId`, `orderId`, `classId`, `courseId`, `chainId`, `at`. Abonelikte `subscriptionsv2` yanıtındaki `latestOrderId` kullanılır, her yenileme yeni bir `..N` sipariş numarası ve yeni bir belge demek. Sadece sunucu (functions) değişir, yeni uygulama sürümü gerekmez.
3. **Aylık rapor scripti.** `tools/kurs/zincir_gelir_raporu.js` yazılır. Play Console'dan indirilen aylık Earnings CSV'yi okur ve sipariş numarasını `purchasePayments` ile eşleştirir. Zincir ve şube başına net tutarı, %80 payı ve eşleşmeyen siparişleri çıkarır. İadeler CSV'de eksi satır olarak geldiği için kendiliğinden düşer.
4. **(İsteğe bağlı) üyelik geçmişi.** Katılma ve ayrılma olayları `classMembershipLog` koleksiyonuna eklenir. Adım 2 varsa raporlama için şart değil, ama anlaşmazlıkta "öğrenci o tarihte hangi şubedeydi" sorusunun kanıtı olur.

İş büyüklüğü: 1–3. adımlar functions + script düzeyinde, kabaca bir oturumluk iş. Deploy, `claude/**` dalına push ile yalnızca değişen fonksiyonlara gider.

### Teklif metni için dikkat

- "Net gelir" Play'in Google payı ve vergi düşülmüş tutarı olarak tanımlanmalı. Raporda kullanılacak rakam bu.
- Atama kuralı açık yazılmalı. Önerim şu: ödeme, **ödeme anında** öğrencinin bağlı olduğu şubeye yazılır. Öğrenci ayrılırsa sonraki ödemeler zincire gitmez.
- **Karar (30.11.2026):** Abonelik ve tek seferlik alımların hepsi dahil. Net gelirin %80'i kursa/zincire, %20'si Sorobit'e kalır. Teklif metnindeki "abone olan" ifadesi "uygulama içi tüm ödemeler" olarak güncellenmeli.
- Adım 2 devreye girmeden önce yapılan ödemeler geriye dönük olarak doğru eşleştirilemez.

## Sınıftaki öğrenci Sobi'yi kullanabiliyor mu?

**Evet.** Sobi yalnızca öğretmen rolünde kapalı:
- `app/src/main/java/com/example/app/SobiAccess.kt:20` (rol ≠ öğretmen)
- `MainActivity.kt:1193` (Sobi sekmesi)

Sınıf üyeliğine (`classId`) bakan bir kısıt yok. Sunucu tarafı `functions/sobi/callable.js` da rol ya da sınıf kontrolü yapmıyor. Öğrencinin karşılaşabileceği tek sınır cüzdan: günlük ücretsiz mesaj sayısı Ücretsiz planda 2, Lite'ta 5, Pro'da 20. Sonrası Sobi kredisiyle ilerliyor.

Endonezce çalışıyor:
- Arayüz metinleri `values-in/strings_sobi.xml` dosyasında.
- İstemci `lang=id` gönderiyor.
- Sunucu `prompt_lang_id.md` dosyasını ekliyor. Bu dosyada sempoa terimleri var.

Teklifteki "öğrenci anlamadığı yeri yapay zekâ öğretmene sorar" vaadi bugünkü sürümde karşılanıyor. Tek uyarı, ücretsiz plandaki öğrencinin günde 2 mesaj hakkı olması.
