package com.example.app.mastery

import android.content.Context
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

/**
 * Ustalık "seni geçti" bildiriminin ipucu kaydı.
 *
 * NEDEN İSTEMCİDE HESAPLANIYOR
 *   Lig sıralaması cihazda hesaplanıyor (rakip puanları tohumlu ve zamanla deterministik,
 *   [MasteryLeague.nextOvertake]); sunucunun puanları bilmesi için lig mantığını Cloud Functions'a
 *   kopyalamak gerekirdi. Bunun yerine uygulama arka plana geçerken "bir rakip seni şu an
 *   geçecek" anını hesaplayıp `users/{uid}/notifyHints/mastery` belgesine yazıyor; sunucu
 *   (`sendMasteryOvertakenNotices`) o ana gelince bildirimi yolluyor.
 *
 * Belge alanları: atMs, rivalName, tier (lig anahtarı), rankAfter, unitId, writtenAtMs.
 * `sentForAtMs` ve haftalık sayaç SUNUCUNUN alanları; buradaki yazım `merge` ile onlara dokunmuyor.
 *
 * Çocuk rakiplerin gerçek oyuncu olmadığını bilmemeli: rakip yalnızca adıyla anılıyor, bildirim
 * metninde ve burada kullanıcıya görünen hiçbir şeyde başka bir ayrım yok.
 *
 * Kullanıcı Ustalık'ı hiç oynamadıysa (ya da hesap yoksa) hiçbir şey yazılmaz.
 */
object MasteryNudge {

    private const val TAG = "MasteryNudge"
    private const val PREFS = "mastery_nudge_v1"
    private const val KEY_LAST = "last_written"
    private const val HINT_DOC = "mastery"
    private const val COLLECTION = "notifyHints"

    /** Bir rakibin kullanıcıyı geçeceği an bu kadar ileride aranıyor; sunucu da 48 saat sonra vazgeçiyor. */
    private const val HORIZON_MS = 7L * 24 * 60 * 60 * 1000

    /**
     * Uygulama arka plana geçerken çağrılır: hesabı arka planda yapar, ipucunu yazar ya da temizler.
     * Aynı ipucu ikinci kez yazılmıyor (cihazda son yazılan anımsanıyor).
     */
    fun refresh(context: Context) {
        val app = context.applicationContext
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        MasteryWork.run { compute(app, uid) }
    }

    private fun compute(app: Context, uid: String) {
        // Son oynanan ünite: lig kaydı en son güncellenen, hiç dokunulmamış olmayan.
        val last = MasteryLeagueRepository.allLocal(app).entries
            .filter { !MasteryLeague.isUntouched(it.value) }
            .maxByOrNull { it.value.updatedAtMs }
        if (last == null) {
            Log.d(TAG, "Ustalık hiç oynanmamış: ipucu yazılmadı")
            return
        }
        val unit = last.key
        val state = last.value
        val now = MasteryLeagueRepository.now()
        val overtake = MasteryLeague.nextOvertake(state, MasteryLeagueRepository.seedKey(unit), now, HORIZON_MS)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val doc = FirebaseFirestore.getInstance()
            .collection("users").document(uid).collection(COLLECTION).document(HINT_DOC)
        val previous = prefs.getString("$KEY_LAST:$uid", null)

        if (overtake == null) {
            Log.d(TAG, "ünite=${unit.id}: 7 gün içinde geçecek rakip yok; ipucu temizleniyor (önceki=$previous)")
            // Daha önce yazılmış bir ipucu yoksa boş silme yazısı atılmıyor.
            if (previous != null) {
                doc.delete().addOnFailureListener { Log.w(TAG, "İpucu silinemedi", it) }
                prefs.edit().remove("$KEY_LAST:$uid").apply()
            }
            return
        }

        val bots = MasteryLeague.bots(state, MasteryLeagueRepository.seedKey(unit))
        val names = LeagueNames.namesFor(bots, MasteryLeagueDialogs.language(app))
        val rivalName = names.getOrNull(bots.indexOfFirst { it.id == overtake.rival.id }).orEmpty()
        val signature = "${unit.id}|${overtake.atMs}|$rivalName"
        Log.d(
            TAG,
            "ünite=${unit.id} lig=${state.tier.key} puan=${state.points} rakip=$rivalName " +
                "an=${overtake.atMs} (${(overtake.atMs - now) / 60_000} dk sonra) sıra=${overtake.rankAfter}",
        )
        if (signature == previous) {
            Log.d(TAG, "ipucu değişmedi, yeniden yazılmadı")
            return
        }
        doc.set(
            mapOf(
                "atMs" to overtake.atMs,
                "rivalName" to rivalName,
                "tier" to state.tier.key,
                "rankAfter" to overtake.rankAfter,
                "unitId" to unit.id,
                "writtenAtMs" to now,
            ),
            SetOptions.merge(),
        ).addOnSuccessListener {
            Log.d(TAG, "ipucu yazıldı: $signature")
        }.addOnFailureListener { Log.w(TAG, "İpucu yazılamadı", it) }
        prefs.edit().putString("$KEY_LAST:$uid", signature).apply()
    }
}
