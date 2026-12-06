package com.example.app

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions

/**
 * Google Play Billing sarmalayıcısı.
 *
 * AKIŞ
 *   1. Play'den satın alma alınır → elimizde yalnızca `productId` + `purchaseToken` olur.
 *   2. Token sunucuya gönderilir; ödül miktarını SUNUCU belirler ve token'ı tek kullanımlık
 *      olarak işaretler. İstemci hiçbir zaman miktar göndermez.
 *   3. Sunucu onayladıktan SONRA ürün tüketilir (consumable) veya onaylanır (abonelik).
 *      Sıralama önemlidir: önce tüketilirse ve sunucu çağrısı düşerse kullanıcı parasını
 *      öder ama ödülü alamaz.
 *
 * Sunucu onayı gelmeden tüketilmeyen satın almalar Play tarafında durur; [refreshPurchases]
 * uygulama her açıldığında bunları yeniden gönderir.
 */
class BillingManager(context: Context) : PurchasesUpdatedListener {

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private val productDetails = mutableMapOf<String, ProductDetails>()
    private var reconnectAttempts = 0

    /** Fiyat etiketleri hazır olduğunda arayüzü tazelemek için. */
    var onPricesReady: (() -> Unit)? = null

    /** Sunucu ödülü verdikten sonra çağrılır (tüketilebilir ürünler). */
    var onPurchaseGranted: ((productId: String) -> Unit)? = null

    /** Abonelik sunucuda doğrulandıktan sonra çağrılır. */
    var onSubscriptionUpdated: (() -> Unit)? = null

    /** Kullanıcıya gösterilecek hata mesajı. İptal edilen satın almalarda çağrılmaz. */
    var onError: ((message: String) -> Unit)? = null

    /**
     * Satın alma akışı bitti (sonuç geldi ya da akış hiç açılamadı). MainActivity ders sonrası
     * kuyruğunu dürtmek için kuruyor; ekranlara göre değişen geri çağrılardan değil, bir kez
     * kuruluyor ([installDefaultBillingCallbacks] buna dokunmuyor).
     */
    var onPurchaseFlowEnded: (() -> Unit)? = null

    private val billingClient = BillingClient.newBuilder(appContext)
        .setListener(this)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder().enableOneTimeProducts().build()
        )
        .build()

    // ── Bağlantı ────────────────────────────────────────────────────────────

    fun start() {
        if (billingClient.isReady) {
            queryProductDetails()
            refreshPurchases()
            return
        }
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    reconnectAttempts = 0
                    queryProductDetails()
                    refreshPurchases()
                } else {
                    Log.w(TAG, "Billing bağlantısı kurulamadı: ${result.debugMessage}")
                }
            }

            override fun onBillingServiceDisconnected() {
                // Üstel geri çekilme ile yeniden dene; sonsuz döngüye girme.
                if (reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) return
                val delay = RECONNECT_BASE_DELAY_MS shl reconnectAttempts
                reconnectAttempts++
                main.postDelayed({ start() }, delay)
            }
        })
    }

    fun end() {
        onPricesReady = null
        onPurchaseGranted = null
        onSubscriptionUpdated = null
        onError = null
        if (billingClient.isReady) billingClient.endConnection()
    }

    // ── Ürün bilgileri / fiyatlar ───────────────────────────────────────────

    private fun queryProductDetails() {
        queryProductDetailsFor(BillingCatalog.consumables, BillingClient.ProductType.INAPP)
        queryProductDetailsFor(BillingCatalog.subscriptions, BillingClient.ProductType.SUBS)
    }

    private fun queryProductDetailsFor(productIds: List<String>, type: String) {
        val products = productIds.map { id ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(id)
                .setProductType(type)
                .build()
        }
        val params = QueryProductDetailsParams.newBuilder().setProductList(products).build()

        billingClient.queryProductDetailsAsync(params) { result, details ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                Log.w(TAG, "Ürün bilgisi alınamadı ($type): ${result.debugMessage}")
                return@queryProductDetailsAsync
            }
            // Billing 8'de sonuç ikiye ayrılır: gelenler ve Play'in bulamadıkları.
            val unfetched = details.unfetchedProductList
            if (unfetched.isNotEmpty()) {
                Log.w(TAG, "Play'de bulunamayan ürünler ($type): ${unfetched.joinToString { it.productId }}")
            }
            details.productDetailsList
                .filter { it.productType == BillingClient.ProductType.SUBS }
                .forEach { logSubscriptionOffers(it) }
            main.post {
                details.productDetailsList.forEach { productDetails[it.productId] = it }
                onPricesReady?.invoke()
            }
        }
    }

    /**
     * Play'in bu kullanıcı için hangi abonelik tekliflerini gönderdiğini Logcat'e yazar.
     *
     * Ücretsiz deneme teklifi eklendiğinde "geldi mi gelmedi mi" sorusunun arayüzden
     * cevabı yok: teklif hiç ulaşmamışsa da kullanıcı uygun değilse de düğmede aynı metin
     * çıkıyor. Bu log ikisini ayırıyor — teklif listesi boşsa/tek elemanlıysa deneme
     * ulaşmamış, iki elemanlıysa ulaşmış ve kullanıcı uygun demektir.
     *
     * Filtre: `adb logcat -s BillingManager`
     */
    private fun logSubscriptionOffers(details: ProductDetails) {
        val offers = details.subscriptionOfferDetails
        if (offers.isNullOrEmpty()) {
            Log.d(TAG, "OFFERS ${details.productId}: teklif YOK")
            return
        }
        val summary = offers.joinToString(" | ") { offer ->
            val phases = offer.pricingPhases.pricingPhaseList.joinToString(",") { phase ->
                "${phase.formattedPrice}/${phase.billingPeriod}"
            }
            "offerId=${offer.offerId ?: "(temel plan)"} basePlan=${offer.basePlanId} [$phases]"
        }
        Log.d(TAG, "OFFERS ${details.productId} (${offers.size} adet): $summary")
    }

    /**
     * Kullanıcı için geçerli abonelik teklifini seçer.
     *
     * Play, `subscriptionOfferDetails` içinde kullanıcının UYGUN OLDUĞU teklifleri döndürür
     * ve sıralarını garanti ETMEZ. Ücretsiz deneme teklifi eklendiğinde liste iki elemanlı
     * olur (deneme + temel plan); `first()` almak, denemeye hak kazanmış kullanıcıdan ilk gün
     * para çekilmesine yol açabilir. Bu yüzden ilk fiyat aşaması en ucuz olan teklif seçilir:
     * deneme (0) ya da tanıtım indirimi varsa o, yoksa temel plan.
     *
     * Uygun olmayan kullanıcıya Play deneme teklifini zaten hiç göndermediği için ters yönde
     * ("herkese bedava") bir risk yoktur.
     */
    private fun bestOffer(details: ProductDetails): ProductDetails.SubscriptionOfferDetails? {
        val offers = details.subscriptionOfferDetails ?: return null
        return offers.minByOrNull { offer ->
            offer.pricingPhases.pricingPhaseList.firstOrNull()?.priceAmountMicros ?: Long.MAX_VALUE
        }
    }

    /**
     * Play'in yerelleştirdiği fiyat etiketi (ör. "₺20,99"). Ürün bilgisi henüz gelmediyse
     * veya ürün Play Console'da tanımlı değilse null döner — arayüz bu durumda kendi
     * yedek metnini göstermelidir.
     *
     * Aboneliklerde SON fiyat aşaması okunur: deneme/tanıtım aşamalarından sonraki, kullanıcının
     * asıl ödeyeceği tutar budur.
     */
    /**
     * Satın alma anında ŞİMDİ alınacak tutar (mikro) ve para birimi; ölçümde `value` için.
     *
     * Tek seferlik ürünlerde `oneTimePurchaseOfferDetails`; abonelikte [bestOffer]'ın İLK fiyat
     * aşaması. Eskiden SON aşama alınıyordu ve ücretsiz deneme başlangıcı tam aylık ücretle
     * `purchase` (gelir) yazılıyordu; artık denemede 0 döner (bkz. [logPurchaseToAnalytics]),
     * tanıtım indiriminde indirimli tutar. Arayüzdeki fiyat etiketi ([formattedPrice]) yine son aşama.
     */
    private fun chargedNowOf(productId: String): Pair<Long, String>? {
        val details = productDetails[productId] ?: return null
        details.oneTimePurchaseOfferDetails?.let {
            return it.priceAmountMicros to it.priceCurrencyCode
        }
        val phase = bestOffer(details)
            ?.pricingPhases
            ?.pricingPhaseList
            ?.firstOrNull() ?: return null
        return phase.priceAmountMicros to phase.priceCurrencyCode
    }

    /**
     * Ödeme ekranı açılırken seçilen teklifin şimdi alınacak tutarı (ürün → mikro, para birimi).
     * Sonuç geldiğinde ürün bilgisi değişmiş olabilir (ör. deneme kullanılınca Play teklifi
     * kaldırır); ölçüm açılıştaki teklife göre yapılıyor.
     */
    private val launchedChargeNow = mutableMapOf<String, Pair<Long, String>>()

    /** Son açılan ödeme ekranının ürünü; vazgeçme/hata sonucunda Play ürün kimliği vermiyor. */
    @Volatile private var lastLaunchedProductId: String? = null

    /** Analytics'in beklediği birim: mikro değil, para biriminin kendisi. */
    private fun microsToUnits(micros: Long): Double = micros / 1_000_000.0

    fun formattedPrice(productId: String): String? {
        val details = productDetails[productId] ?: return null
        details.oneTimePurchaseOfferDetails?.let { return it.formattedPrice }
        return bestOffer(details)
            ?.pricingPhases
            ?.pricingPhaseList
            ?.lastOrNull()
            ?.formattedPrice
    }

    /**
     * Bu kullanıcı bu abonelikte ücretsiz denemeye uygunsa denemenin gün sayısı, değilse null.
     *
     * Play uygun olmayan kullanıcıya deneme teklifini hiç göndermediği için, "teklifte ilk
     * aşama bedava mı" sorusu aynı zamanda "bu kullanıcı denemeye uygun mu" sorusunun da
     * cevabıdır. Arayüz, uygun OLMAYAN kullanıcıya "1 hafta ücretsiz" yazmamalıdır.
     */
    fun freeTrialDays(productId: String): Int? {
        val details = productDetails[productId] ?: return null
        val firstPhase = bestOffer(details)?.pricingPhases?.pricingPhaseList?.firstOrNull()
            ?: return null
        if (firstPhase.priceAmountMicros != 0L) return null
        return isoPeriodToDays(firstPhase.billingPeriod)
    }

    /**
     * ISO-8601 süre metnini (Play "P1W", "P7D", "P1M" gibi verir) gün sayısına çevirir.
     * Ay/yıl yaklaşık alınır; burada amaç takvim hesabı değil, "7 gün ücretsiz" etiketi.
     */
    private fun isoPeriodToDays(period: String?): Int? {
        val match = Regex("^P(?:(\\d+)Y)?(?:(\\d+)M)?(?:(\\d+)W)?(?:(\\d+)D)?$")
            .find(period.orEmpty()) ?: return null
        val (y, mo, w, d) = match.destructured
        val days = (y.toIntOrNull() ?: 0) * 365 +
            (mo.toIntOrNull() ?: 0) * 30 +
            (w.toIntOrNull() ?: 0) * 7 +
            (d.toIntOrNull() ?: 0)
        return days.takeIf { it > 0 }
    }

    /**
     * Aboneliğin dönem tutarı (mikro birim) ve para birimi kodu.
     *
     * Yıllık karşılık gibi türetilmiş rakamları biçimlenmiş metni ayrıştırarak hesaplamak
     * ülkeden ülkeye kırılır (ondalık ayracı, sembol konumu); bu yüzden ham değer verilir.
     */
    fun subscriptionPriceAmount(productId: String): Pair<Long, String>? {
        val details = productDetails[productId] ?: return null
        val phase = bestOffer(details)
            ?.pricingPhases
            ?.pricingPhaseList
            ?.lastOrNull() ?: return null
        return phase.priceAmountMicros to phase.priceCurrencyCode
    }

    fun isReady(): Boolean = billingClient.isReady

    // ── Satın alma başlatma ─────────────────────────────────────────────────

    /**
     * Satın alma akışının başladığı an (monoton saat); 0 = akış yok.
     *
     * Ders sonrası ekran kuyruğu (rozet, yeni seri…) bunu soruyor ([isPurchaseFlowActive]).
     * Plan ekranı satın almayı başlatıp HEMEN kapanıyor, Play'in ödeme penceresi ise
     * asenkron geliyor (önce mevcut abonelik sorgusu). Aradaki boşlukta uygulama hâlâ önde
     * olduğu için kuyruk "engel yok" deyip rozeti açıyor, ödeme penceresi onun üstüne
     * geliyordu; kullanıcı dönünce kutlamayı yarısından görüyordu.
     */
    @Volatile private var purchaseFlowStartedAtMs = 0L

    /**
     * Satın alma akışı sürüyor mu: başlatıldı, sonucu ([onPurchasesUpdated]) henüz gelmedi.
     *
     * Süre sınırı yalnızca güvenlik ağı: sonuç bir sebeple hiç gelmezse kuyruk sonsuza kadar
     * kilitli kalmasın. Ödeme penceresi açıkken uygulama zaten arka planda (kuyruk o sırada
     * kendiliğinden bekliyor), yani sınır pratikte yalnızca pencere açılana kadarki boşluğu
     * ve dönüşteki kısa anı kapsıyor.
     */
    fun isPurchaseFlowActive(): Boolean {
        val startedAt = purchaseFlowStartedAtMs
        return startedAt != 0L &&
            android.os.SystemClock.elapsedRealtime() - startedAt < PURCHASE_FLOW_MAX_MS
    }

    private fun endPurchaseFlow() {
        if (purchaseFlowStartedAtMs == 0L) return
        purchaseFlowStartedAtMs = 0L
        main.post { onPurchaseFlowEnded?.invoke() }
    }

    fun launchPurchase(activity: Activity, productId: String) {
        // Mağaza öğretmene zaten açılmıyor; bu, mağaza dışındaki girişler için (Pro tanıtımı →
        // plan ekranı) son kapı.
        if (TeacherApprovalGate.blockPurchasesForTeacher(activity)) return
        purchaseFlowStartedAtMs = android.os.SystemClock.elapsedRealtime()
        val details = productDetails[productId]
        if (details == null) {
            endPurchaseFlow()
            onError?.invoke(appString(R.string.ui_urun_su_anda_alinamiyor_daha_sonra))
            // Ürün bilgisi eksikse bağlantı kopmuş olabilir; sessizce tazele.
            start()
            return
        }

        if (details.productType != BillingClient.ProductType.SUBS) {
            startFlow(activity, details, existingSubscription = null)
            return
        }

        // Abonelikte, kullanıcının BAŞKA bir aboneliği varsa satın alma değil GEÇİŞ
        // yapılmalı. Bu sorgu asenkron olduğu için akış ikiye bölünüyor.
        findOtherActiveSubscription(productId) { existing ->
            startFlow(activity, details, existing)
        }
    }

    /**
     * Kullanıcının [excludingProductId] dışındaki aktif aboneliğini bulur.
     *
     * Sorgu başarısız olursa null döner ve akış normal satın alma olarak devam eder:
     * geçiş yapılamaması, satın almanın hiç açılmamasından iyidir.
     */
    private fun findOtherActiveSubscription(
        excludingProductId: String,
        onResult: (Purchase?) -> Unit,
    ) {
        if (!billingClient.isReady) {
            onResult(null)
            return
        }
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        billingClient.queryPurchasesAsync(params) { result, purchases ->
            val existing = if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                purchases.firstOrNull { purchase ->
                    purchase.purchaseState == Purchase.PurchaseState.PURCHASED &&
                        purchase.products.none { it == excludingProductId } &&
                        purchase.products.any { it in BillingCatalog.subscriptions }
                }
            } else {
                Log.w(TAG, "Mevcut abonelikler sorgulanamadı: ${result.debugMessage}")
                null
            }
            main.post { onResult(existing) }
        }
    }

    /**
     * Satın alma / geçiş ekranını açar.
     *
     * [existingSubscription] doluysa Play, YENİ bir abonelik açmak yerine mevcut olanı
     * değiştirir. Bu parametre olmadan kullanıcı iki aboneliğe birden para öder — Lite
     * abonesi Pro'ya bastığında Lite'ı olduğu yerde kalıyordu.
     */
    private fun startFlow(
        activity: Activity,
        details: ProductDetails,
        existingSubscription: Purchase?,
    ) {
        val paramsBuilder = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)

        // Abonelikler için teklif (offer) token'ı zorunludur. Hangi teklif seçileceği
        // önemlidir; bkz. [bestOffer].
        if (details.productType == BillingClient.ProductType.SUBS) {
            val offerToken = bestOffer(details)?.offerToken
            if (offerToken == null) {
                endPurchaseFlow()
                onError?.invoke(appString(R.string.ui_abonelik_teklifi_bulunamadi))
                return
            }
            paramsBuilder.setOfferToken(offerToken)
        }

        val flowBuilder = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(paramsBuilder.build()))

        if (existingSubscription != null) {
            val oldProductId = existingSubscription.products
                .firstOrNull { it in BillingCatalog.subscriptions }
            val newRank = BillingCatalog.subscriptionRank(details.productId)
            val oldRank = BillingCatalog.subscriptionRank(oldProductId.orEmpty())

            // YÜKSELTME (Lite → Pro): anında geçer, kalan gün için farkı öder, fatura
            // tarihi değişmez. DÜŞÜRME (Pro → Lite): ödediği dönemi sonuna kadar kullanır,
            // Lite bir sonraki yenilemede başlar — böylece iade/kredi hesabı gerekmiyor.
            //
            // Mod seçimi tercih değil zorunluluk: CHARGE_PRORATED_PRICE yalnızca yükseltmede
            // geçerli, düşürmede Play çağrıyı hata ile reddediyor.
            val replacementMode = if (newRank > oldRank) {
                BillingFlowParams.SubscriptionUpdateParams.ReplacementMode.CHARGE_PRORATED_PRICE
            } else {
                BillingFlowParams.SubscriptionUpdateParams.ReplacementMode.DEFERRED
            }
            Log.d(
                TAG,
                "Abonelik geçişi: $oldProductId(rank=$oldRank) → ${details.productId}" +
                    "(rank=$newRank) mode=$replacementMode",
            )
            flowBuilder.setSubscriptionUpdateParams(
                BillingFlowParams.SubscriptionUpdateParams.newBuilder()
                    .setOldPurchaseToken(existingSubscription.purchaseToken)
                    .setSubscriptionReplacementMode(replacementMode)
                    .build()
            )
        }

        val result = billingClient.launchBillingFlow(activity, flowBuilder.build())
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            endPurchaseFlow()
            Log.w(TAG, "Satın alma ekranı açılamadı: ${result.debugMessage}")
            AnalyticsLogger.logPurchaseFailed(details.productId, "launch_error_${result.responseCode}")
            onError?.invoke(appString(R.string.ui_satin_alma_baslatilamadi))
            return
        }
        // Ölçüm, ekranın gerçekten açıldığı yerde: yukarıdaki erken çıkışlar (ürün bilgisi yok,
        // teklif token'ı yok, Play akışı reddetti) "vazgeçti" sayılmamalı, hiç başlamadılar.
        // `value` şimdi alınacak tutar: ücretsiz denemede 0 (eskiden tam aylık ücretti).
        lastLaunchedProductId = details.productId
        val price = chargedNowOf(details.productId)
        if (price != null) launchedChargeNow[details.productId] = price
        AnalyticsLogger.logPurchaseStarted(
            productId = details.productId,
            value = price?.first?.let { microsToUnits(it) },
            currency = price?.second,
        )
    }

    // ── Satın alma sonuçları ────────────────────────────────────────────────

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        // Akış bitti (satın aldı, vazgeçti ya da hata): bekleyen ders sonrası ekranları
        // artık gösterilebilir; kuyruk dönüşteki onResume'da ya da bekçisinin turunda soruyor.
        endPurchaseFlow()
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                purchases?.forEach { purchase ->
                    logPurchaseToAnalytics(purchase)
                    processPurchase(purchase)
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                // Kullanıcıya mesaj yok (sessiz); yalnızca ölçüm.
                AnalyticsLogger.logPurchaseFailed(lastLaunchedProductId, "user_canceled")
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                // Önceki satın alma tüketilmemiş olabilir; yeniden göndermeyi dene.
                refreshPurchases()
            }
            else -> {
                Log.w(TAG, "Satın alma hatası: ${result.responseCode} ${result.debugMessage}")
                AnalyticsLogger.logPurchaseFailed(lastLaunchedProductId, "error_${result.responseCode}")
                onError?.invoke(appString(R.string.ui_satin_alma_tamamlanamadi))
            }
        }
        lastLaunchedProductId = null
    }

    /**
     * Satın almayı ölçüme bildirir.
     *
     * **Yalnızca [onPurchasesUpdated]'dan çağrılır, [processPurchase]'tan DEĞİL.**
     * [refreshPurchases] uygulama her açıldığında Play'de duran aktif aboneliği tekrar
     * `processPurchase`'a sokuyor; ölçüm oraya konsaydı tek bir aboneden ayda otuz satın alma
     * kaydedilirdi. `queryPurchasesAsync` bu geri çağırımı tetiklemez, `launchBillingFlow`
     * tetikler — yani burası "az önce ödeme yapıldı" anlamına gelen tek yer.
     */
    private fun logPurchaseToAnalytics(purchase: Purchase) {
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) return
        val productId = purchase.products.firstOrNull() ?: return
        // Ödeme ekranı açılırken seçilen teklif; yoksa (ör. süreç yeniden doğdu) şimdiki teklif.
        val price = launchedChargeNow.remove(productId) ?: chargedNowOf(productId)
        // Abonelikte ilk aşama 0 = ücretsiz deneme başladı: gelir değil, ayrı olay.
        if (productId in BillingCatalog.subscriptions && price != null && price.first == 0L) {
            AnalyticsLogger.logTrialStarted(productId = productId, currency = price.second)
            return
        }
        AnalyticsLogger.logPurchase(
            productId = productId,
            transactionId = purchase.orderId,
            value = price?.first?.let { microsToUnits(it) },
            currency = price?.second,
        )
    }

    /**
     * Uygulama açılışında ve gerektiğinde çağrılır: Play'de duran ama sunucuya işlenmemiş
     * satın almaları yeniden gönderir (ödeme sonrası uygulama çökerse bu akış kurtarır).
     */
    fun refreshPurchases() {
        if (!billingClient.isReady) return
        listOf(BillingClient.ProductType.INAPP, BillingClient.ProductType.SUBS).forEach { type ->
            val params = QueryPurchasesParams.newBuilder().setProductType(type).build()
            billingClient.queryPurchasesAsync(params) { result, purchases ->
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    purchases.forEach { processPurchase(it) }
                }
            }
        }
    }

    /**
     * Hoş geldin kredisinin cihaz başına bir kez verilmesi için kullanılan tanımlayıcı.
     *
     * ANDROID_ID, Android 8'den beri (imza anahtarı + kullanıcı + cihaz) üçlüsüne özeldir ve
     * uygulama silinip yeniden kurulsa da DEĞİŞMEZ — yalnızca fabrika ayarlarına dönüşte
     * sıfırlanır. Uygulama verisini temizlemek de değiştirmez, bu yüzden istismarın ucuz
     * yollarını (yeni hesap, veri temizleme) kapatır.
     *
     * Ham değer yalnızca bu tek çağrıda gönderilir; sunucu salt'layıp özetler, ham hâlini
     * saklamaz ve loglamaz. Reklam kimliğiyle ilişkilendirilmez.
     */
    private fun deviceKeyForWelcomeCredit(): String? = runCatching {
        android.provider.Settings.Secure.getString(
            appContext.contentResolver,
            android.provider.Settings.Secure.ANDROID_ID,
        )
    }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun processPurchase(purchase: Purchase) {
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) return
        if (FirebaseAuth.getInstance().currentUser == null) {
            // Oturum yoksa ödül hangi hesaba yazılacağı belirsiz; satın alma Play'de durur ve
            // giriş yapıldıktan sonraki refreshPurchases() ile tekrar denenir.
            Log.w(TAG, "Oturum açık değil, satın alma ertelendi")
            return
        }

        val productId = purchase.products.firstOrNull() ?: return
        val isSubscription = productId in BillingCatalog.subscriptions
        val callable = if (isSubscription) FN_SUBSCRIPTION else FN_PRODUCT

        val payload = hashMapOf<String, Any>(
            "productId" to productId,
            "purchaseToken" to purchase.purchaseToken,
        )
        // Pro hoş geldin kredisi cihaz başına bir kez verilir; aksi halde aynı telefonda
        // yeni Google + yeni uygulama hesabı açarak ücretsiz deneme hediyesi tekrar tekrar
        // alınabiliyor. Ham değer sunucuda saklanmaz; salt'lanıp özetleniyor (bkz.
        // functions/index.js → welcomeCreditGrants). Yalnızca abonelik yolunda gönderilir.
        if (isSubscription) {
            deviceKeyForWelcomeCredit()?.let { payload["deviceKey"] = it }
        }

        FirebaseFunctions.getInstance()
            .getHttpsCallable(callable)
            .call(payload)
            .addOnSuccessListener {
                if (isSubscription) {
                    acknowledgeSubscription(purchase)
                    main.post { onSubscriptionUpdated?.invoke() }
                } else {
                    consumeProduct(purchase, productId)
                }
            }
            .addOnFailureListener { e ->
                // "already-exists": token zaten işlenmiş. Ödül verilmiş demektir; ürünü
                // tüketip Play tarafını temizlemek gerekir, yoksa kullanıcı tekrar satın alamaz.
                if (isAlreadyProcessed(e)) {
                    if (isSubscription) acknowledgeSubscription(purchase)
                    else consumeProduct(purchase, productId)
                    return@addOnFailureListener
                }
                // Abonelik cihazdaki Play hesabına aittir, uygulama hesabına değil. Başka bir
                // uygulama hesabı aynı aboneliği doğrulatmaya çalışırsa sunucu permission-denied
                // döner. Bu kalıcı bir durumdur: "tekrar denenecek" demek yanlış olur, çünkü
                // kullanıcı uygulamayı her açtığında aynı mesajı görürdü.
                if (isBoundToAnotherAccount(e)) {
                    Log.w(TAG, "Abonelik başka bir hesaba tanımlı: $productId")
                    main.post {
                        onError?.invoke(
                            appString(R.string.ui_bu_abonelik_bu_cihazdaki_google_play) +
                                appString(R.string.ui_hesabina_tanimli_aboneligi_o_hesapla_kullana)
                        )
                    }
                    return@addOnFailureListener
                }
                Log.e(TAG, "Satın alma sunucuda işlenemedi: $productId", e)
                main.post { onError?.invoke(appString(R.string.ui_satin_alma_dogrulanamadi_uygulamayi_tekrar_a)) }
            }
    }

    /** Abonelik bu cihazın Play hesabında var ama başka bir uygulama hesabına bağlı. */
    private fun isBoundToAnotherAccount(e: Exception): Boolean {
        val ffe = e as? com.google.firebase.functions.FirebaseFunctionsException ?: return false
        return ffe.code == com.google.firebase.functions.FirebaseFunctionsException.Code.PERMISSION_DENIED
    }

    private fun isAlreadyProcessed(e: Exception): Boolean {
        val ffe = e as? com.google.firebase.functions.FirebaseFunctionsException ?: return false
        return ffe.code == com.google.firebase.functions.FirebaseFunctionsException.Code.ALREADY_EXISTS
    }

    private fun consumeProduct(purchase: Purchase, productId: String) {
        val params = ConsumeParams.newBuilder()
            .setPurchaseToken(purchase.purchaseToken)
            .build()
        billingClient.consumeAsync(params) { result, _ ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                Log.w(TAG, "Ürün tüketilemedi: ${result.debugMessage}")
            }
            main.post { onPurchaseGranted?.invoke(productId) }
        }
    }

    private fun acknowledgeSubscription(purchase: Purchase) {
        if (purchase.isAcknowledged) return
        val params = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchase.purchaseToken)
            .build()
        billingClient.acknowledgePurchase(params) { result ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                Log.w(TAG, "Abonelik onaylanamadı: ${result.debugMessage}")
            }
        }
    }

    companion object {
        private const val TAG = "BillingManager"
        private const val FN_PRODUCT = "redeemGooglePlayPurchase"
        private const val FN_SUBSCRIPTION = "redeemGooglePlaySubscription"
        private const val MAX_RECONNECT_ATTEMPTS = 5
        private const val RECONNECT_BASE_DELAY_MS = 1000L

        /** [isPurchaseFlowActive]'in güvenlik sınırı. */
        private const val PURCHASE_FLOW_MAX_MS = 120_000L
    }
}
