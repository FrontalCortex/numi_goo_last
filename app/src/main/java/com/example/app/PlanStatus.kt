package com.example.app

import com.google.firebase.firestore.DocumentSnapshot

/**
 * `users/{uid}` dokümanından geçerli abonelik planını okur.
 *
 * NEDEN AYRI BİR YER
 *   `plan` alanına tek başına bakmak yetmez: süresi dolmuş bir abonelik Firestore'da
 *   "Pro" olarak kalabilir. Sunucu bunu yalnızca istemci elindeki Play token'ını
 *   doğrulattığında düzeltir; kullanıcı aboneliği tamamen iptal ettiyse gönderilecek bir
 *   token kalmaz ve alan "Pro" olarak donar. Bu yüzden okuyan her yer `planExpiresAt`
 *   kontrolünü de yapmak zorundadır.
 *
 *   Bu kontrol daha önce her çağrı yerinde elle tekrarlanıyordu ve bazı yerlerde
 *   (ders bölümü kilidi, profil rozeti) atlanmıştı. Tek yerde toplandı.
 *
 * Sunucudaki `effectivePlan` (functions/index.js) ile aynı kuralı uygular.
 */
object PlanStatus {

    /**
     * Süresi geçmişse "Free", değilse dokümandaki plan. Yayın hediyesi (`giftProUntil`,
     * ilk 100 öğrenciye 1 ay Pro; sunucuda functions/launchGift.js yazar) sürüyorsa ve
     * abonelik Pro'dan düşükse "Pro".
     */
    fun effectivePlan(doc: DocumentSnapshot): String =
        effectivePlan(
            storedPlan = doc.getString("plan"),
            planExpiresAt = doc.getLong("planExpiresAt"),
            giftProUntil = doc.getLong(FIELD_GIFT_PRO_UNTIL),
            nowMs = System.currentTimeMillis(),
        )

    /** Saf hâli; birim testi bunu kullanıyor. */
    fun effectivePlan(storedPlan: String?, planExpiresAt: Long?, giftProUntil: Long?, nowMs: Long): String {
        val stored = storedPlan ?: "Free"
        val expiresAt = planExpiresAt ?: 0L
        val expired = expiresAt > 0L && expiresAt < nowMs
        val subscription = if (expired) "Free" else stored
        val giftActive = (giftProUntil ?: 0L) > nowMs
        return if (giftActive && rank(subscription) < rank("Pro")) "Pro" else subscription
    }

    /** Yalnızca ücretli abonelik (hediye sayılmadan); süresi geçmişse "Free". */
    fun subscriptionPlan(storedPlan: String?, planExpiresAt: Long?, nowMs: Long): String =
        effectivePlan(storedPlan, planExpiresAt, giftProUntil = null, nowMs = nowMs)

    /** Ücretli abonelik (Lite, Pro, Premium; deneme dahil) sürüyor mu. */
    fun hasPaidSubscription(doc: DocumentSnapshot): Boolean =
        subscriptionPlan(doc.getString("plan"), doc.getLong("planExpiresAt"), System.currentTimeMillis()) != "Free"

    // GA4 `plan_effective` kullanıcı özelliğinin değerleri.
    const val LABEL_FREE = "free"
    const val LABEL_GIFT = "gift"
    const val LABEL_LITE = "lite"
    const val LABEL_PRO = "pro"
    const val LABEL_TEACHER = "teacher"

    /**
     * Ölçüm için plan etiketi: teacher / pro (ücretli Pro ya da Premium) / gift (Pro'yu hediye
     * veriyor: yayın hediyesi, davet ya da kurs Pro'su) / lite / free. Hediyeli Lite abonesi "gift":
     * o an Pro'yu hediye sağlıyor.
     */
    fun analyticsLabel(
        storedPlan: String?,
        planExpiresAt: Long?,
        giftProUntil: Long?,
        isTeacher: Boolean,
        nowMs: Long,
    ): String {
        if (isTeacher) return LABEL_TEACHER
        val subscription = subscriptionPlan(storedPlan, planExpiresAt, nowMs)
        return when {
            rank(subscription) >= rank("Pro") -> LABEL_PRO
            isProPlan(effectivePlan(storedPlan, planExpiresAt, giftProUntil, nowMs)) -> LABEL_GIFT
            rank(subscription) == rank("Lite") -> LABEL_LITE
            else -> LABEL_FREE
        }
    }

    fun analyticsLabel(doc: DocumentSnapshot, isTeacher: Boolean): String =
        analyticsLabel(
            storedPlan = doc.getString("plan"),
            planExpiresAt = doc.getLong("planExpiresAt"),
            giftProUntil = doc.getLong(FIELD_GIFT_PRO_UNTIL),
            isTeacher = isTeacher,
            nowMs = System.currentTimeMillis(),
        )

    /** Hediye sürüyorsa bitiş zamanı (ms), yoksa null. */
    fun giftProUntil(doc: DocumentSnapshot): Long? =
        doc.getLong(FIELD_GIFT_PRO_UNTIL)?.takeIf { it > System.currentTimeMillis() }

    const val FIELD_GIFT_PRO_UNTIL = "giftProUntil"
    /** Hediyenin kaynağı: launch_2026_11 (yayın), davet ödülü ya da "course" (kurs Pro'su). */
    const val FIELD_GIFT_PRO_SOURCE = "giftProSource"

    // Sunucudaki PLAN_RANK ile aynı sıra.
    private fun rank(plan: String): Int = when {
        plan.equals("Premium", ignoreCase = true) -> 3
        plan.equals("Pro", ignoreCase = true) -> 2
        plan.equals("Lite", ignoreCase = true) -> 1
        else -> 0
    }

    /** Pro veya Premium (ikisi de sınırsız enerji ve reklamsızlık verir). */
    fun isPro(doc: DocumentSnapshot): Boolean = isProPlan(effectivePlan(doc))

    /** Plan adı elde varken kullanılır (ör. dokümandan bir kez okunup taşınmışsa). */
    fun isProPlan(plan: String): Boolean =
        plan.equals("Pro", ignoreCase = true) || plan.equals("Premium", ignoreCase = true)
}
