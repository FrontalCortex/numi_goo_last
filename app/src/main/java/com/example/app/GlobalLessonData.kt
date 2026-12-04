package com.example.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.app.model.LessonItem
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken

object GlobalLessonData {
    data class ChestLessonRef(
        val partId: Int,
        val index: Int,
        val item: LessonItem,
    )

    /**
     * Ders adları ve ipuçları `strings_lessons.xml`'de; [createLessonItems] onları buradan okur.
     *
     * Şablon birçok yerden context'siz çağrılıyor ([LessonSuccessRateRepository], analytics),
     * bu yüzden uygulama context'i [NumiGooApplication.onCreate]'te bir kez veriliyor. Dil
     * değişince bellekteki [lessonItems] eski dilde kalır; dil seçimi uygulamayı yeniden
     * başlatmalı.
     */
    @Volatile private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun str(id: Int): String =
        (turkishOverride.get() ?: checkNotNull(appContext) { "GlobalLessonData.init çağrılmadan ders şablonu istendi" })
            .getString(id)

    /**
     * Ders adları bazı kayıtlarda KİMLİK olarak duruyor: günlük sorunun ünite adı (ortak başarı
     * istatistiğinin belge adı), sezon madalya/kupa parçaları. Bunlar dil ne olursa olsun Türkçe
     * yazılmalı, yoksa aynı ders iki dilde iki ayrı kayıt olur; gösterirken [localizeLessonText].
     * Thread'e özel: o sırada başka thread şablon okursa kendi dilinde okur.
     */
    private val turkishOverride = ThreadLocal<Context?>()
    private val turkishContext: Context by lazy {
        val base = checkNotNull(appContext) { "GlobalLessonData.init çağrılmadan ders şablonu istendi" }
        val config = android.content.res.Configuration(base.resources.configuration)
        config.setLocale(java.util.Locale(AppLanguage.TURKISH))
        base.createConfigurationContext(config)
    }

    /** [partId] şablonunun Türkçesi (kimlik olarak saklanacak metinler için). */
    fun createLessonItemsInTurkish(partId: Int): List<LessonItem> {
        turkishOverride.set(turkishContext)
        try {
            return createLessonItems(partId)
        } finally {
            turkishOverride.remove()
        }
    }

    private val turkishParts = java.util.concurrent.ConcurrentHashMap<Int, List<LessonItem>>()

    /** Dersin Türkçe şablonu (ad ve ünite adı kimlik olarak saklanacaksa); bulunamazsa null. */
    fun turkishItem(partId: Int, stableId: String): LessonItem? =
        turkishParts.getOrPut(partId) { createLessonItemsInTurkish(partId) }.firstOrNull { it.stableId == stableId }

    private const val LAST_PART_ID = 9

    /** Türkçe ders metni (ad, ünite adı, yarış adı) → uygulamanın dilindeki karşılığı. */
    private val lessonTextMap: Map<String, String> by lazy {
        val out = HashMap<String, String>()
        for (partId in 1..LAST_PART_ID) {
            val tr = createLessonItemsInTurkish(partId)
            val current = createLessonItems(partId)
            if (tr.size != current.size) continue
            for (i in tr.indices) {
                fun put(a: String?, b: String?) { if (!a.isNullOrBlank() && !b.isNullOrBlank()) out.putIfAbsent(a, b) }
                put(tr[i].title, current[i].title)
                put(tr[i].titleUnit, current[i].titleUnit)
                put(tr[i].raceTitle, current[i].raceTitle)
            }
        }
        out
    }

    /**
     * Kimlik olarak saklanmış Türkçe ders metnini gösterim için uygulamanın diline çevirir;
     * tanınmayan metin (eski kayıt, sunucunun yazdığı başka bir şey) olduğu gibi döner.
     */
    fun localizeLessonText(turkish: String): String =
        if (AppLanguage.isTurkish()) turkish else lessonTextMap[turkish] ?: turkish

    var globalPartId = 1 // geçici: test için Part 4'ten başlat
    private var _lessonItems: MutableList<LessonItem> = mutableListOf()
    val lessonItems: List<LessonItem> get() = _lessonItems

    private val firestore by lazy { FirebaseFirestore.getInstance() }
    private const val FIRESTORE_LESSON_PROGRESS = "lessonProgress"
    /** [FIRESTORE_LESSON_PROGRESS]/{partId} altındaki alt koleksiyon: her item'ın progress alanları {position} dokümanında. */
    private const val FIRESTORE_LESSON_ITEMS = "items"
    /** [createLessonItems] ile tanımlı tüm part id'leri; seed ve çapraz-part okumalar için. */
    private val SEED_PART_IDS = intArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
    private const val AUTH_WAIT_TIMEOUT_MS = 1500L
    private var lessonRealtimeListener: ListenerRegistration? = null
    private var lessonRealtimeUid: String? = null
    private var lessonRealtimePartId: Int? = null

    private enum class FirestoreLoadStatus {
        LOADED,
        NOT_FOUND,
        ERROR
    }

    private const val LOG_TAG = "LessonProgress"

    /**
     * Teşhis logu — yalnızca Logcat'e yazar.
     *
     * Not: Bu fonksiyon eskiden her çağrıda ham bir [Thread] açıp geliştirme makinesindeki
     * bir HTTP ingest ucuna (127.0.0.1:7913) timeout'suz POST atıyor, ayrıca göreli bir
     * dosya yoluna ("debug-33b519.log") yazmaya çalışıyordu. İkisi de üretim derlemesinde
     * işe yaramıyordu; kaldırıldı. İmza korundu, 12 çağrı noktası değişmedi.
     *
     * Logcat: `adb logcat -s DBG33b519`
     */
    private fun debugLog(hypothesisId: String, location: String, message: String, data: Map<String, Any?> = emptyMap()) {
        if (!BuildConfig.DEBUG) return
        try {
            val payload = mapOf(
                "sessionId" to "33b519",
                "runId" to "baseline",
                "hypothesisId" to hypothesisId,
                "location" to location,
                "message" to message,
                "data" to data,
                "timestamp" to System.currentTimeMillis(),
            )
            Log.d("DBG33b519", Gson().toJson(payload))
        } catch (_: Exception) {
        }
    }
    fun calculateGlobalCompletionPercentage(targetUid: String? = null, callback: (Int) -> Unit) {
        val uid = targetUid ?: FirebaseAuth.getInstance().currentUser?.uid ?: return callback(0)
        
        var totalValidItems = 0
        for (part in 1..6) {
            val items = createLessonItems(part)
            totalValidItems += items.count { it.type == LessonItem.TYPE_LESSON || it.type == LessonItem.TYPE_CHEST }
        }
        
        if (totalValidItems == 0) return callback(0)
        
        var completedValidItems = 0
        var partsProcessed = 0
        
        for (partId in 1..6) {
            readLessonItemsFromFirestore(uid, partId) { items, error ->
                if (error != null) {
                    Log.e(LOG_TAG, "Global progress fetch failed for part $partId", error)
                } else if (items != null) {
                    completedValidItems += items.count {
                        (it.type == LessonItem.TYPE_LESSON || it.type == LessonItem.TYPE_CHEST) && it.stepIsFinish
                    }
                }
                partsProcessed++
                if (partsProcessed == 6) {
                    val percentage = ((completedValidItems.toFloat() / totalValidItems.toFloat()) * 100).toInt()
                    callback(percentage)
                }
            }
        }
    }


    fun initialize(context: Context, partId: Int, onReady: (() -> Unit)? = null) {
        globalPartId = partId
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        Log.d(LOG_TAG, "initialize partId=$partId uid=${uid?.take(8) ?: "null"} onReady=${onReady != null}")
        // #region agent log
        debugLog(
            hypothesisId = "H1",
            location = "GlobalLessonData.kt:initialize",
            message = "initialize entry",
            data = mapOf("partId" to partId, "uidPresent" to (uid != null), "hasCallback" to (onReady != null)),
        )
        // #endregion

        // Local cache kaynak olarak kullanılmıyor; girişli kullanıcıda kaynak Firestore'dur.

        // Callback yoksa da cloud verisini asenkron çekmeyi dene; yoksa default'a düş.
        // Bu sayede yeni cihazda yanlışlıkla default veriyi cloud'un üstüne yazmayız.
        if (onReady == null) {
            val auth = FirebaseAuth.getInstance()
            val immediateUid = auth.currentUser?.uid
            // #region agent log
            debugLog(
                hypothesisId = "H1",
                location = "GlobalLessonData.kt:initialize:noCallbackBranch",
                message = "no-callback branch decision",
                data = mapOf("partId" to partId, "uidPresent" to (immediateUid != null)),
            )
            // #endregion
            if (immediateUid != null) {
                ensureLessonRealtimeSync(context.applicationContext, partId, immediateUid)
                Log.d(LOG_TAG, "initialize: no callback + uid present -> async loadFromFirestore partId=$partId")
                loadFromFirestore(context, partId, immediateUid) { status ->
                    when (status) {
                        FirestoreLoadStatus.LOADED -> {
                            Log.d(LOG_TAG, "initialize(no callback): using CLOUD data, items=${_lessonItems.size}")
                        }
                        FirestoreLoadStatus.NOT_FOUND -> {
                            Log.d(LOG_TAG, "initialize(no callback): NOT_FOUND -> applyDefaultLessonItems")
                            applyDefaultLessonItems(context, partId)
                        }
                        FirestoreLoadStatus.ERROR -> {
                            Log.w(LOG_TAG, "initialize(no callback): ERROR -> applyDefaultLessonItems(saveRemote=false)")
                            applyDefaultLessonItems(context, partId, saveRemote = false)
                        }
                    }
                }
            } else {
                Log.d(LOG_TAG, "initialize: no callback + uid null -> applyDefaultLessonItems(saveRemote=false)")
                applyDefaultLessonItems(context, partId, saveRemote = false)
            }
            return
        }

        // Callback var: Firestore'u mutlaka dene (auth geç açılıyorsa kısa süre bekle)
        val auth = FirebaseAuth.getInstance()
        val immediateUid = auth.currentUser?.uid
        if (immediateUid != null) {
            ensureLessonRealtimeSync(context.applicationContext, partId, immediateUid)
            Log.d(LOG_TAG, "initialize: uid present -> loadFromFirestore partId=$partId")
            loadFromFirestore(context, partId, immediateUid) { status ->
                Log.d(LOG_TAG, "initialize: loadFromFirestore result=$status")
                // #region agent log
                debugLog(
                    hypothesisId = "H3",
                    location = "GlobalLessonData.kt:initialize:uidPresent:status",
                    message = "loadFromFirestore completed",
                    data = mapOf("partId" to partId, "status" to status.name),
                )
                // #endregion
                when (status) {
                    FirestoreLoadStatus.LOADED -> Log.d(LOG_TAG, "initialize: using CLOUD data, items=${_lessonItems.size}")
                    FirestoreLoadStatus.NOT_FOUND -> {
                        Log.d(LOG_TAG, "initialize: NOT_FOUND -> applyDefaultLessonItems (first time or no cloud data)")
                        applyDefaultLessonItems(context, partId)
                    }
                    FirestoreLoadStatus.ERROR -> {
                        Log.w(LOG_TAG, "initialize: ERROR -> applyDefaultLessonItems(saveRemote=false) to avoid overwriting cloud")
                        applyDefaultLessonItems(context, partId, saveRemote = false)
                    }
                }
                onReady.invoke()
            }
            return
        }

        Log.d(LOG_TAG, "initialize: uid null -> waitForAuth (timeout ${AUTH_WAIT_TIMEOUT_MS}ms)")
        waitForAuthUid(auth, AUTH_WAIT_TIMEOUT_MS) { waitedUid ->
            if (waitedUid == null) {
                Log.d(LOG_TAG, "initialize: after wait still no uid -> applyDefaultLessonItems (guest)")
                applyDefaultLessonItems(context, partId)
                onReady.invoke()
                return@waitForAuthUid
            }
            ensureLessonRealtimeSync(context.applicationContext, partId, waitedUid)
            Log.d(LOG_TAG, "initialize: after wait uid present -> loadFromFirestore partId=$partId")
            loadFromFirestore(context, partId, waitedUid) { status ->
                Log.d(LOG_TAG, "initialize: loadFromFirestore result=$status")
                // #region agent log
                debugLog(
                    hypothesisId = "H3",
                    location = "GlobalLessonData.kt:initialize:waitedUid:status",
                    message = "loadFromFirestore completed after wait",
                    data = mapOf("partId" to partId, "status" to status.name),
                )
                // #endregion
                when (status) {
                    FirestoreLoadStatus.LOADED -> Log.d(LOG_TAG, "initialize: using CLOUD data, items=${_lessonItems.size}")
                    FirestoreLoadStatus.NOT_FOUND -> {
                        Log.d(LOG_TAG, "initialize: NOT_FOUND -> applyDefaultLessonItems")
                        applyDefaultLessonItems(context, partId)
                    }
                    FirestoreLoadStatus.ERROR -> {
                        Log.w(LOG_TAG, "initialize: ERROR -> applyDefaultLessonItems(saveRemote=false)")
                        applyDefaultLessonItems(context, partId, saveRemote = false)
                    }
                }
                onReady.invoke()
            }
        }
    }

    private fun ensureLessonRealtimeSync(appContext: Context, partId: Int, uid: String) {
        if (lessonRealtimeListener != null && lessonRealtimeUid == uid && lessonRealtimePartId == partId) return
        val oldListenerPartId = lessonRealtimePartId
        lessonRealtimeListener?.remove()
        lessonRealtimeListener = null
        lessonRealtimeUid = uid
        lessonRealtimePartId = partId

        // Part değiştiğinde eski part'ın _lessonItems'ını temizle.
        // Böylece yeni listener ateşlendiğinde merge mantığı eski part verisiyle
        // yeni part verisini karıştırmaz, doğrudan Firestore verisini kullanır.
        if (oldListenerPartId != null && oldListenerPartId != partId) {
            _lessonItems = mutableListOf()
        }

        lessonRealtimeListener = itemsCollectionRef(uid, partId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    return@addSnapshotListener
                }
                if (partId != globalPartId) {
                    Log.w(LOG_TAG, "ensureLessonRealtimeSync: Snapshot for partId=$partId ignored because globalPartId is $globalPartId")
                    return@addSnapshotListener
                }
                if (snapshot == null || snapshot.isEmpty) return@addSnapshotListener
                try {
                    val template = createLessonItems(partId)
                    // Yazma tarafı stableId ile anahtarlıyor (writeAllItemsToFirestore); burada
                    // yalnızca tamsayı anahtar aranırsa snapshot BOŞ görünür ve ilerleme
                    // sıfırlanmış gibi çizilir. Okuma sırası readLessonItemsFromFirestore ile aynı.
                    val byStableId = snapshot.documents.associate { it.id to it.data }
                    val byLegacyIndex = snapshot.documents.mapNotNull { d ->
                        d.id.toIntOrNull()?.let { it to d.data }
                    }.toMap()
                    val legacyPositions = LessonInsertions.legacyPositions(template)
                    val parsed = template.map { item ->
                        val data = byStableId[item.stableId]
                            ?: legacyPositions[item.stableId]?.let { byLegacyIndex[it] }
                            ?: return@map item
                        applyProgressFields(item, data)
                    }
                    val merged = if (_lessonItems.isEmpty()) {
                        parsed.toMutableList()
                    } else {
                        LessonProgressMerge.mergeListsPreferMoreProgress(_lessonItems, parsed)
                    }
                    if (LessonProgressMerge.sameProgressState(_lessonItems, merged)) {
                        return@addSnapshotListener
                    }
                    _lessonItems = withDerivedUnlocks(partId, merged)
                    LessonManager.refreshLessonsFromGlobalData()
                } catch (e: Exception) {
                    Log.e(LOG_TAG, "realtimeSnapshot parse/merge failed", e)
                }
            }
    }

    /**
     * Varsayılan ders listesi: [createLessonItems] + [AppPrefs] `tutorial1_login_flow_pending` ile part 1 index 1 düzeltmesi.
     * Bellekteki [_lessonItems] / [globalPartId] değiştirilmez; seed ve [applyDefaultLessonItems] ortak kaynak.
     */
    private fun buildDefaultLessonItemsForPart(context: Context, partId: Int): List<LessonItem> {
        val prefs = context.getSharedPreferences("AppPrefs", Context.MODE_PRIVATE)
        val tutorial1Pending = prefs.getBoolean("tutorial1_login_flow_pending", false)
        val items = createLessonItems(partId).toMutableList()
        if (partId == 1 && tutorial1Pending && items.size > 1) {
            val original = items[1]
            val updated = original.copy(
                tutorialIsFinish = true,
                currentStep = 2,
                startStepNumber = 2,
                stepCompletionStatus = listOf(true, false, false),
            )
            items[1] = updated
        }
        return items
    }

    /** Varsayılan ders listesini oluşturur ve [_lessonItems] + tercihe göre Firestore'a kaydeder. */
    private fun applyDefaultLessonItems(context: Context, partId: Int, saveRemote: Boolean = true) {
        Log.d(LOG_TAG, "applyDefaultLessonItems partId=$partId saveRemote=$saveRemote (overwrites current _lessonItems with defaults)")
        // #region agent log
        debugLog(
            hypothesisId = "H2",
            location = "GlobalLessonData.kt:applyDefaultLessonItems",
            message = "applying default lesson items",
            data = mapOf(
                "partId" to partId,
                "saveRemote" to saveRemote,
                "uidPresent" to (FirebaseAuth.getInstance().currentUser?.uid != null),
            ),
        )
        // #endregion
        _lessonItems = withDerivedUnlocks(partId, buildDefaultLessonItemsForPart(context, partId))
        saveToPreferences(context, saveRemote = saveRemote)
    }

    /**
     * Girişli kullanıcı için tüm seed part'larında `lessonProgress/{partId}` dokümanında `items` yoksa veya boşsa
     * varsayılan JSON yazar. Mevcut dolu `items` alanına dokunmaz. [_lessonItems] / [globalPartId] değiştirilmez.
     */
    fun seedAllLessonProgressIfMissing(context: Context) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid.isNullOrBlank()) {
            Log.d(LOG_TAG, "seedAllLessonProgressIfMissing skip (no uid)")
            return
        }
        val appCtx = context.applicationContext
        var idx = 0
        seedInFlight = true
        fun processNext() {
            if (idx >= SEED_PART_IDS.size) {
                Log.d(LOG_TAG, "seedAllLessonProgressIfMissing completed for uid=${uid.take(8)}...")
                seedInFlight = false
                val waiting = afterSeed.toList()
                afterSeed.clear()
                waiting.forEach { it() }
                return
            }
            val partId = SEED_PART_IDS[idx]
            idx++
            val items = buildDefaultLessonItemsForPart(appCtx, partId)
            if (items.isEmpty()) {
                Log.d(LOG_TAG, "seedAllLessonProgressIfMissing skip empty template partId=$partId")
                processNext()
                return
            }
            itemsCollectionRef(uid, partId).limit(1).get()
                .addOnSuccessListener { snap ->
                    if (!snap.isEmpty) {
                        processNext()
                        return@addOnSuccessListener
                    }
                    Log.d(LOG_TAG, "seedAllLessonProgressIfMissing writing partId=$partId items=${items.size}")
                    writeAllItemsToFirestore(uid, partId, items) { e ->
                        if (e != null) {
                            Log.e(LOG_TAG, "seedAllLessonProgressIfMissing write failed partId=$partId", e)
                        }
                        processNext()
                    }
                }
                .addOnFailureListener { e ->
                    Log.e(LOG_TAG, "seedAllLessonProgressIfMissing read failed partId=$partId", e)
                    processNext()
                }
        }
        processNext()
    }

    /**
     * [seedAllLessonProgressIfMissing] sürüyor mu. Öğretmen açması onu bekliyor: ikisi aynı
     * boş bölümü aynı anda okursa ikisi de "boş" görüp yazar ve sonra gelen kazanır —
     * tohumlama sonra gelirse açılmış dersler şablondaki kilitli hâline dönerdi ve bayrak
     * zaten yazıldığı için bir daha açılmazdı. Hepsi ana iş parçacığında (Firestore
     * geri çağrıları), kilit gerekmiyor.
     */
    private var seedInFlight = false
    private val afterSeed = mutableListOf<() -> Unit>()

    /** `users/{uid}` alanı: onaylı öğretmenin dersleri bir kez açıldı mı. */
    const val FIELD_TEACHER_LESSONS_UNLOCKED = "teacherLessonsUnlocked"
    private var teacherUnlockRunning = false

    /**
     * Onaylı öğretmenin derslerini İLK SEFERDE açar; sonrasında öğretmen kendi ilerlemesiyle
     * devam eder.
     *
     * - 1–6: türü ders veya sandık olan her item `isCompleted = true` (başlık ve yarış
     *   item'larına dokunulmuyor).
     * - 7–8: kilitli (`raceBusyLevel == 2`) her item 1'e, yani "BAŞLAT"a çekiliyor.
     *   Çözülmüş (0) item'a dokunulmuyor: hesap onaylanmadan önce yarış çözmüş bir öğretmenin
     *   "TAMAMLANDI"sı geri alınmasın. Yeni hesapta 0 olan item yok, hepsi 1 olur.
     *
     * İkisi de yalnızca AÇAR, hiçbir ilerlemeyi geri almaz. Tek seferliği
     * [FIELD_TEACHER_LESSONS_UNLOCKED] bayrağı sağlıyor ve bayrak ancak sekiz bölümün hepsi
     * yazıldıktan sonra konuyor; yarıda kalırsa bir sonraki açılışta baştan denenir (açma
     * kuralları zaten tekrar uygulanabilir olduğu için zararsız). Bayrak hesapta, cihazda
     * değil: öğretmen başka cihazdan girince yeniden açılmaz.
     *
     * Çağıran bayrağın yokluğunu ve onayı zaten kontrol etmiş olmalı (MainActivity, kendi
     * okuduğu kullanıcı dokümanından).
     */
    fun unlockLessonsForApprovedTeacherOnce(context: Context, uid: String) {
        if (seedInFlight) {
            afterSeed.add { unlockLessonsForApprovedTeacherOnce(context, uid) }
            return
        }
        // checkSubscriptionAndUpdateEnergy oturumda birkaç kez çalışıyor.
        if (teacherUnlockRunning) return
        teacherUnlockRunning = true
        val appCtx = context.applicationContext
        var idx = 0
        fun finish(success: Boolean) {
            teacherUnlockRunning = false
            if (!success) return
            firestore.collection("users").document(uid)
                .update(FIELD_TEACHER_LESSONS_UNLOCKED, true)
                .addOnFailureListener { e -> Log.w(LOG_TAG, "teacherUnlock: bayrak yazılamadı", e) }
            // Bellekteki bölüm de açılsın. Gerçek zamanlı dinleyici bunu tek başına
            // yapamıyor: yarışta birleştirme, ilerlemesi eşit olan iki item'dan BELLEKTEKİNİ
            // seçiyor, yani buluttaki 1 bellekteki 2'yi yenemezdi.
            if (FirebaseAuth.getInstance().currentUser?.uid == uid && _lessonItems.isNotEmpty()) {
                _lessonItems = withDerivedUnlocks(globalPartId, withTeacherUnlocks(globalPartId, _lessonItems))
                LessonManager.refreshLessonsFromGlobalData()
            }
            Log.d(LOG_TAG, "teacherUnlock: tamamlandı uid=${uid.take(8)}")
        }
        fun processNext() {
            if (idx >= SEED_PART_IDS.size) {
                finish(success = true)
                return
            }
            val partId = SEED_PART_IDS[idx]
            idx++
            readLessonItemsFromFirestore(uid, partId) { cloudItems, error ->
                if (error != null) {
                    Log.w(LOG_TAG, "teacherUnlock: okuma başarısız part=$partId", error)
                    finish(success = false)
                    return@readLessonItemsFromFirestore
                }
                // Bölüm hiç oynanmamışsa bütün liste yazılıyor: applyDefaultLessonItems'ın
                // ilk yüklemede yazacağı listenin aynısı, yalnızca açılmış hâli.
                val base = cloudItems ?: buildDefaultLessonItemsForPart(appCtx, partId)
                val unlocked = withTeacherUnlocks(partId, base)
                val toWrite = if (cloudItems == null) {
                    unlocked
                } else {
                    unlocked.filterIndexed { i, item -> item != base[i] }
                }
                if (toWrite.isEmpty()) {
                    processNext()
                    return@readLessonItemsFromFirestore
                }
                writeAllItemsToFirestore(uid, partId, toWrite) { e ->
                    if (e != null) {
                        Log.w(LOG_TAG, "teacherUnlock: yazma başarısız part=$partId", e)
                        finish(success = false)
                    } else {
                        processNext()
                    }
                }
            }
        }
        processNext()
    }

    /** [unlockLessonsForApprovedTeacherOnce]'ın açma kuralı; yalnızca açar, hiçbir şeyi kilitlemez. */
    private fun withTeacherUnlocks(partId: Int, items: List<LessonItem>): List<LessonItem> = when (partId) {
        in 1..6 -> items.map { item ->
            val playable = item.type == LessonItem.TYPE_LESSON || item.type == LessonItem.TYPE_CHEST
            if (playable && !item.isCompleted) item.copy(isCompleted = true) else item
        }
        7, 8 -> items.map { item ->
            if (item.raceBusyLevel == 2) item.copy(raceBusyLevel = 1) else item
        }
        else -> items
    }

    /**
     * Bir ders item'ının ilerlemesini belleğe ve Firestore'a yazar.
     *
     * ## Sessizce vazgeçtiği iki durum
     * Aşağıdaki iki kontrol yazmayı iptal ediyor ve bu İYİ bir şey: yanlış bölümün
     * defterine yazmak, hiç yazmamaktan kötü. Ama vazgeçiş ESKİDEN SESSİZDİ ve gerçek bir
     * veri kaybını görünmez kıldı: kupa dersi [globalPartId]'yi 9 yapıyor, kullanıcı o
     * bölüm yüklüyken harita dersine dönerse bitirdiği ders hiç kaydedilmiyordu —
     * uygulamayı yeniden açınca ders tamamlanmamış görünüyordu.
     *
     * Artık uyarı düşüyor. Bu satırı logcat'te görmek "ders kaybı yaşandı" demektir ve
     * asıl hata burada değil, [globalPartId]'yi yanlış bölümde bırakan akıştadır.
     */
    fun updateLessonItem(context: Context, position: Int, newItem: LessonItem) {
        if (newItem.partId != null && newItem.partId != globalPartId) {
            Log.w(
                LOG_TAG,
                "updateLessonItem ATLANDI (bolum uyusmuyor) — ilerleme KAYDEDILMEDI. " +
                    "item.partId=${newItem.partId} globalPartId=$globalPartId " +
                    "position=$position title=${newItem.title.take(30)}",
            )
            return
        }
        if (position !in _lessonItems.indices) {
            Log.w(
                LOG_TAG,
                "updateLessonItem ATLANDI (konum listede yok) — ilerleme KAYDEDILMEDI. " +
                    "position=$position listeBoyutu=${_lessonItems.size} " +
                    "globalPartId=$globalPartId title=${newItem.title.take(30)}",
            )
        }
        if (position in _lessonItems.indices) {
            _lessonItems[position] = newItem
            Log.d(LOG_TAG, "updateLessonItem position=$position title=${newItem.title.take(30)} stepIsFinish=${newItem.stepIsFinish} -> saving to Firestore")
            val uid = FirebaseAuth.getInstance().currentUser?.uid
            if (uid != null) {
                writeSingleItemToFirestore(uid, globalPartId, newItem) { e ->
                    if (e != null) {
                        Log.e(LOG_TAG, "updateLessonItem Firestore write failed position=$position", e)
                    }
                }
            }
            // Kupa dersi tamamlandığında liderlik senkronu: [record] tüm zamanların en iyisi (UI);
            // Firestore tahtasına yalnızca [leaderboardSeasonBest] (mevcut sezon) yazılır.
            // Not: globalPartId 4 ve 5 liderlik tablosunu desteklemiyor; bu partlar için submit atlanır.
            val leaderboardSupportedParts = setOf(1, 2, 3, 6, 7, 8)
            if (newItem.type == LessonItem.TYPE_CHEST && newItem.stepIsFinish &&
                globalPartId in leaderboardSupportedParts
            ) {
                val seasonNow = SeasonClock.currentSeason()
                val lbScore = newItem.leaderboardSubmitScore(seasonNow)
                if (lbScore != null && lbScore > 0) {
                    LessonLeaderboardRepository.submitBestIfNeeded(
                        globalPartId,
                        newItem.stableId,
                        lbScore,
                        season = seasonNow,
                        // Sezon sonunda madalya/kupa parçasının adı olur: Türkçe kimlik (localizeLessonText).
                        titleUnit = (turkishItem(globalPartId, newItem.stableId)?.titleUnit ?: newItem.titleUnit)
                            ?.trim()?.take(127),
                    )
                }
            }
        }
    }

    fun getLessonItem(position: Int): LessonItem? {
        return if (position in _lessonItems.indices) {
            _lessonItems[position]
        } else {
            null
        }
    }

    /**
     * Kilit durumunu LİSTE DURUMUNDAN türetir: bir ders, kendisi zaten açıksa **ya da** bir
     * önceki oynanabilir ders bitirilmişse ([LessonItem.stepIsFinish]) açıktır. Başlıklar
     * zincirde şeffaftır — ChestFragment'in sandıktan sonra +2 atlayarak başlığı geçmesiyle
     * aynı davranış.
     *
     * ## Neden gerekli
     * Kilit açma bugün yalnızca bir OLAY: ders bitince bir SONRAKİ satıra `isCompleted = true`
     * yazılıyor. Olay kaçarsa o ders kalıcı olarak kilitli kalır. Kaçtığı üç durum:
     *
     * 1. **Araya ders eklemek.** Kullanıcı p1_i02'yi çoktan bitirmiş; o an açılan satır
     *    p1_i03'tü. Sonradan araya eklenen ders için olay bir daha hiç tetiklenmez ve ders
     *    haritada sonsuza dek kilitli durur.
     * 2. Çevrimdışıyken veya çökme anında yazmanın kaybolması.
     * 3. Verinin elle/araçla düzeltilmesi.
     *
     * ## Yalnızca AÇAR, asla kilitlemez
     * Mevcut kullanıcının açık dersi hiçbir koşulda kapanmaz; bu yüzden şablondaki
     * `isCompleted` değerleri üretim için `false`'a çevrildiğinde de geriye dönük kayıp olmaz.
     *
     * Yalnızca 1-6 için çalışır: 7-8'de kilit `raceBusyLevel` ile yönetiliyor, `isCompleted`
     * oradaki anlamı taşımıyor.
     */
    private fun withDerivedUnlocks(partId: Int, items: List<LessonItem>): MutableList<LessonItem> {
        if (partId !in 1..6) return items.toMutableList()
        var previousFinished = true // ilk oynanabilir ders her zaman açıktır
        return items.map { item ->
            if (item.type == LessonItem.TYPE_HEADER) return@map item
            val unlocked = item.isCompleted || previousFinished
            previousFinished = item.stepIsFinish
            if (unlocked && !item.isCompleted) item.copy(isCompleted = true) else item
        }.toMutableList()
    }

    /**
     * Şablondaki [position]'daki dersin kalıcı kimliği; konum listenin dışındaysa null.
     *
     * Konuma bağlı bir değeri kalıcı bir anahtara çevirmek isteyen herkesin geçmesi gereken
     * tek kapı. Araya ders eklendiğinde konum kayar, [LessonItem.stableId] kaymaz.
     */
    fun stableIdAt(partId: Int, position: Int): String? =
        createLessonItems(partId).getOrNull(position)?.stableId

    private fun templateFirstChestLessonIndexOrNull(partId: Int): Int? {
        val idx = createLessonItems(partId).indexOfFirst { it.type == LessonItem.TYPE_CHEST }
        return idx.takeIf { it >= 0 }
    }

    /**
     * Kullanıcının Firestore `lessonProgress/{partId}` listesindeki ilk [LessonItem.TYPE_CHEST] satırının 0-tabanlı indeksi.
     * [LessonLeaderboardRepository.submitBestIfNeeded] bu indeksle aynı `lessonIndex`'i kullanır; şablon listesi buluttan
     * farklıysa burada çözülmek zorunda.
     */
    fun resolveFirstChestLessonIndexForUser(uid: String, partId: Int, onResult: (Int?) -> Unit) {
        if (uid.isBlank()) {
            onResult(templateFirstChestLessonIndexOrNull(partId))
            return
        }
        readLessonItemsFromFirestore(uid, partId) { cloudItems, error ->
            val templateChest = templateFirstChestLessonIndexOrNull(partId)
            if (error != null) {
                Log.e(LOG_TAG, "resolveFirstChestLessonIndexForUser load failed partId=$partId", error)
                onResult(templateChest)
                return@readLessonItemsFromFirestore
            }
            val source = if (cloudItems == null) "template(empty_cloud)" else "cloud_items"
            val items = cloudItems ?: createLessonItems(partId)
            var idx = items.indexOfFirst { it.type == LessonItem.TYPE_CHEST }
            val usedFallback = idx < 0
            if (usedFallback) {
                idx = templateChest ?: -1
            }
            Log.d(
                LOG_TAG,
                "resolveFirstChest uid=${uid.take(8)} part=$partId source=$source " +
                    "itemCount=${items.size} templateChestIdx=$templateChest resolvedChestIdx=${idx.takeIf { it >= 0 }} " +
                    "fallback=$usedFallback",
            )
            onResult(idx.takeIf { it >= 0 })
        }
    }

    /**
     * Global state'i değiştirmeden (globalPartId/_lessonItems), belirli part/index için kullanıcıya ait lesson item'ı döndürür.
     * Kaynak olarak Firestore kullanılır (giriş yoksa default liste).
     */
    fun getLessonItemForPart(
        context: Context,
        partId: Int,
        index: Int,
        onResult: (LessonItem?) -> Unit,
    ) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid == null) {
            onResult(createLessonItems(partId).getOrNull(index))
            return
        }

        readLessonItemsFromFirestore(uid, partId) { items, error ->
            if (error != null) {
                Log.e(LOG_TAG, "getLessonItemForPart cloud load failed", error)
            }
            onResult((items ?: createLessonItems(partId)).getOrNull(index))
        }
    }

    /**
     * Kullanıcının tüm part'lerindeki (1..8) TYPE_CHEST + stepIsFinish=true item'ları döndürür.
     * Global state'i (_lessonItems/globalPartId) değiştirmez.
     */
    fun getFinishedChestItemsAcrossParts(
        context: Context,
        onResult: (List<ChestLessonRef>) -> Unit,
    ) {
        val partIds = 1..8
        val out = mutableListOf<ChestLessonRef>()

        fun collectAt(offset: Int) {
            if (offset >= partIds.count()) {
                onResult(out)
                return
            }
            val partId = partIds.elementAt(offset)
            getLessonItemsForPart(context, partId) { items ->
                items.forEachIndexed { idx, item ->
                    if (item.type == LessonItem.TYPE_CHEST && item.stepIsFinish) {
                        out.add(
                            ChestLessonRef(
                                partId = partId,
                                index = idx,
                                item = item,
                            ),
                        )
                    }
                }
                collectAt(offset + 1)
            }
        }

        collectAt(0)
    }

    /** Part lesson listesi (Firestore veya yerel şablon); günlük soru havuzu vb. için. */
    fun loadLessonItemsForPart(
        context: Context,
        partId: Int,
        onResult: (List<LessonItem>) -> Unit,
    ) {
        getLessonItemsForPart(context, partId, onResult)
    }

    private fun getLessonItemsForPart(
        context: Context,
        partId: Int,
        onResult: (List<LessonItem>) -> Unit,
    ) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid == null) {
            onResult(createLessonItems(partId))
            return
        }
        readLessonItemsFromFirestore(uid, partId) { items, error ->
            if (error != null) {
                Log.e(LOG_TAG, "getLessonItemsForPart cloud load failed", error)
            }
            onResult(items ?: createLessonItems(partId))
        }
    }

    private fun itemsCollectionRef(uid: String, partId: Int) =
        firestore.collection("users").document(uid)
            .collection(FIRESTORE_LESSON_PROGRESS).document(partId.toString())
            .collection(FIRESTORE_LESSON_ITEMS)

    /** Bir [LessonItem]'ın yalnızca mutasyona uğrayan (ilerleme) alanları — title/type/stepCount gibi statik alanlar hariç. */
    /** null değerli alanlar hiç yazılmaz (ör. chest olmayan item'larda cupPoint1/record hep null kalır) — doküman boyutu israf edilmez. */
    private fun progressFieldsOf(item: LessonItem): Map<String, Any?> = mapOf(
        "stepIsFinish" to item.stepIsFinish,
        "currentStep" to item.currentStep,
        "stepCompletionStatus" to item.stepCompletionStatus,
        "isCompleted" to item.isCompleted,
        "finalGoldVisualUnlocked" to item.finalGoldVisualUnlocked,
        "tutorialIsFinish" to item.tutorialIsFinish,
        "tutorialNumber" to item.tutorialNumber,
        "raceBusyLevel" to item.raceBusyLevel,
        "record" to item.record,
        "leaderboardSeasonId" to item.leaderboardSeasonId,
        "leaderboardSeasonBest" to item.leaderboardSeasonBest,
        "stepCupIcon" to item.stepCupIcon,
        "cupDifficultyLevel" to item.cupDifficultyLevel,
        "cupWinDelta" to item.cupWinDelta,
        "cupLossDelta" to item.cupLossDelta,
        "worstCupTime" to item.worstCupTime,
        "cupPoint1" to item.cupPoint1,
        "cupPoint2" to item.cupPoint2,
        "progressBarLevel" to item.progressBarLevel,
    ).filterValues { it != null }

    /** [template] üzerine Firestore'dan gelen progress alanlarını uygular; alan yoksa template değeri korunur. */
    private fun applyProgressFields(template: LessonItem, data: Map<String, Any?>): LessonItem {
        if (data.isEmpty()) return template
        fun int(key: String) = (data[key] as? Number)?.toInt()
        fun bool(key: String, default: Boolean) = data[key] as? Boolean ?: default
        return template.copy(
            stepIsFinish = bool("stepIsFinish", template.stepIsFinish),
            currentStep = int("currentStep") ?: template.currentStep,
            stepCompletionStatus = (data["stepCompletionStatus"] as? List<*>)
                ?.map { it as? Boolean ?: false }
                ?: template.stepCompletionStatus,
            isCompleted = bool("isCompleted", template.isCompleted),
            finalGoldVisualUnlocked = bool("finalGoldVisualUnlocked", template.finalGoldVisualUnlocked),
            tutorialIsFinish = bool("tutorialIsFinish", template.tutorialIsFinish),
            tutorialNumber = int("tutorialNumber") ?: template.tutorialNumber,
            raceBusyLevel = int("raceBusyLevel") ?: template.raceBusyLevel,
            record = int("record") ?: template.record,
            leaderboardSeasonId = int("leaderboardSeasonId") ?: template.leaderboardSeasonId,
            leaderboardSeasonBest = int("leaderboardSeasonBest") ?: template.leaderboardSeasonBest,
            stepCupIcon = int("stepCupIcon") ?: template.stepCupIcon,
            cupDifficultyLevel = int("cupDifficultyLevel") ?: template.cupDifficultyLevel,
            cupWinDelta = int("cupWinDelta") ?: template.cupWinDelta,
            cupLossDelta = int("cupLossDelta") ?: template.cupLossDelta,
            worstCupTime = int("worstCupTime") ?: template.worstCupTime,
            cupPoint1 = int("cupPoint1") ?: template.cupPoint1,
            cupPoint2 = int("cupPoint2") ?: template.cupPoint2,
            progressBarLevel = int("progressBarLevel") ?: template.progressBarLevel,
        ).let(::normalizeReducedSteps)
            // startStepNumber saklanmıyor: azaltılmış adım düzeltmesinden SONRAKİ currentStep'ten türetilir.
            .withStartStepResumed(template.startStepNumber)
    }

    /**
     * Adım sayısı sonradan AZALTILAN derslerde (ör. p1_i03: 2 → 1) buluttaki eski ilerlemeyi yeni
     * şablona uydurur.
     *
     * Neden gerekli: `stepCount` saklanmıyor, `currentStep` ve `stepCompletionStatus` saklanıyor.
     * Eski 1. adımı bitirmiş kullanıcıda `currentStep = 2` > `stepCount = 1` kalır; ders sonu
     * "bitti" koşulu (`stepCount == currentStep`) bir daha hiç tutmaz ve sonraki ders açılmaz.
     * Yeni adım sayısı kadarını zaten geçmiş kullanıcı dersi bitirmiş sayılır; sonraki dersin
     * kilidi [withDerivedUnlocks] ile açılır. Hiç adım bitirmemiş olanda yalnızca fazla liste
     * elemanları atılır.
     */
    private fun normalizeReducedSteps(item: LessonItem): LessonItem {
        if (item.type != LessonItem.TYPE_LESSON) return item
        val extraStatus = item.stepCompletionStatus.size > item.stepCount
        if (item.currentStep <= item.stepCount && !extraStatus) return item
        val finished = item.stepIsFinish ||
            item.currentStep > item.stepCount ||
            item.stepCompletionStatus.take(item.stepCount).all { it }
        return item.copy(
            stepIsFinish = finished,
            currentStep = item.currentStep.coerceAtMost(item.stepCount),
            stepCompletionStatus = if (finished) {
                List(item.stepCount) { true }
            } else {
                item.stepCompletionStatus.take(item.stepCount)
            },
        )
    }

    /**
     * [partId] altındaki `items/` alt koleksiyonunu okuyup local template ([createLessonItems]) ile birleştirir.
     * Koleksiyon boşsa (kullanıcı bu part'ı hiç oynamamış) items=null, error=null döner.
     */
    private fun readLessonItemsFromFirestore(
        uid: String,
        partId: Int,
        onResult: (items: List<LessonItem>?, error: Exception?) -> Unit,
    ) {
        itemsCollectionRef(uid, partId).get()
            .addOnSuccessListener { snapshot ->
                if (snapshot.isEmpty) {
                    onResult(null, null)
                    return@addOnSuccessListener
                }
                try {
                    val template = createLessonItems(partId)

                    // Yeni biçim: doküman kimliği = LessonItem.stableId
                    val byStableId = snapshot.documents.associate { it.id to it.data }
                    // Eski biçim: doküman kimliği = liste sırası ("0", "1", "2"…)
                    val byLegacyIndex = snapshot.documents.mapNotNull { d ->
                        d.id.toIntOrNull()?.let { it to d.data }
                    }.toMap()

                    val legacyPositions = LessonInsertions.legacyPositions(template)
                    val parsed = template.map { item ->
                        val data = byStableId[item.stableId]
                            ?: legacyPositions[item.stableId]?.let { byLegacyIndex[it] }
                            ?: return@map item
                        applyProgressFields(item, data)
                    }
                    // Araya sonradan giren dersin buluta henüz hiç yazılmadığı hesap: bir kerelik uyarlama.
                    val insertion = LessonInsertions.adaptExistingProgress(partId, parsed, byStableId.keys)
                    val merged = insertion?.items ?: parsed
                    onResult(merged, null)

                    // Eski anahtarlı doküman görüldüyse bir kereliğine taşı. Okuma sonucu zaten
                    // döndürüldüğü için göç kullanıcıyı bekletmez; başarısız olursa bir sonraki
                    // okumada yeniden denenir (idempotent).
                    if (byLegacyIndex.isNotEmpty()) {
                        migrateLegacyItemKeys(uid, partId, merged, byLegacyIndex.keys)
                    }
                    // Uyarlama kalıcı yazılıyor: yeni dersin dokümanı oluşunca bir daha çalışmaz. Yalnızca
                    // kendi hesabında (öğretmen öğrencininkini de okuyor) ve sunucu cevabında: önbellekten
                    // gelen eksik bir listeye bakıp buluttaki ilerlemenin üstüne yazılmasın.
                    if (insertion != null && !snapshot.metadata.isFromCache &&
                        FirebaseAuth.getInstance().currentUser?.uid == uid
                    ) {
                        writeAllItemsToFirestore(uid, partId, insertion.changed) { e ->
                            if (e != null) Log.w(LOG_TAG, "Araya giren ders uyarlaması yazılamadı part=$partId", e)
                        }
                    }
                } catch (e: Exception) {
                    onResult(null, e)
                }
            }
            .addOnFailureListener { e -> onResult(null, e) }
    }

    /**
     * Liste sırasıyla anahtarlanmış eski dokümanları [LessonItem.stableId] anahtarına taşır.
     *
     * Neden gerekli: kimlik eskiden liste sırasıydı. Müfredatın ortasına yeni bir ders eklendiğinde
     * sonraki tüm item'lar kayıyor ve her kullanıcının ilerlemesi sessizce BİR ÖNCEKİ derse
     * bağlanıyordu. Göç ancak şablon sırası hâlâ verinin yazıldığı zamanki sırayla aynıyken doğru
     * yapılabilir — bu yüzden müfredata ilk ders eklenmeden ÖNCE çalışması şart.
     *
     * Yalnızca gerçekten eski anahtarlı veri bulunan item'lar yazılır; boş şablon item'ları için
     * gereksiz doküman oluşturulmaz. Taşıma bittikten sonra eski dokümanlar silinir, böylece
     * ileride araya ders eklendiğinde eski bir doküman yanlış item'la eşleşemez.
     */
    private fun migrateLegacyItemKeys(
        uid: String,
        partId: Int,
        merged: List<LessonItem>,
        legacyIndexes: Set<Int>,
    ) {
        val col = itemsCollectionRef(uid, partId)
        val batch = firestore.batch()
        val legacyPositions = LessonInsertions.legacyPositions(merged)
        merged.forEach { item ->
            if (legacyPositions[item.stableId] in legacyIndexes) {
                batch.set(col.document(item.stableId), progressFieldsOf(item))
            }
        }
        legacyIndexes.forEach { batch.delete(col.document(it.toString())) }
        batch.commit()
            .addOnSuccessListener {
                Log.d(LOG_TAG, "Eski anahtarlar taşındı part=$partId adet=${legacyIndexes.size}")
            }
            .addOnFailureListener { e ->
                // Yutulmaz: bir sonraki okumada yeniden denenir, ama sessiz kalmamalı.
                Log.w(LOG_TAG, "Anahtar göçü başarısız part=$partId", e)
                AnalyticsLogger.recordNonFatal("GlobalLessonData.migrateLegacyItemKeys part=$partId", e)
            }
    }

    /** [items] listesindeki her item'ın progress alanlarını `items/{stableId}` dokümanına toplu (batch) yazar. */
    private fun writeAllItemsToFirestore(
        uid: String,
        partId: Int,
        items: List<LessonItem>,
        onComplete: ((Exception?) -> Unit)? = null,
    ) {
        val col = itemsCollectionRef(uid, partId)
        val batch = firestore.batch()
        items.forEach { item ->
            batch.set(col.document(item.stableId), progressFieldsOf(item))
        }
        batch.commit()
            .addOnSuccessListener { onComplete?.invoke(null) }
            .addOnFailureListener { e -> onComplete?.invoke(e) }
    }

    /** Tek bir item'ın progress alanlarını `items/{stableId}` dokümanına yazar — tüm part'ı yeniden yazmaz. */
    private fun writeSingleItemToFirestore(
        uid: String,
        partId: Int,
        item: LessonItem,
        onComplete: ((Exception?) -> Unit)? = null,
    ) {
        itemsCollectionRef(uid, partId).document(item.stableId)
            .set(progressFieldsOf(item))
            .addOnSuccessListener { onComplete?.invoke(null) }
            .addOnFailureListener { e -> onComplete?.invoke(e) }
    }


    fun createLessonItems(partId : Int): List<LessonItem> {
        val items = when(partId) {
            1 -> listOf(
                LessonItem(
                    stableId = "p1_i00_sayilari_abakuste_tanima",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p1_i00_sayilari_abakuste_tanima_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_blue
                ),
                LessonItem(
                    stableId = "p1_i01_sayilari_abakuste_tanima",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i01_sayilari_abakuste_tanima_title),
                    offset = -30,
                    isCompleted = true,
                    stepCount = 2,
                    currentStep = 1,
                    finishStepNumber = 2,
                    tutorialNumber = 1,
                    startStepNumber = 1,
                    lessonHint = str(R.string.lesson_p1_i01_sayilari_abakuste_tanima_hint)
                ),
                LessonItem(
                    stableId = "p1_i02_2_basamakli_sayilar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i02_2_basamakli_sayilar_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 2,
                    currentStep = 1,
                    finishStepNumber = 1001,
                    tutorialNumber = 100,
                    startStepNumber = 1000,
                    lessonHint = str(R.string.lesson_p1_i02_2_basamakli_sayilar_hint)
                ),
                LessonItem(
                    stableId = "p1_i03_3_4_5_basamakli_sayilar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i03_3_4_5_basamakli_sayilar_title),
                    offset = 30,
                    isCompleted = false,
                    // Tek adım: GA4'te derse giren 69 kişiden 55'i bitirdi; kalan yalnız 6, ~8 kişi
                    // kalmadan yarıda bıraktı. Ders öğreticiyle ~8 dk sürüyordu ve 2. adım aynı soru
                    // türünün tekrarıydı. Eski 2 adımlı ilerleme [normalizeReducedSteps]'te çevriliyor.
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 1003,
                    tutorialNumber = 101,
                    startStepNumber = 1003,
                    lessonHint = str(R.string.lesson_p1_i03_3_4_5_basamakli_sayilar_hint)
                ),
                LessonItem(
                    stableId = "p1_i04_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p1_i04_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p1_i04_unite_maratonu_unit),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    abacusGuideNumber = 6,
                    finishStepNumber = 1005, //1005 yapılacak
                    startStepNumber = 1005,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p1_i04_unite_maratonu_hint),
                    cupPoint1 = 1600,
                    cupPoint2 = 1300,
                    worstCupTime = 150 //1 yıldız alması için min kaç saniyede bitirmeli.
                ),
                LessonItem(
                    stableId = "p1_i05_kuralsiz_toplama",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p1_i05_kuralsiz_toplama_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_red

                ),
                LessonItem(
                    stableId = "p1_i06_kuralsiz_toplama_1_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i06_kuralsiz_toplama_1_basamakli_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 2,
                    currentStep = 1,
                    tutorialNumber = 2,
                    startStepNumber = 4,
                    finishStepNumber = 5,
                    lessonHint = str(R.string.lesson_p1_i06_kuralsiz_toplama_1_basamakli_hint),
                    abacusGuideNumber = 1
                ),LessonItem(
                    stableId = "p1_i07_kuralsiz_toplama_2_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i07_kuralsiz_toplama_2_basamakli_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    tutorialNumber = 102,
                    startStepNumber = 1007,
                    finishStepNumber = 1007,
                    lessonHint = str(R.string.lesson_p1_i07_kuralsiz_toplama_2_basamakli_hint),
                ),LessonItem(
                    stableId = "p1_i08_kuralsiz_toplama_3_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i08_kuralsiz_toplama_3_basamakli_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 2,
                    currentStep = 1,
                    tutorialNumber = 103,
                    startStepNumber = 1010,
                    finishStepNumber = 1011,
                    lessonHint = str(R.string.lesson_p1_i08_kuralsiz_toplama_3_basamakli_hint),
                ),LessonItem(
                    stableId = "p1_i09_kuralsiz_toplama_4_5_basamak",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i09_kuralsiz_toplama_4_5_basamak_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 2,
                    currentStep = 1,
                    tutorialIsFinish = true,
                    startStepNumber = 1013,
                    finishStepNumber = 1014,
                    lessonHint = str(R.string.lesson_p1_i09_kuralsiz_toplama_4_5_basamak_hint),
                ),
                LessonItem(
                    stableId = "p1_i10_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p1_i10_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p1_i10_unite_maratonu_unit),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 7, //7 yapılacak
                    startStepNumber = 7,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p1_i10_unite_maratonu_hint),
                    cupPoint1 = 1300,
                    cupPoint2 = 1000,
                    worstCupTime = 150

                ),
                LessonItem(
                    stableId = "p1_i11_5_lik_toplama",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p1_i11_5_lik_toplama_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_pink

                ),
                LessonItem(
                    stableId = "p1_i12_5_lik_toplama_kurallar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i12_5_lik_toplama_kurallar_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    tutorialNumber = 3,
                    startStepNumber = 8,
                    finishStepNumber = 10,
                    lessonHint = str(R.string.lesson_p1_i12_5_lik_toplama_kurallar_hint),
                    abacusGuideNumber = 2
                ),
                LessonItem(
                    stableId = "p1_i13_5_lik_toplama_kuralsiz_topla",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i13_5_lik_toplama_kuralsiz_topla_title),
                    offset = -60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 12,
                    finishStepNumber = 14,
                    tutorialNumber = 4,
                    lessonHint = str(R.string.lesson_p1_i13_5_lik_toplama_kuralsiz_topla_hint),

                    ),
                // i13 ile i14 arasına sonradan eklendi (04.12.2026): GA4'te i14 en zayıf dersti, çocuklar o
                // seviyeye hazır gelmiyordu. Kimlikteki "i13b" yalnızca ad; kalıcı, sonradan değişmez.
                // Mevcut kullanıcılar: [LessonInsertions].
                LessonItem(
                    stableId = LessonInsertions.FIVE_PRACTICE,
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i13b_5_lik_pekistirme_title),
                    offset = -45,
                    isCompleted = false,
                    stepCount = 2,
                    currentStep = 1,
                    startStepNumber = 1200,
                    finishStepNumber = 1201,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p1_i13b_5_lik_pekistirme_hint),
                ),
                LessonItem(
                    stableId = "p1_i14_5_lik_toplama_3_4_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i14_5_lik_toplama_3_4_basamakli_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 16,
                    finishStepNumber = 18,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p1_i14_5_lik_toplama_3_4_basamakli_hint),
                ),
                LessonItem(
                    stableId = "p1_i15_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p1_i15_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p1_i15_unite_maratonu_unit),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    tutorialIsFinish = true,
                    startStepNumber = 19, //19 yapılacak
                    finishStepNumber = 19,
                    cupPoint1 = 1400,
                    cupPoint2 = 1200,
                    worstCupTime = 180,
                    lessonHint = str(R.string.lesson_p1_i15_unite_maratonu_hint),
                    ),
                LessonItem(
                    stableId = "p1_i16_10_luk_toplama_1_2_3_4_5",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p1_i16_10_luk_toplama_1_2_3_4_5_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_blue

                ),
                LessonItem(
                    stableId = "p1_i17_10_luk_toplama_kurallar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i17_10_luk_toplama_kurallar_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 20,
                    finishStepNumber = 22,
                    tutorialNumber = 5,
                    lessonHint = str(R.string.lesson_p1_i17_10_luk_toplama_kurallar_hint),
                    abacusGuideNumber = 3

                ),
                LessonItem(
                    stableId = "p1_i18_10_luk_toplama_elde_mantigi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i18_10_luk_toplama_elde_mantigi_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 24,
                    finishStepNumber = 26,
                    tutorialNumber = 6,
                    lessonHint = str(R.string.lesson_p1_i18_10_luk_toplama_elde_mantigi_hint)

                ),
                // i18 ile i19 arasına sonradan eklendi (04.12.2026): i19 doğrudan 3 sütunun üçünde 10'luk ve
                // zincir eldeyle başlıyordu. Kimlikteki "i18b" yalnızca ad; kalıcı, sonradan değişmez.
                // Mevcut kullanıcılar: [LessonInsertions].
                LessonItem(
                    stableId = LessonInsertions.TEN_PRACTICE,
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i18b_10_luk_pekistirme_title),
                    offset = -45,
                    isCompleted = false,
                    stepCount = 2,
                    currentStep = 1,
                    startStepNumber = 1202,
                    finishStepNumber = 1203,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p1_i18b_10_luk_pekistirme_hint),
                ),
                LessonItem(
                    stableId = "p1_i19_10_luk_toplama_3_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i19_10_luk_toplama_3_basamakli_title),
                    offset = -60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 28,
                    finishStepNumber = 30,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p1_i19_10_luk_toplama_3_basamakli_hint)
                ),LessonItem(
                    stableId = "p1_i20_10_luk_toplama_3_4_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i20_10_luk_toplama_3_4_basamakli_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 32,
                    finishStepNumber = 34,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p1_i20_10_luk_toplama_3_4_basamakli_hint)

                ),LessonItem(
                    stableId = "p1_i21_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p1_i21_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p1_i21_unite_maratonu_unit),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    tutorialIsFinish = true,
                    startStepNumber = 36,
                    finishStepNumber = 36,
                    lessonHint = str(R.string.lesson_p1_i21_unite_maratonu_hint),
                    cupPoint1 = 1350,
                    cupPoint2 = 1150,
                    worstCupTime = 180,

                ),
                LessonItem(
                    stableId = "p1_i22_10_luk_toplama_6_7_8_9",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p1_i22_10_luk_toplama_6_7_8_9_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_orange

                ),
                LessonItem(
                    stableId = "p1_i23_10_luk_toplama_kurallar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i23_10_luk_toplama_kurallar_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 37,
                    finishStepNumber = 38,
                    tutorialNumber = 7,
                    lessonHint = str(R.string.lesson_p1_i23_10_luk_toplama_kurallar_hint)

                ),
                LessonItem(
                    stableId = "p1_i24_10_luk_toplama_elde_mantigi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i24_10_luk_toplama_elde_mantigi_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 41,
                    finishStepNumber = 43,
                    tutorialNumber = 105,
                    lessonHint = str(R.string.lesson_p1_i24_10_luk_toplama_elde_mantigi_hint)
                ),
                LessonItem(
                    stableId = "p1_i25_10_luk_toplama_3_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i25_10_luk_toplama_3_basamakli_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 44,
                    finishStepNumber = 46,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p1_i25_10_luk_toplama_3_basamakli_hint)

                ),
                LessonItem(
                    stableId = "p1_i26_10_luk_toplama_3_4_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i26_10_luk_toplama_3_4_basamakli_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 48,
                    finishStepNumber = 50,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p1_i26_10_luk_toplama_3_4_basamakli_hint)
                ),
                LessonItem(
                    stableId = "p1_i27_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p1_i27_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p1_i27_unite_maratonu_unit),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    tutorialIsFinish = true,
                    startStepNumber = 52,
                    finishStepNumber = 52,
                    cupPoint1 = 1350,
                    cupPoint2 = 1150,
                    worstCupTime = 180,

                ),
                LessonItem(
                    stableId = "p1_i28_boncuk_kurali",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p1_i28_boncuk_kurali_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_red
                ),
                LessonItem(
                    stableId = "p1_i29_boncuk_kurali_kurallar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i29_boncuk_kurali_kurallar_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 4,
                    currentStep = 1,
                    startStepNumber = 53,
                    finishStepNumber = 56,
                    tutorialNumber = 8,
                    lessonHint = str(R.string.lesson_p1_i29_boncuk_kurali_kurallar_hint)

                ),
                LessonItem(
                    stableId = "p1_i30_boncuk_kurali_onluk_kural_fa",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i30_boncuk_kurali_onluk_kural_fa_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 57,
                    finishStepNumber = 59,
                    tutorialNumber = 9,
                    lessonHint = str(R.string.lesson_p1_i30_boncuk_kurali_onluk_kural_fa_hint)

                ),
                LessonItem(
                    stableId = "p1_i31_boncuk_kurali_3_4_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p1_i31_boncuk_kurali_3_4_basamakli_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 61,
                    finishStepNumber = 63,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p1_i31_boncuk_kurali_3_4_basamakli_hint)

                ),
                LessonItem(
                    stableId = "p1_i32_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p1_i32_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p1_i32_unite_maratonu_unit),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    tutorialIsFinish = true,
                    startStepNumber = 65, //65 ile değiştirilecek
                    finishStepNumber = 65,
                    cupPoint1 = 1350,
                    cupPoint2 = 1000,
                    worstCupTime = 180,
                )

            )
            2 -> listOf(
                LessonItem(
                    stableId = "p2_i00_kuralsiz_cikarma",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p2_i00_kuralsiz_cikarma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_blue
                ),

                LessonItem(
                    stableId = "p2_i01_kuralsiz_cikarma_temeli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p2_i01_kuralsiz_cikarma_temeli_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 66,
                    finishStepNumber = 68,
                    tutorialNumber = 10,
                    lessonHint = str(R.string.lesson_p2_i01_kuralsiz_cikarma_temeli_hint)

                ),
                LessonItem(
                    stableId = "p2_i02_kuralsiz_cikarma_3_4_5_basam",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p2_i02_kuralsiz_cikarma_3_4_5_basam_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 4,
                    currentStep = 1,
                    tutorialIsFinish = true,
                    startStepNumber = 70,
                    finishStepNumber = 73,
                    lessonHint = str(R.string.lesson_p2_i02_kuralsiz_cikarma_3_4_5_basam_hint)
                ),
                LessonItem(
                    stableId = "p2_i03_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p2_i03_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p2_i03_unite_maratonu_unit),
                    offset = 60,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 74,
                    startStepNumber = 74,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p2_i03_unite_maratonu_hint),
                    cupPoint1 = 1400,
                    cupPoint2 = 1200,
                    worstCupTime = 180

                ),
                LessonItem(
                    stableId = "p2_i04_5_lik_cikarma",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p2_i04_5_lik_cikarma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_green
                ),
                LessonItem(
                    stableId = "p2_i05_5_lik_cikarma_kurallar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p2_i05_5_lik_cikarma_kurallar_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    tutorialNumber = 11,
                    startStepNumber = 75,
                    finishStepNumber = 77,
                    lessonHint = str(R.string.lesson_p2_i05_5_lik_cikarma_kurallar_hint)
                ),
                LessonItem(
                    stableId = "p2_i06_5_lik_cikarma_3_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p2_i06_5_lik_cikarma_3_basamakli_title),
                    offset = 60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    tutorialIsFinish = true,
                    startStepNumber = 79,
                    finishStepNumber = 81,
                    lessonHint = str(R.string.lesson_p2_i06_5_lik_cikarma_3_basamakli_hint)
                ),
                LessonItem(
                    stableId = "p2_i07_5_lik_cikarma_kuralli_kurals",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p2_i07_5_lik_cikarma_kuralli_kurals_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 83,
                    tutorialNumber = 1100,
                    finishStepNumber = 85,
                    lessonHint = str(R.string.lesson_p2_i07_5_lik_cikarma_kuralli_kurals_hint)
                ),
                LessonItem(
                    stableId = "p2_i08_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p2_i08_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p2_i08_unite_maratonu_unit),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 87,
                    startStepNumber = 87,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p2_i08_unite_maratonu_hint),
                    cupPoint1 = 1350,
                    cupPoint2 = 1050,
                    worstCupTime = 180
                ),
                LessonItem(
                    stableId = "p2_i09_10_luk_cikarma",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p2_i09_10_luk_cikarma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_blue
                ),
                LessonItem(
                    stableId = "p2_i10_10_luk_cikarma_kurallar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p2_i10_10_luk_cikarma_kurallar_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    tutorialNumber = 12,
                    startStepNumber = 88,
                    finishStepNumber = 90,
                    lessonHint = str(R.string.lesson_p2_i10_10_luk_cikarma_kurallar_hint)
                ),
                LessonItem(
                    stableId = "p2_i11_10_luk_cikarma_2_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p2_i11_10_luk_cikarma_2_basamakli_title),
                    offset = -60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    tutorialNumber = 13,
                    startStepNumber = 92,
                    finishStepNumber = 94,
                    lessonHint = str(R.string.lesson_p2_i11_10_luk_cikarma_2_basamakli_hint)
                ),
                LessonItem(
                    stableId = "p2_i12_10_luk_cikarma_komsu_mantigi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p2_i12_10_luk_cikarma_komsu_mantigi_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    tutorialNumber = 14,
                    startStepNumber = 96,
                    finishStepNumber = 98,
                    lessonHint = str(R.string.lesson_p2_i12_10_luk_cikarma_komsu_mantigi_hint)
                ),
                LessonItem(
                    stableId = "p2_i13_10_luk_cikarma_ileri_seviye",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p2_i13_10_luk_cikarma_ileri_seviye_title),
                    offset = -60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    tutorialNumber = 15,
                    startStepNumber = 100,
                    finishStepNumber = 102,
                    lessonHint = str(R.string.lesson_p2_i13_10_luk_cikarma_ileri_seviye_hint)
                ),
                LessonItem(
                    stableId = "p2_i14_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p2_i14_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p2_i14_unite_maratonu_unit),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 104,
                    startStepNumber = 104,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p2_i14_unite_maratonu_hint),
                    cupPoint1 = 1500,
                    cupPoint2 = 1300,
                    worstCupTime = 180
                ),
                LessonItem(
                    stableId = "p2_i15_boncuk_cikarma",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p2_i15_boncuk_cikarma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_yellow
                ),
                LessonItem(
                    stableId = "p2_i16_boncuk_cikarma_kurallar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p2_i16_boncuk_cikarma_kurallar_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    tutorialNumber = 16,
                    startStepNumber = 105,
                    finishStepNumber = 107,
                    lessonHint = str(R.string.lesson_p2_i16_boncuk_cikarma_kurallar_hint)
                ),
                LessonItem(
                    stableId = "p2_i17_boncuk_cikarma_3_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p2_i17_boncuk_cikarma_3_basamakli_title),
                    offset = 60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    tutorialNumber = 17,
                    startStepNumber = 109,
                    finishStepNumber = 111,
                    lessonHint = str(R.string.lesson_p2_i17_boncuk_cikarma_3_basamakli_hint)
                ),
                LessonItem(
                    stableId = "p2_i18_boncuk_cikarma_ileri_seviye",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p2_i18_boncuk_cikarma_ileri_seviye_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    tutorialIsFinish = true,
                    startStepNumber = 113,
                    finishStepNumber = 115,
                    lessonHint = str(R.string.lesson_p2_i18_boncuk_cikarma_ileri_seviye_hint)
                ),
                LessonItem(
                    stableId = "p2_i19_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p2_i19_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p2_i19_unite_maratonu_unit),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 117, //117 ile değişecek
                    startStepNumber = 117,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p2_i19_unite_maratonu_hint),
                    cupPoint1 = 1300,
                    cupPoint2 = 1000,
                    worstCupTime = 180
                )

            )
            3 -> listOf(
                LessonItem(
                    stableId = "p3_i00_2_ye_1_carpma",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p3_i00_2_ye_1_carpma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_blue
                ),

                LessonItem(
                    stableId = "p3_i01_2_ye_1_carpma_kuralsiz",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p3_i01_2_ye_1_carpma_kuralsiz_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 118,
                    finishStepNumber = 120,
                    tutorialNumber = 18,
                    abacusGuideNumber = 4,
                    lessonHint = str(R.string.lesson_p3_i01_2_ye_1_carpma_kuralsiz_hint)
                ),
                LessonItem(
                    stableId = "p3_i02_2_ye_1_carpma_kuralli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p3_i02_2_ye_1_carpma_kuralli_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 122,
                    finishStepNumber = 124,
                    tutorialNumber = 19,
                    lessonHint = str(R.string.lesson_p3_i02_2_ye_1_carpma_kuralli_hint)
                ),
                LessonItem(
                    stableId = "p3_i03_2_ye_1_carpma_genel",
                    //Bu 2 adım ve 8 soru olsun. Genel çarpmayı kullanalım.
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p3_i03_2_ye_1_carpma_genel_title),
                    offset = -60,
                    isCompleted = false,
                    stepCount = 2,
                    currentStep = 1,
                    startStepNumber = 126,
                    finishStepNumber = 127,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p3_i03_2_ye_1_carpma_genel_hint)
                ),
                LessonItem(
                    stableId = "p3_i04_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p3_i04_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p3_i04_unite_maratonu_unit),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 130,
                    startStepNumber = 130,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p3_i04_unite_maratonu_hint),
                    cupPoint1 = 1300,
                    cupPoint2 = 1000,
                    worstCupTime = 90
                ),
                LessonItem(
                    stableId = "p3_i05_2_ye_2_carpma",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p3_i05_2_ye_2_carpma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_blue
                ),
                LessonItem(
                    stableId = "p3_i06_2_ye_2_carpma_temel",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p3_i06_2_ye_2_carpma_temel_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 131,
                    finishStepNumber = 133,
                    tutorialNumber = 20,
                    lessonHint = str(R.string.lesson_p3_i06_2_ye_2_carpma_temel_hint)
                ),
                LessonItem(
                    stableId = "p3_i07_2_ye_2_carpma_genel",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p3_i07_2_ye_2_carpma_genel_title),
                    offset = 60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 135,
                    finishStepNumber = 137,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p3_i07_2_ye_2_carpma_genel_hint)
                ),
                LessonItem(
                    stableId = "p3_i08_2_ye_2_carpma_genel",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p3_i08_2_ye_2_carpma_genel_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 135,
                    finishStepNumber = 137,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p3_i08_2_ye_2_carpma_genel_hint)
                ),
                LessonItem(
                    stableId = "p3_i09_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p3_i09_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p3_i09_unite_maratonu_unit),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 139,
                    startStepNumber = 139,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p3_i09_unite_maratonu_hint),
                    cupPoint1 = 1250,
                    cupPoint2 = 800,
                    worstCupTime = 160
                ),
                LessonItem(
                    stableId = "p3_i10_3_e_1_carpma",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p3_i10_3_e_1_carpma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_orange
                ),
                LessonItem(
                    stableId = "p3_i11_3_e_1_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p3_i11_3_e_1_carpma_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 140,
                    finishStepNumber = 142,
                    tutorialNumber = 21,
                    lessonHint = str(R.string.lesson_p3_i11_3_e_1_carpma_hint)
                ),
                LessonItem(
                    stableId = "p3_i12_3_e_1_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p3_i12_3_e_1_carpma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 2,
                    currentStep = 1,
                    startStepNumber = 140,
                    finishStepNumber = 141,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p3_i12_3_e_1_carpma_hint)
                ),
                LessonItem(
                    stableId = "p3_i13_3_e_1_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p3_i13_3_e_1_carpma_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 2,
                    currentStep = 1,
                    startStepNumber = 140,
                    finishStepNumber = 141,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p3_i13_3_e_1_carpma_hint)
                ),
                LessonItem(
                    stableId = "p3_i14_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p3_i14_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p3_i14_unite_maratonu_unit),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 144,
                    startStepNumber = 144,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p3_i14_unite_maratonu_hint),
                    cupPoint1 = 1500,
                    cupPoint2 = 1000,
                    worstCupTime = 160
                ),
                LessonItem(
                    stableId = "p3_i15_3_e_2_carpma",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p3_i15_3_e_2_carpma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_pink
                ),
                LessonItem(
                    stableId = "p3_i16_3_e_2_carpma_temel",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p3_i16_3_e_2_carpma_temel_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 145,
                    finishStepNumber = 147,
                    tutorialNumber = 22,
                    lessonHint = str(R.string.lesson_p3_i16_3_e_2_carpma_temel_hint)
                ),
                LessonItem(
                    stableId = "p3_i17_3_e_2_carpma_genel",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p3_i17_3_e_2_carpma_genel_title),
                    offset = -60,
                    isCompleted = false,
                    stepCount = 2,
                    currentStep = 1,
                    startStepNumber = 149,
                    finishStepNumber = 150,
                    tutorialNumber = 23,
                    lessonHint = str(R.string.lesson_p3_i17_3_e_2_carpma_genel_hint)
                ),
                LessonItem(
                    stableId = "p3_i18_3_e_2_carpma_genel",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p3_i18_3_e_2_carpma_genel_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 2,
                    currentStep = 1,
                    tutorialIsFinish = true,
                    startStepNumber = 149,
                    finishStepNumber = 150,
                    lessonHint = str(R.string.lesson_p3_i18_3_e_2_carpma_genel_hint)
                ),
                LessonItem(
                    stableId = "p3_i19_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p3_i19_unite_maratonu_title),
                    titleUnit = str(R.string.lesson_p3_i19_unite_maratonu_unit),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 153,
                    startStepNumber = 153,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p3_i19_unite_maratonu_hint),
                    cupPoint1 = 1250,
                    cupPoint2 = 700,
                    worstCupTime = 300
                ),

            )
            4 -> listOf(
                LessonItem(
                    stableId = "p4_i00_kuralsiz_toplama",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p4_i00_kuralsiz_toplama_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_green
                ),

                LessonItem(
                    stableId = "p4_i01_kuralsiz_toplama_3_saniye_ar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i01_kuralsiz_toplama_3_saniye_ar_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 1,
                    finishStepNumber = 3,
                    isBlinding = true,
                    tutorialNumber = 24,
                    timePeriod = 3000,
                    lessonHint = str(R.string.lesson_p4_i01_kuralsiz_toplama_3_saniye_ar_hint)
                ),
                LessonItem(
                    stableId = "p4_i02_kuralsiz_toplama_2_5_saniye",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i02_kuralsiz_toplama_2_5_saniye_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 5,
                    finishStepNumber = 7,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2500,
                    lessonHint = str(R.string.lesson_p4_i02_kuralsiz_toplama_2_5_saniye_hint)
                ),
                LessonItem(
                    stableId = "p4_i03_kuralsiz_toplama_2_saniye_ar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i03_kuralsiz_toplama_2_saniye_ar_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 9,
                    finishStepNumber = 11,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    lessonHint = str(R.string.lesson_p4_i03_kuralsiz_toplama_2_saniye_ar_hint)
                ),
                LessonItem(
                    stableId = "p4_i04_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p4_i04_unite_maratonu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 13,
                    startStepNumber = 13,
                    isBlinding = true,
                    timePeriod = 2000,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p4_i04_unite_maratonu_hint),
                ),
                LessonItem(
                    stableId = "p4_i05_5_lik_toplama",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p4_i05_5_lik_toplama_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_blue
                ),
                LessonItem(
                    stableId = "p4_i06_5_lik_toplama_3_saniye_arayl",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i06_5_lik_toplama_3_saniye_arayl_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 14,
                    finishStepNumber = 16,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    lessonHint = str(R.string.lesson_p4_i06_5_lik_toplama_3_saniye_arayl_hint)
                ),
                LessonItem(
                    stableId = "p4_i07_5_lik_toplama_2_5_saniye_ara",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i07_5_lik_toplama_2_5_saniye_ara_title),
                    offset = 60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 14,
                    finishStepNumber = 16,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2500,
                    lessonHint = str(R.string.lesson_p4_i07_5_lik_toplama_2_5_saniye_ara_hint)
                ),
                LessonItem(
                    stableId = "p4_i08_5_lik_toplama_2_saniye_arayl",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i08_5_lik_toplama_2_saniye_arayl_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 14,
                    finishStepNumber = 16,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    lessonHint = str(R.string.lesson_p4_i08_5_lik_toplama_2_saniye_arayl_hint)
                ),
                LessonItem(
                    stableId = "p4_i09_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p4_i09_unite_maratonu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 14,
                    startStepNumber = 14,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p4_i09_unite_maratonu_hint),
                    timePeriod = 2000,
                ),
                LessonItem(
                    stableId = "p4_i10_10_luk_toplama_1_2_3_4_5",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p4_i10_10_luk_toplama_1_2_3_4_5_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_blue
                ),
                LessonItem(
                    stableId = "p4_i11_10_luk_toplama_1_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i11_10_luk_toplama_1_basamakli_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 4,
                    currentStep = 1,
                    startStepNumber = 22,
                    finishStepNumber = 22,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    lessonHint = str(R.string.lesson_p4_i11_10_luk_toplama_1_basamakli_hint)
                ),
                LessonItem(
                    stableId = "p4_i12_10_luk_toplama_2_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i12_10_luk_toplama_2_basamakli_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 19,
                    finishStepNumber = 21,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    lessonHint = str(R.string.lesson_p4_i12_10_luk_toplama_2_basamakli_hint)
                ),
                LessonItem(
                    stableId = "p4_i13_10_luk_toplama_2_basamakli_h",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i13_10_luk_toplama_2_basamakli_h_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 19,
                    finishStepNumber = 21,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    lessonHint = str(R.string.lesson_p4_i13_10_luk_toplama_2_basamakli_h_hint)
                ),
                LessonItem(
                    stableId = "p4_i14_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p4_i14_unite_maratonu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 23,
                    startStepNumber = 23,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p4_i14_unite_maratonu_hint),
                    timePeriod = 2000,
                ),
                LessonItem(
                    stableId = "p4_i15_10_luk_toplama_6_7_8_9",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p4_i15_10_luk_toplama_6_7_8_9_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_red
                ),
                LessonItem(
                    stableId = "p4_i16_10_luk_toplama_1_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i16_10_luk_toplama_1_basamakli_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 4,
                    currentStep = 1,
                    startStepNumber = 1024,
                    finishStepNumber = 1027,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    lessonHint = str(R.string.lesson_p4_i16_10_luk_toplama_1_basamakli_hint),
                ),
                LessonItem(
                    stableId = "p4_i17_10_luk_toplama_2_basamakli",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i17_10_luk_toplama_2_basamakli_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 24,
                    finishStepNumber = 26,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    lessonHint = str(R.string.lesson_p4_i17_10_luk_toplama_2_basamakli_hint),
                ),
                LessonItem(
                    stableId = "p4_i18_10_luk_toplama_2_basamakli_h",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i18_10_luk_toplama_2_basamakli_h_title),
                    offset = -60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 24,
                    finishStepNumber = 26,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    lessonHint = str(R.string.lesson_p4_i18_10_luk_toplama_2_basamakli_h_hint),
                ),
                LessonItem(
                    stableId = "p4_i19_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p4_i19_unite_maratonu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 28,
                    startStepNumber = 28,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p4_i19_unite_maratonu_hint),
                    timePeriod = 2000,
                ),
                LessonItem(
                    stableId = "p4_i20_boncuk_kurali",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p4_i20_boncuk_kurali_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_green
                ),
                LessonItem(
                    stableId = "p4_i21_boncuk_toplama_3_saniye_aray",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i21_boncuk_toplama_3_saniye_aray_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 29,
                    finishStepNumber = 31,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    lessonHint = str(R.string.lesson_p4_i21_boncuk_toplama_3_saniye_aray_hint)
                ),
                LessonItem(
                    stableId = "p4_i22_boncuk_toplama_2_5_saniye_ar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i22_boncuk_toplama_2_5_saniye_ar_title),
                    offset = -60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 29,
                    finishStepNumber = 31,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2500,
                    lessonHint = str(R.string.lesson_p4_i22_boncuk_toplama_2_5_saniye_ar_hint)
                ),
                LessonItem(
                    stableId = "p4_i23_boncuk_toplama_2_saniye_aray",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p4_i23_boncuk_toplama_2_saniye_aray_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 29,
                    finishStepNumber = 31,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    lessonHint = str(R.string.lesson_p4_i23_boncuk_toplama_2_saniye_aray_hint)
                ),
                LessonItem(
                    stableId = "p4_i24_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p4_i24_unite_maratonu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 29, //29 ile değişecek
                    startStepNumber = 29,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p4_i24_unite_maratonu_hint),
                    timePeriod = 2000,
                ),


            )
            5 -> listOf(
                LessonItem(
                    stableId = "p5_i00_kuralsiz_cikarma",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p5_i00_kuralsiz_cikarma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_red
                ),

                LessonItem(
                    stableId = "p5_i01_kuralsiz_cikarma_3_saniye_ar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p5_i01_kuralsiz_cikarma_3_saniye_ar_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 34,
                    finishStepNumber = 36,
                    isBlinding = true,
                    tutorialNumber = 25,
                    timePeriod = 3000,
                    lessonHint = str(R.string.lesson_p5_i01_kuralsiz_cikarma_3_saniye_ar_hint)
                ),
                LessonItem(
                    stableId = "p5_i02_kuralsiz_cikarma_2_5_saniye",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p5_i02_kuralsiz_cikarma_2_5_saniye_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 34,
                    finishStepNumber = 36,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2500,
                    lessonHint = str(R.string.lesson_p5_i02_kuralsiz_cikarma_2_5_saniye_hint)
                ),
                LessonItem(
                    stableId = "p5_i03_kuralsiz_cikarma_2_saniye_ar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p5_i03_kuralsiz_cikarma_2_saniye_ar_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 34,
                    finishStepNumber = 36,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    lessonHint = str(R.string.lesson_p5_i03_kuralsiz_cikarma_2_saniye_ar_hint)
                ),
                LessonItem(
                    stableId = "p5_i04_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p5_i04_unite_maratonu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 34,
                    startStepNumber = 34,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p5_i04_unite_maratonu_hint),
                    timePeriod = 2000,
                ),
                LessonItem(
                    stableId = "p5_i05_5_lik_cikarma",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p5_i05_5_lik_cikarma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_red
                ),
                LessonItem(
                    stableId = "p5_i06_5_lik_cikarma_3_saniye_arayl",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p5_i06_5_lik_cikarma_3_saniye_arayl_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 39,
                    finishStepNumber = 41,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    lessonHint = str(R.string.lesson_p5_i06_5_lik_cikarma_3_saniye_arayl_hint)
                ),
                LessonItem(
                    stableId = "p5_i07_5_lik_cikarma_2_5_saniye_ara",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p5_i07_5_lik_cikarma_2_5_saniye_ara_title),
                    offset = -60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 39,
                    finishStepNumber = 41,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2500,
                    lessonHint = str(R.string.lesson_p5_i07_5_lik_cikarma_2_5_saniye_ara_hint)
                ),
                LessonItem(
                    stableId = "p5_i08_5_lik_cikarma_2_saniye_arayl",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p5_i08_5_lik_cikarma_2_saniye_arayl_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 39,
                    finishStepNumber = 41,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    lessonHint = str(R.string.lesson_p5_i08_5_lik_cikarma_2_saniye_arayl_hint)
                ),
                LessonItem(
                    stableId = "p5_i09_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p5_i09_unite_maratonu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 39,
                    startStepNumber = 39,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p5_i09_unite_maratonu_hint),
                    timePeriod = 2000,
                ),
                LessonItem(
                    stableId = "p5_i10_10_luk_cikarma",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p5_i10_10_luk_cikarma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_red
                ),
                LessonItem(
                    stableId = "p5_i11_10_luk_cikarma_3_saniye_aray",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p5_i11_10_luk_cikarma_3_saniye_aray_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 44,
                    finishStepNumber = 46,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    lessonHint = str(R.string.lesson_p5_i11_10_luk_cikarma_3_saniye_aray_hint)
                ),
                LessonItem(
                    stableId = "p5_i12_10_luk_cikarma_2_5_saniye_ar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p5_i12_10_luk_cikarma_2_5_saniye_ar_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 44,
                    finishStepNumber = 46,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    lessonHint = str(R.string.lesson_p5_i12_10_luk_cikarma_2_5_saniye_ar_hint)
                ),
                LessonItem(
                    stableId = "p5_i13_10_luk_cikarma_2_saniye_aray",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p5_i13_10_luk_cikarma_2_saniye_aray_title),
                    offset = 60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 44,
                    finishStepNumber = 46,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    lessonHint = str(R.string.lesson_p5_i13_10_luk_cikarma_2_saniye_aray_hint)
                ),
                LessonItem(
                    stableId = "p5_i14_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p5_i14_unite_maratonu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 44,
                    startStepNumber = 44,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p5_i14_unite_maratonu_hint),
                    timePeriod = 2000,
                ),
                LessonItem(
                    stableId = "p5_i15_boncuk_cikarma",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p5_i15_boncuk_cikarma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_red
                ),
                LessonItem(
                    stableId = "p5_i16_boncuk_cikarma_3_saniye_aray",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p5_i16_boncuk_cikarma_3_saniye_aray_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 49,
                    finishStepNumber = 51,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    lessonHint = str(R.string.lesson_p5_i16_boncuk_cikarma_3_saniye_aray_hint),
                ),
                LessonItem(
                    stableId = "p5_i17_boncuk_cikarma_2_5_saniye_ar",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p5_i17_boncuk_cikarma_2_5_saniye_ar_title),
                    offset = -60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 49,
                    finishStepNumber = 51,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2500,
                    lessonHint = str(R.string.lesson_p5_i17_boncuk_cikarma_2_5_saniye_ar_hint),
                ),
                LessonItem(
                    stableId = "p5_i18_boncuk_cikarma_2_saniye_aray",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p5_i18_boncuk_cikarma_2_saniye_aray_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 49,
                    finishStepNumber = 51,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    lessonHint = str(R.string.lesson_p5_i18_boncuk_cikarma_2_saniye_aray_hint),
                ),
                LessonItem(
                    stableId = "p5_i19_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p5_i19_unite_maratonu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 49,
                    startStepNumber = 49,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p5_i19_unite_maratonu_hint),
                    timePeriod = 2000,
                ),

            )
            6 -> listOf(
                LessonItem(
                    stableId = "p6_i00_2_ye_1_carpma_kolay",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p6_i00_2_ye_1_carpma_kolay_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_red
                ),

                LessonItem(
                    stableId = "p6_i01_2_ye_1_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p6_i01_2_ye_1_carpma_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 54,
                    finishStepNumber = 56,
                    isBlinding = true,
                    tutorialNumber = 26,
                    blindingMultiplication = true,
                    lessonHint = str(R.string.lesson_p6_i01_2_ye_1_carpma_hint)
                ),
                LessonItem(
                    stableId = "p6_i02_2_ye_1_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p6_i02_2_ye_1_carpma_title),
                    offset = 60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 54,
                    finishStepNumber = 56,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    blindingMultiplication = true,
                    lessonHint = str(R.string.lesson_p6_i02_2_ye_1_carpma_hint)
                ),
                LessonItem(
                    stableId = "p6_i03_2_ye_1_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p6_i03_2_ye_1_carpma_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 54,
                    finishStepNumber = 56,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    blindingMultiplication = true,
                    lessonHint = str(R.string.lesson_p6_i03_2_ye_1_carpma_hint)
                ),
                LessonItem(
                    stableId = "p6_i04_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p6_i04_unite_maratonu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 1054,
                    startStepNumber = 1054,
                    blindingMultiplication = true,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p6_i04_unite_maratonu_hint),
                    cupPoint1 = 1400,
                    cupPoint2 = 1000,
                    worstCupTime = 60
                ),
                LessonItem(
                    stableId = "p6_i05_2_ye_1_carpma_zor",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p6_i05_2_ye_1_carpma_zor_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_red
                ),
                LessonItem(
                    stableId = "p6_i06_2_ye_1_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p6_i06_2_ye_1_carpma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 63,
                    finishStepNumber = 65,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    blindingMultiplication = true,
                    lessonHint = str(R.string.lesson_p6_i06_2_ye_1_carpma_hint)
                ),
                LessonItem(
                    stableId = "p6_i07_2_ye_1_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p6_i07_2_ye_1_carpma_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 63,
                    finishStepNumber = 65,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    blindingMultiplication = true,
                    lessonHint = str(R.string.lesson_p6_i07_2_ye_1_carpma_hint)
                ),
                LessonItem(
                    stableId = "p6_i08_2_ye_1_carpma_imkansiz",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p6_i08_2_ye_1_carpma_imkansiz_title),
                    offset = -60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 58,
                    finishStepNumber = 58,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    blindingMultiplication = true,
                    lessonHint = str(R.string.lesson_p6_i08_2_ye_1_carpma_imkansiz_hint)
                ),
                LessonItem(
                    stableId = "p6_i09_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p6_i09_unite_maratonu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 58,
                    startStepNumber = 58,
                    blindingMultiplication = true,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p6_i09_unite_maratonu_hint),
                    cupPoint1 = 1600,
                    cupPoint2 = 1300,
                    worstCupTime = 90
                ),
                LessonItem(
                    stableId = "p6_i10_2_ye_2_carpma_kolay",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p6_i10_2_ye_2_carpma_kolay_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_red
                ),
                LessonItem(
                    stableId = "p6_i11_2_ye_2_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p6_i11_2_ye_2_carpma_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 68,
                    finishStepNumber = 70,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    blindingMultiplication = true,
                    lessonHint = str(R.string.lesson_p6_i11_2_ye_2_carpma_hint)
                ),
                LessonItem(
                    stableId = "p6_i12_2_ye_2_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p6_i12_2_ye_2_carpma_title),
                    offset = 60,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 68,
                    finishStepNumber = 70,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    blindingMultiplication = true,
                    lessonHint = str(R.string.lesson_p6_i12_2_ye_2_carpma_hint)
                ),
                LessonItem(
                    stableId = "p6_i13_2_ye_2_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p6_i13_2_ye_2_carpma_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 68,
                    finishStepNumber = 70,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    blindingMultiplication = true,
                    lessonHint = str(R.string.lesson_p6_i13_2_ye_2_carpma_hint)
                ),
                LessonItem(
                    stableId = "p6_i14_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p6_i14_unite_maratonu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 72,
                    startStepNumber = 72,
                    blindingMultiplication = true,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p6_i14_unite_maratonu_hint),
                    cupPoint1 = 1500,
                    cupPoint2 = 1100,
                    worstCupTime = 120
                ),
                LessonItem(
                    stableId = "p6_i15_2_ye_2_carpma_zor",
                    type = LessonItem.TYPE_HEADER,
                    title = str(R.string.lesson_p6_i15_2_ye_2_carpma_zor_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    color = R.color.lesson_header_red
                ),
                LessonItem(
                    stableId = "p6_i16_2_ye_2_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p6_i16_2_ye_2_carpma_title),
                    offset = -30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 73,
                    finishStepNumber = 75,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    blindingMultiplication = true,
                    lessonHint = str(R.string.lesson_p6_i16_2_ye_2_carpma_hint)
                ),
                LessonItem(
                    stableId = "p6_i17_2_ye_2_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p6_i17_2_ye_2_carpma_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 73,
                    finishStepNumber = 75,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    blindingMultiplication = true,
                    lessonHint = str(R.string.lesson_p6_i17_2_ye_2_carpma_hint)
                ),
                LessonItem(
                    stableId = "p6_i18_2_ye_2_carpma",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p6_i18_2_ye_2_carpma_title),
                    offset = 30,
                    isCompleted = false,
                    stepCount = 3,
                    currentStep = 1,
                    startStepNumber = 73,
                    finishStepNumber = 75,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    blindingMultiplication = true,
                    lessonHint = str(R.string.lesson_p6_i18_2_ye_2_carpma_hint)
                ),
                LessonItem(
                    stableId = "p6_i19_unite_maratonu",
                    type = LessonItem.TYPE_CHEST,
                    title = str(R.string.lesson_p6_i19_unite_maratonu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    finishStepNumber = 77,
                    startStepNumber = 77,
                    blindingMultiplication = true,
                    isBlinding = true,
                    tutorialIsFinish = true,
                    lessonHint = str(R.string.lesson_p6_i19_unite_maratonu_hint),
                    cupPoint1 = 1400,
                    cupPoint2 = 800,
                    worstCupTime = 150
                )
            )
            7 -> listOf(
                LessonItem(
                    stableId = "p7_i00_acemi_cirak",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i00_acemi_cirak_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 78,
                    finishStepNumber = 78,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p7_i00_acemi_cirak_race)
                ),
                LessonItem(
                    stableId = "p7_i01_baslangic_ustasi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i01_baslangic_ustasi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 78,
                    finishStepNumber = 78,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i01_baslangic_ustasi_race)
                ),
                LessonItem(
                    stableId = "p7_i02_bilgi_avcisi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i02_bilgi_avcisi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 78,
                    finishStepNumber = 78,
                    tutorialIsFinish = true,
                    timePeriod = 1000,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i02_bilgi_avcisi_race)
                ),
                LessonItem(
                    stableId = "p7_i03_ogrenme_ustasi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i03_ogrenme_ustasi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 1000,
                    finishStepNumber = 1000,
                    tutorialIsFinish = true,
                    timePeriod = 1000,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i03_ogrenme_ustasi_race)
                ),
                LessonItem(
                    stableId = "p7_i04_zihin_kasifi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i04_zihin_kasifi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 80,
                    finishStepNumber = 80,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i04_zihin_kasifi_race)
                ),
                LessonItem(
                    stableId = "p7_i05_bilgelik_ustasi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i05_bilgelik_ustasi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 80,
                    finishStepNumber = 80,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i05_bilgelik_ustasi_race)
                ),
                LessonItem(
                    stableId = "p7_i06_zeka_kasifi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i06_zeka_kasifi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 1001,
                    finishStepNumber = 1001,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i06_zeka_kasifi_race)
                ),
                LessonItem(
                    stableId = "p7_i07_beyin_muhendisi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i07_beyin_muhendisi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 81,
                    finishStepNumber = 81,
                    tutorialIsFinish = true,
                    timePeriod = 4000,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i07_beyin_muhendisi_race)
                ),
                LessonItem(
                    stableId = "p7_i08_mantik_ustadi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i08_mantik_ustadi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 81,
                    finishStepNumber = 81,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i08_mantik_ustadi_race)
                ),
                LessonItem(
                    stableId = "p7_i09_deha",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i09_deha_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 1002,
                    finishStepNumber = 1002,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i09_deha_race)
                ),
                LessonItem(
                    stableId = "p7_i10_ust_zihin",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i10_ust_zihin_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1, //burdayız bra
                    startStepNumber = 1003,
                    finishStepNumber = 1003,
                    tutorialIsFinish = true,
                    timePeriod = 1000,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i10_ust_zihin_race)
                ),
                LessonItem(
                    stableId = "p7_i11_bilge_sampiyon",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i11_bilge_sampiyon_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 1004,
                    finishStepNumber = 1004,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i11_bilge_sampiyon_race)
                ),
                LessonItem(
                    stableId = "p7_i12_zeka_mimari",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i12_zeka_mimari_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 1005,
                    finishStepNumber = 1005,
                    tutorialIsFinish = true,
                    timePeriod = 2500,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i12_zeka_mimari_race)
                ),
                LessonItem(
                    stableId = "p7_i13_ustalik_efendisi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i13_ustalik_efendisi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 1006,
                    finishStepNumber = 1006,
                    tutorialIsFinish = true,
                    timePeriod = 750,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i13_ustalik_efendisi_race)
                ),
                LessonItem(
                    stableId = "p7_i14_efsanevi_bilge",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p7_i14_efsanevi_bilge_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 84,
                    finishStepNumber = 84,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    raceBusyLevel = 2,
                    raceTitle = str(R.string.lesson_p7_i14_efsanevi_bilge_race)
                )
            )
            8 -> listOf(
                LessonItem(
                    stableId = "p8_i00_acemi_cirak",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i00_acemi_cirak_title),
                    offset = 0,
                    isCompleted = true,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 85,
                    finishStepNumber = 85,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i00_acemi_cirak_race)

                    ),
                LessonItem(
                    stableId = "p8_i01_baslangic_ustasi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i01_baslangic_ustasi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 85,
                    finishStepNumber = 85,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i01_baslangic_ustasi_race)

                    ),
                LessonItem(
                    stableId = "p8_i02_bilgi_avcisi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i02_bilgi_avcisi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 85,
                    finishStepNumber = 85,
                    tutorialIsFinish = true,
                    timePeriod = 1000,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i02_bilgi_avcisi_race)

                    ),
                LessonItem(
                    stableId = "p8_i03_ogrenme_ustasi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i03_ogrenme_ustasi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 1007,
                    finishStepNumber = 1007,
                    tutorialIsFinish = true,
                    timePeriod = 1000,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i03_ogrenme_ustasi_race)

                    ),
                LessonItem(
                    stableId = "p8_i04_zihin_kasifi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i04_zihin_kasifi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 86,
                    finishStepNumber = 86,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i04_zihin_kasifi_race)

                    ),
                LessonItem(
                    stableId = "p8_i05_bilgelik_ustasi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i05_bilgelik_ustasi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 86,
                    finishStepNumber = 86,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i05_bilgelik_ustasi_race)

                    ),
                LessonItem(
                    stableId = "p8_i06_zeka_kasifi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i06_zeka_kasifi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 1008,
                    finishStepNumber = 1008,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i06_zeka_kasifi_race)

                    ),
                LessonItem(
                    stableId = "p8_i07_beyin_muhendisi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i07_beyin_muhendisi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 88,
                    finishStepNumber = 88,
                    tutorialIsFinish = true,
                    timePeriod = 4000,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i07_beyin_muhendisi_race)

                    ),
                LessonItem(
                    stableId = "p8_i08_mantik_ustadi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i08_mantik_ustadi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 89,
                    finishStepNumber = 89,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i08_mantik_ustadi_race)


                ),
                LessonItem(
                    stableId = "p8_i09_deha",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i09_deha_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 89,
                    finishStepNumber = 89,
                    tutorialIsFinish = true,
                    timePeriod = 3000,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i09_deha_race)


                ),
                LessonItem(
                    stableId = "p8_i10_ust_zihin",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i10_ust_zihin_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1, //burdayız bra
                    startStepNumber = 1009,
                    finishStepNumber = 1009,
                    tutorialIsFinish = true,
                    timePeriod = 1000,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i10_ust_zihin_race)

                    //1 15 2 10 3 10 1 20 4 10
                    ),
                LessonItem(
                    stableId = "p8_i11_bilge_sampiyon",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i11_bilge_sampiyon_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 1010,
                    finishStepNumber = 1010,
                    tutorialIsFinish = true,
                    timePeriod = 2000,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i11_bilge_sampiyon_race)

                    ),
                LessonItem(
                    stableId = "p8_i12_zeka_mimari",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i12_zeka_mimari_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 90,
                    finishStepNumber = 90,
                    tutorialIsFinish = true,
                    timePeriod = 2500,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i12_zeka_mimari_race)

                    ),
                LessonItem(
                    stableId = "p8_i13_ustalik_efendisi",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i13_ustalik_efendisi_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 91,
                    finishStepNumber = 91,
                    tutorialIsFinish = true,
                    timePeriod = 800,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i13_ustalik_efendisi_race)

                    ),
                LessonItem(
                    stableId = "p8_i14_efsanevi_bilge",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p8_i14_efsanevi_bilge_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    startStepNumber = 1011,
                    finishStepNumber = 1011,
                    tutorialIsFinish = true,
                    timePeriod = 2500,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p8_i14_efsanevi_bilge_race)

                    )
            )


            // ──────────────────────────────────────────────────────────────────────────────────
            // Part 9 — Kupa Modu (Addition Abacus Cup)
            // Bu placeholder statik kalır; gerçek timePeriod / cupDigitSize / cupNumberCount
            // değerleri CupRuleEngine.buildLessonItem(cupScore) tarafından runtime'da override edilir.
            // ──────────────────────────────────────────────────────────────────────────────────
            9 -> listOf(
                LessonItem(
                    stableId = "p9_i00_kupa_modu",
                    type = LessonItem.TYPE_LESSON,
                    title = str(R.string.lesson_p9_i00_kupa_modu_title),
                    offset = 0,
                    isCompleted = false,
                    stepCount = 1,
                    currentStep = 1,
                    tutorialIsFinish = true,
                    raceBusyLevel = 1,
                    raceTitle = str(R.string.lesson_p9_i00_kupa_modu_race),
                )
            )

            else -> emptyList()
        }
        // Kimlik güvenliği: boş veya yinelenen bir stableId, kullanıcı ilerlemesinin yanlış derse
        // yazılması demektir ve üretimde sessizce olur. Geliştirme derlemesinde hemen patlasın ki
        // müfredata ders eklerken fark edilsin.
        if (BuildConfig.DEBUG) {
            val ids = items.map { it.stableId }
            val blank = ids.filter { it.isBlank() }
            require(blank.isEmpty()) { "part $partId: stableId boş olan ${blank.size} ders var" }
            val dupes = ids.groupBy { it }.filterValues { it.size > 1 }.keys
            require(dupes.isEmpty()) { "part $partId: yinelenen stableId → $dupes" }
        }
        return items.mapIndexed { index, item ->
            item.apply {
                mapFragmentIndex = index
                this.partId = partId
            }
        }
    }

    // SharedPreferences işlemleri - her kullanıcıya özel (uid ile ayrı dosya)
    private const val PREFS_PREFIX = "LessonPrefs_"
    private const val KEY_LESSON_ITEMS = "lesson_items"
    private fun getKey(partId: Int) = "lesson_items_part_$partId"

    /** Giriş yapmış kullanıcı için LessonPrefs_uid, giriş yoksa LessonPrefs_guest */
    private fun getLessonPrefs(context: Context): android.content.SharedPreferences {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: "guest"
        return context.getSharedPreferences("$PREFS_PREFIX$uid", Context.MODE_PRIVATE)
    }

    fun saveToPreferences(context: Context, saveRemote: Boolean = true) {
        Log.d(LOG_TAG, "saveToPreferences partId=$globalPartId cloud-only (items=${_lessonItems.size})")

        // Giriş yapmış kullanıcı için Firestore'a da kaydet (uygulama silinse bile geri yüklensin)
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        // #region agent log
        debugLog(
            hypothesisId = "H2",
            location = "GlobalLessonData.kt:saveToPreferences",
            message = "save local/cloud lesson state",
            data = mapOf(
                "partId" to globalPartId,
                "itemCount" to _lessonItems.size,
                "saveRemote" to saveRemote,
                "uidPresent" to (uid != null),
            ),
        )
        // #endregion
        if (saveRemote && uid != null) {
            Log.d(LOG_TAG, "saveToPreferences -> Firestore users/${uid.take(8)}.../lessonProgress/$globalPartId/items")
            writeAllItemsToFirestore(uid, globalPartId, _lessonItems) { e ->
                if (e == null) {
                    Log.d(LOG_TAG, "saveToPreferences Firestore SUCCESS")
                    // #region agent log
                    debugLog(
                        hypothesisId = "H3",
                        location = "GlobalLessonData.kt:saveToPreferences:firestoreSuccess",
                        message = "lesson cloud write success",
                        data = mapOf("partId" to globalPartId),
                    )
                    // #endregion
                } else {
                    Log.e(LOG_TAG, "saveToPreferences Firestore FAILED", e)
                    // #region agent log
                    debugLog(
                        hypothesisId = "H3",
                        location = "GlobalLessonData.kt:saveToPreferences:firestoreFailure",
                        message = "lesson cloud write failed",
                        data = mapOf(
                            "partId" to globalPartId,
                            "errorType" to e.javaClass.simpleName,
                            "errorMessage" to (e.message ?: "null"),
                        ),
                    )
                    // #endregion
                }
            }
        } else {
            if (!saveRemote) Log.d(LOG_TAG, "saveToPreferences skip Firestore (saveRemote=false)")
            else if (uid == null) Log.d(LOG_TAG, "saveToPreferences skip Firestore (uid=null)")
        }
    }

    fun loadFromPreferences(context: Context): Boolean {
        val key = getKey(globalPartId)
        val prefs = getLessonPrefs(context)
        val json = prefs.getString(key, null)
        // #region agent log
        debugLog(
            hypothesisId = "H1",
            location = "GlobalLessonData.kt:loadFromPreferences",
            message = "local lesson prefs lookup",
            data = mapOf(
                "partId" to globalPartId,
                "uidPresent" to (FirebaseAuth.getInstance().currentUser?.uid != null),
                "hasJson" to (json != null),
            ),
        )
        // #endregion
        return if (json != null) {
            try {
                _lessonItems = withDerivedUnlocks(globalPartId, parseLessonItemsWithMigration(json, globalPartId))
                Log.d(LOG_TAG, "loadFromPreferences key=$key -> loaded ${_lessonItems.size} items from LOCAL")
                true
            } catch (e: Exception) {
                Log.e(LOG_TAG, "loadFromPreferences parse error", e)
                false
            }
        } else {
            Log.d(LOG_TAG, "loadFromPreferences key=$key -> no local data")
            false
        }
    }

    /**
     * Firestore'dan ilgili part'ın ders verisini yükler (kullanıcı giriş yapmışsa).
     * LOADED: _lessonItems set edilir.
     * NOT_FOUND: doc/field yok.
     * ERROR: ağ/izin/diğer hata.
     */
    private fun loadFromFirestore(
        context: Context,
        partId: Int,
        uid: String,
        callback: (FirestoreLoadStatus) -> Unit
    ) {
        readLessonItemsFromFirestore(uid, partId) { items, error ->
            if (partId != globalPartId) {
                Log.w(LOG_TAG, "loadFromFirestore: Success callback for partId=$partId ignored because globalPartId is $globalPartId")
                // We call the callback so the caller doesn't hang, but we don't overwrite _lessonItems
                callback(FirestoreLoadStatus.ERROR)
                return@readLessonItemsFromFirestore
            }
            if (error != null) {
                Log.e(LOG_TAG, "loadFromFirestore FAILED", error)
                // #region agent log
                debugLog(
                    hypothesisId = "H3",
                    location = "GlobalLessonData.kt:loadFromFirestore:failure",
                    message = "cloud lesson fetch failed",
                    data = mapOf(
                        "partId" to partId,
                        "errorType" to error.javaClass.simpleName,
                        "errorMessage" to (error.message ?: "null"),
                    ),
                )
                // #endregion
                callback(FirestoreLoadStatus.ERROR)
                return@readLessonItemsFromFirestore
            }
            Log.d(LOG_TAG, "loadFromFirestore partId=$partId hasItems=${items != null}")
            // #region agent log
            debugLog(
                hypothesisId = "H3",
                location = "GlobalLessonData.kt:loadFromFirestore:success",
                message = "cloud lesson fetch result",
                data = mapOf(
                    "partId" to partId,
                    "hasItems" to (items != null),
                ),
            )
            // #endregion
            if (items != null) {
                _lessonItems = withDerivedUnlocks(globalPartId, items)
                val completedCount = _lessonItems.count { it.stepIsFinish }
                val chestCompletedCount = _lessonItems.count { it.type == LessonItem.TYPE_CHEST && it.stepIsFinish }
                Log.d(LOG_TAG, "loadFromFirestore LOADED ${_lessonItems.size} items from CLOUD")
                // #region agent log
                debugLog(
                    hypothesisId = "H3",
                    location = "GlobalLessonData.kt:loadFromFirestore:loadedStats",
                    message = "cloud lesson payload stats",
                    data = mapOf(
                        "partId" to partId,
                        "itemCount" to _lessonItems.size,
                        "completedCount" to completedCount,
                        "chestCompletedCount" to chestCompletedCount,
                    ),
                )
                // #endregion
                callback(FirestoreLoadStatus.LOADED)
            } else {
                Log.d(LOG_TAG, "loadFromFirestore NOT_FOUND (no items)")
                callback(FirestoreLoadStatus.NOT_FOUND)
            }
        }
    }

    private fun parseLessonItemsWithMigration(rawJson: String, partId: Int): MutableList<LessonItem> {
        val gson = Gson()
        val type = object : TypeToken<List<LessonItem>>() {}.type
        val list = try {
            gson.fromJson<List<LessonItem>>(rawJson, type).toMutableList()
        } catch (_: Exception) {
            val migratedJson = migrateLegacyRecordField(rawJson)
            gson.fromJson<List<LessonItem>>(migratedJson, type).toMutableList()
        }
        list.forEach { it.partId = partId }
        return withTemplateTexts(partId, list)
    }

    /**
     * Yerel önbellekteki derslerin ad ve ipuçlarını şablondan yeniler.
     *
     * Önbellek item'ı bütün alanlarıyla tutuyor; okunan ad, yazıldığı günün metni ve dilidir.
     * Yenilenmezse koddaki bir ad düzeltmesi ya da dil değişikliği önbelleği olan cihaza hiç
     * ulaşmaz. Firestore yolu zaten şablonun üstüne yalnızca ilerleme alanlarını uyguluyor.
     */
    private fun withTemplateTexts(partId: Int, items: MutableList<LessonItem>): MutableList<LessonItem> {
        val template = createLessonItems(partId).associateBy { it.stableId }
        return items.map { item ->
            // Çok eski önbellekte stableId yok (Gson null bırakır); onlara dokunulmaz.
            val t = (item.stableId as String?)?.let { template[it] } ?: return@map item
            item.copy(title = t.title, lessonHint = t.lessonHint, titleUnit = t.titleUnit, raceTitle = t.raceTitle)
        }.toMutableList()
    }


    private fun migrateLegacyRecordField(rawJson: String): String {
        val root = JsonParser.parseString(rawJson)
        if (!root.isJsonArray) return rawJson
        val migratedArray = JsonArray()
        root.asJsonArray.forEach { element ->
            if (!element.isJsonObject) {
                migratedArray.add(element)
                return@forEach
            }
            val itemObj = element.asJsonObject
            migrateRecordValue(itemObj)
            migratedArray.add(itemObj)
        }
        return migratedArray.toString()
    }

    private fun migrateRecordValue(itemObj: JsonObject) {
        val recordElement = itemObj.get("record") ?: return
        if (!recordElement.isJsonPrimitive) return
        val primitive = recordElement.asJsonPrimitive
        if (primitive.isNumber) return
        if (!primitive.isString) return
        val legacyValue = primitive.asString.trim()
        val migratedRecord = legacyValue.toIntOrNull()
        if (migratedRecord != null) {
            itemObj.addProperty("record", migratedRecord)
        } else {
            // Eski "mm:ss" kayıtları puan modeliyle uyumsuz, güvenli fallback.
            itemObj.add("record", JsonNull.INSTANCE)
        }
    }

    private fun waitForAuthUid(auth: FirebaseAuth, timeoutMs: Long, callback: (String?) -> Unit) {
        val handler = Handler(Looper.getMainLooper())
        var completed = false

        fun finish(uid: String?) {
            if (completed) return
            completed = true
            callback(uid)
        }

        val existing = auth.currentUser?.uid
        if (existing != null) {
            finish(existing)
            return
        }

        lateinit var authListener: FirebaseAuth.AuthStateListener
        val timeoutRunnable = Runnable {
            auth.removeAuthStateListener(authListener)
            finish(auth.currentUser?.uid)
        }

        authListener = FirebaseAuth.AuthStateListener { a ->
            val uid = a.currentUser?.uid
            if (uid != null) {
                auth.removeAuthStateListener(authListener)
                handler.removeCallbacks(timeoutRunnable)
                finish(uid)
            }
        }

        auth.addAuthStateListener(authListener)
        handler.postDelayed(timeoutRunnable, timeoutMs)
    }

    /** Sadece şu anki kullanıcının ders verisini temizler (test / sıfırlama için) */
    fun clearCurrentUserLessonData(context: Context) {
        val appCtx = context.applicationContext
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        appCtx.getSharedPreferences("${PREFS_PREFIX}guest", Context.MODE_PRIVATE).edit().clear().apply()
        if (!uid.isNullOrBlank()) {
            appCtx.getSharedPreferences("${PREFS_PREFIX}$uid", Context.MODE_PRIVATE).edit().clear().apply()
        }
        _lessonItems = mutableListOf()
        Log.d(LOG_TAG, "clearCurrentUserLessonData uidPresent=${!uid.isNullOrBlank()} local cache cleared")
    }
}