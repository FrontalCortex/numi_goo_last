package com.example.app

import android.content.Context
import android.util.Log
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.example.app.homework.HomeworkPlayerFragment
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

/**
 * Saf saat: aktif ders süresini hesaplar, Android'e bağlı değil (birim testli).
 *
 * "Aktif" = bir ders ekranı ön planda VE çocuk ekrana dokunuyor. İki olay (başlama,
 * dokunuş, durma) arasındaki boşluğun en fazla [idleCapMs] kadarı sayılır: ders ekranı
 * açık bırakılıp telefon masaya konursa saat son dokunuştan [idleCapMs] sonra durur.
 * Uzun bir öğretici animasyonu sırasında da en fazla bu kadar sayılır; yani sayaç
 * gerçek süreyi biraz eksik sayar, fazla saymaz.
 */
class ActiveLessonClock(private val idleCapMs: Long = IDLE_CAP_MS) {
    private var lastMark: Long = -1L

    val isRunning: Boolean get() = lastMark >= 0

    fun start(now: Long) {
        if (!isRunning) lastMark = now
    }

    /** Dokunuş: önceki işaretten bu yana geçen (tavanlı) süreyi döndürür. */
    fun touch(now: Long): Long {
        if (!isRunning) return 0L
        val credit = gap(now)
        lastMark = now
        return credit
    }

    /** Durma: son işaretten bu yana geçen (tavanlı) süreyi döndürür. */
    fun stop(now: Long): Long {
        if (!isRunning) return 0L
        val credit = gap(now)
        lastMark = -1L
        return credit
    }

    private fun gap(now: Long): Long = (now - lastMark).coerceIn(0L, idleCapMs)

    companion object {
        const val IDLE_CAP_MS = 60_000L
    }
}

/**
 * Toplam aktif ders süresi: geçiş reklamı kapısının ikinci kolu
 * ([MainActivity.isPastInterstitialLessonGate]).
 *
 * ## Neden
 * Reklam eskiden yalnızca "1. bölümün 2. sandığı bitti" koşuluyla başlıyordu. Anahtarla
 * ileri atlayan ve o sandığı bitirmeyen çocuk hiç reklam görmüyordu. Kapı artık
 * "2. sandık bitti YA DA [GATE_MS] kadar aktif ders çözüldü".
 *
 * ## Ne sayılıyor
 * Ders ekranları ön plandayken ([isLessonScreen]: AbacusFragment, BlindingLessonFragment —
 * ustalık da bunun içinde —, TutorialFragment, Sobi ödevi HomeworkPlayerFragment). Harita,
 * menüler ve arka plan sayılmıyor: fragment `onPause` olunca (uygulama arka plana gidince de)
 * saat durur. Ekranlar [MainActivity]'de FragmentLifecycleCallbacks ile izleniyor; ders
 * dosyalarına kanca eklenmedi. İç içe ders fragment'ları tek sayılır. Dokunuşsuz boşluklar
 * [ActiveLessonClock.IDLE_CAP_MS] ile kırpılır.
 *
 * ## Nerede tutuluyor
 * Cihazda SharedPreferences (hesap başına anahtar) + hesapta
 * `users/{uid}/adGate/lessonTime.activeLessonMs` (alt koleksiyon yazımı kurallarda zaten
 * açık, kural değişikliği gerekmedi). İkisinin büyüğü geçerli: yeniden kurulumda sayaç
 * sıfırlanmaz. Sunucuya yalnızca kapı açılana kadar, ders ekranı kapanınca yazılıyor;
 * sonrasında yazım yok. Girişten önce (ilk öğretici) sayılan süre "anon" anahtarında
 * birikir ve ilk girişte o hesaba eklenir.
 */
object ActiveLessonTime {
    private const val TAG = "AdDiag"
    private const val PREFS = "active_lesson_time"
    private const val KEY_ANON = "anon"
    private const val FIELD_MS = "activeLessonMs"

    /** Kapının süre kolu (gerekçe: MainActivity.isPastInterstitialLessonGate). */
    const val GATE_MS = 30L * 60_000L

    private val clock = ActiveLessonClock()
    private val resumedLessonFragments = mutableSetOf<Int>()
    private var appContext: Context? = null

    /** Bu süreçte sunucudan okunmuş hesaplar (her hesap için bir kez okunur). */
    private val serverReadUids = mutableSetOf<String>()

    fun isLessonScreen(f: Fragment): Boolean =
        f is AbacusFragment || f is BlindingLessonFragment || f is TutorialFragment ||
            f is HomeworkPlayerFragment

    /** [MainActivity] onCreate'te (iç içe fragment'larla) kaydeder, onDestroy'da kaldırır. */
    val lifecycleCallbacks = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentResumed(fm: FragmentManager, f: Fragment) {
            if (!isLessonScreen(f)) return
            appContext = f.requireContext().applicationContext
            resumedLessonFragments += System.identityHashCode(f)
            clock.start(System.currentTimeMillis())
        }

        override fun onFragmentPaused(fm: FragmentManager, f: Fragment) {
            if (!isLessonScreen(f)) return
            resumedLessonFragments -= System.identityHashCode(f)
            if (resumedLessonFragments.isNotEmpty()) return
            val ctx = f.context?.applicationContext ?: appContext ?: return
            add(ctx, clock.stop(System.currentTimeMillis()))
            Log.d(TAG, "ActiveLessonTime total=${totalMs(ctx) / 1000}s")
            pushToServer(ctx)
        }
    }

    /** [MainActivity.dispatchTouchEvent] çağırır. */
    fun onTouch() {
        if (!clock.isRunning) return
        val ctx = appContext ?: return
        add(ctx, clock.touch(System.currentTimeMillis()))
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun currentUid(): String? = FirebaseAuth.getInstance().currentUser?.uid

    private fun add(ctx: Context, ms: Long) {
        if (ms <= 0L) return
        val p = prefs(ctx)
        val uid = currentUid()
        if (uid == null) {
            p.edit().putLong(KEY_ANON, p.getLong(KEY_ANON, 0L) + ms).apply()
            return
        }
        // Girişten önce sayılan süre (ilk öğretici) ilk girişte bu hesaba geçer.
        val total = p.getLong("u_$uid", 0L) + p.getLong(KEY_ANON, 0L) + ms
        p.edit().putLong("u_$uid", total).remove(KEY_ANON).apply()
    }

    /** Cihazdaki toplam (bu hesap + girişten önce sayılan). */
    fun totalMs(ctx: Context): Long {
        val p = prefs(ctx)
        val anon = p.getLong(KEY_ANON, 0L)
        val uid = currentUid() ?: return anon
        return p.getLong("u_$uid", 0L) + anon
    }

    /** Kapının süre kolu. Cihazda eşik altındaysa hesabın sunucudaki değerine de bakar. */
    fun isPastGate(ctx: Context, onResult: (Boolean) -> Unit) {
        if (totalMs(ctx) >= GATE_MS) {
            onResult(true); return
        }
        mergeFromServer(ctx) { onResult(totalMs(ctx) >= GATE_MS) }
    }

    /**
     * Hesabın sunucudaki değeri cihazdakinden büyükse (yeniden kurulum, başka cihaz) onu alır.
     * Süreçte hesap başına bir kez; okuma hatasında cihazdakiyle devam eder.
     */
    private fun mergeFromServer(ctx: Context, then: () -> Unit) {
        val uid = currentUid()
        if (uid == null || uid in serverReadUids) {
            then(); return
        }
        serverDoc(uid).get()
            .addOnSuccessListener { snap ->
                serverReadUids += uid
                val server = snap.getLong(FIELD_MS) ?: 0L
                val p = prefs(ctx)
                val local = p.getLong("u_$uid", 0L)
                p.edit()
                    .putLong("u_$uid", maxOf(server, local))
                    .putLong("pushed_$uid", maxOf(server, p.getLong("pushed_$uid", 0L)))
                    .apply()
                Log.d(TAG, "ActiveLessonTime server=${server / 1000}s local=${local / 1000}s")
                then()
            }
            .addOnFailureListener { then() }
    }

    private fun pushToServer(ctx: Context) {
        val uid = currentUid() ?: return
        val p = prefs(ctx)
        // Kapı açıldıktan sonra yazmaya gerek yok (açıldığı değer zaten yazıldı).
        if (p.getLong("pushed_$uid", 0L) >= GATE_MS) return
        // Önce sunucudakini al: yeni kurulumda küçük yerel değer büyük sunucu değerini ezmesin.
        mergeFromServer(ctx) {
            if (uid !in serverReadUids || uid != currentUid()) return@mergeFromServer
            val total = totalMs(ctx)
            if (total <= p.getLong("pushed_$uid", 0L)) return@mergeFromServer
            serverDoc(uid).set(
                mapOf(FIELD_MS to total, "updatedAt" to FieldValue.serverTimestamp()),
                SetOptions.merge(),
            ).addOnSuccessListener { p.edit().putLong("pushed_$uid", total).apply() }
        }
    }

    private fun serverDoc(uid: String) =
        FirebaseFirestore.getInstance().collection("users").document(uid)
            .collection("adGate").document("lessonTime")
}
