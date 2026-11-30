/**
 * Ödeme defteri: her Play siparişini (tek seferlik ürün, abonelik ilk ödemesi ve her
 * yenilemesi) öğrencinin o anki sınıf/kurs/zincirine bağlayan kayıt.
 *
 * NEDEN
 *   Endonezya sempoa zincirleriyle gelir paylaşımı: bir zincirin şubelerindeki öğrencilerin
 *   uygulama içi ödemelerinin NET Play gelirinin %80'i zincire gidiyor. Net tutar yalnızca
 *   Play Console'un aylık Earnings CSV'sinde, sipariş kimliğiyle duruyor; bu defter o
 *   kimliği öğrenciye ve şubeye bağlıyor (rapor: tools/kurs/zincir_gelir_raporu.js).
 *
 * NASIL
 *   `purchasePayments/{orderId}`, create-if-absent: atıf İLK kayıtta sabitlenir, sonraki
 *   senkronlar (aynı sipariş için) hiçbir şeyi ezmez. Öğrenci sonradan sınıftan çıksa da
 *   ödediği dönemin payı o dönemin şubesinde kalır.
 *   Abonelik yenilemesinde Play yeni bir sipariş kimliği üretiyor (`GPA.x..0`, `GPA.x..1`);
 *   RTDN her yenilemede senkronu tetiklediği için her dönem kendi kaydını alıyor.
 *
 * GÜVENLİK
 *   Koleksiyon istemciye kapalı (firestore.rules'taki varsayılan red). Bu yazımın hatası
 *   satın alma/hak verme akışını ASLA bozmamalı: çağıran taraf hatayı yutuyor.
 *
 * Saf kısımlar (baseOrderId, subscriptionOrderId, buildPaymentRecord) testli:
 * scripts/test-purchase-payments.js
 */

/** Yenileme son ekini (`..0`, `..12`) atar: `GPA.1234-...-56789..3` → `GPA.1234-...-56789`. */
function baseOrderId(orderId) {
  const id = typeof orderId === 'string' ? orderId.trim() : '';
  return id.replace(/\.\.\d+$/, '');
}

/**
 * subscriptionsv2 cevabındaki son siparişin kimliği. Üst düzey `latestOrderId` Google'ın
 * yeni sürümlerinde kullanımdan kalkıyor; yerine satır öğelerindeki
 * `latestSuccessfulOrderId` geliyor. İkisi de yoksa null.
 */
function subscriptionOrderId(subscription) {
  if (!subscription) return null;
  const items = Array.isArray(subscription.lineItems) ? subscription.lineItems : [];
  for (let i = items.length - 1; i >= 0; i--) {
    const id = items[i] && items[i].latestSuccessfulOrderId;
    if (typeof id === 'string' && id.trim()) return id.trim();
  }
  const top = subscription.latestOrderId;
  return typeof top === 'string' && top.trim() ? top.trim() : null;
}

/** Kayıt gövdesi (zaman damgası hariç). Kurs/zincir boş olabilir; öyle de yazılır. */
function buildPaymentRecord({ orderId, uid, productId, type, purchaseToken, source }, user, course) {
  const u = user || {};
  const str = (v) => (typeof v === 'string' && v ? v : null);
  return {
    orderId: orderId.trim(),
    baseOrderId: baseOrderId(orderId),
    uid,
    productId: productId || null,
    type,
    purchaseToken: purchaseToken || null,
    classId: str(u.classId),
    courseId: str(u.courseId),
    chainId: str(course && course.chainId),
    source: source || null,
  };
}

/**
 * Kaydı yazar; zaten varsa dokunmaz. Hata FIRLATMAZ (loglar), dönüş yalnızca bilgi içindir.
 * @returns 'created' | 'exists' | 'skipped' | 'error'
 */
async function recordPurchasePayment(db, admin, args) {
  const orderId = typeof (args && args.orderId) === 'string' ? args.orderId.trim() : '';
  if (!orderId || !args.uid) return 'skipped';
  try {
    const userSnap = await db.collection('users').doc(args.uid).get();
    const user = userSnap.exists ? userSnap.data() : null;
    const courseId = user && typeof user.courseId === 'string' && user.courseId ? user.courseId : null;
    const courseSnap = courseId ? await db.collection('courses').doc(courseId).get() : null;
    const course = courseSnap && courseSnap.exists ? courseSnap.data() : null;
    // Belge kimliğinde '/' olamaz; Play kimliklerinde yok ama yine de güvenceye al.
    const ref = db.collection('purchasePayments').doc(orderId.replace(/\//g, '_'));
    await ref.create({
      ...buildPaymentRecord({ ...args, orderId }, user, course),
      recordedAt: admin.firestore.FieldValue.serverTimestamp(),
    });
    return 'created';
  } catch (error) {
    // create() belge varsa ALREADY_EXISTS (gRPC 6) atar: beklenen durum, atıf sabit kalır.
    if (error && (error.code === 6 || error.code === 'already-exists')) return 'exists';
    console.error('Ödeme defteri yazılamadı', { uid: args.uid, orderId, error: error && error.message });
    return 'error';
  }
}

module.exports = { baseOrderId, subscriptionOrderId, buildPaymentRecord, recordPurchasePayment };
