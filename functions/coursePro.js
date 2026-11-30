/**
 * Kurs Pro'su: ortak kursların (`courses/{id}.freePro: true`) öğrencileri, o kursun bir
 * sınıfındayken Play aboneliği olmadan Pro kullanır.
 *
 * NEDEN `plan` DEĞİL `giftProUntil`
 *   İstemci (PlanStatus.effectivePlan) ve sunucu (index.js effectivePlan) iki kaynaktan Pro
 *   sayıyor: abonelik (`plan` + `planExpiresAt`) ve hediye (`giftProUntil` gelecekteyse ve
 *   abonelik Pro'dan düşükse Pro). `plan` alanını abonelik yolları yazıyor (Play doğrulaması,
 *   RTDN, iade taraması); oraya Pro yazsaydık her birine "kurs Pro'sunu silme" koruması
 *   gerekirdi ve Lite abonesinin kendi planı ezilirdi. Hediye alanına o yolların hiçbiri
 *   dokunmuyor, yayındaki uygulama da onu zaten okuyor — yeni sürüm gerekmiyor.
 *
 * NASIL
 *   • Hak: öğrenci hesabı + `users.classId` dolu + sınıf açık (classes.classIsActive) + sınıfın
 *     kursunda `freePro: true` ([courseProEntitlement]).
 *   • Verirken kullanıcının kendi hediyesi (yayın hediyesi, davet ödülü) sunucuya ait
 *     `courseProGrants/{uid}` defterine saklanır; `giftProUntil` = şimdi + [COURSE_PRO_TTL_MS],
 *     `giftProSource` = 'course'. Geri alırken saklanan değer geri yazılır.
 *   • Defterin varlığı tek işarettir: kurs Pro'su sürerken gelen hediye uzatmaları (davet
 *     ödülü, yayın hediyesi) kullanıcı alanına değil deftere yazılır ([ownGiftTarget]).
 *   • Bitiş kayan: her gün reconcileCoursePro hakkı sürenleri yeniler, hakkı bitenlerden geri
 *     alır. Böylece kaçırılmış bir geri alma yolu (ör. öğretmeni silinip kapanan sınıf) en geç
 *     bir günde düzelir; tarama dursa bile Pro en fazla [COURSE_PRO_TTL_MS] sonra kendiliğinden
 *     düşer (sonsuz bedava Pro kalmaz).
 *
 * Saf kararlar burada (test: scripts/test-course-pro.js); Firestore işi [syncCourseProForUser]
 * içinde ve db/admin dışarıdan verilir — tools/kurs/kurs_ogretmeni_ata.js de aynı kodu kullanıyor.
 */
const classes = require('./classes');

const DAY_MS = 24 * 60 * 60 * 1000;
const COURSE_PRO_SOURCE = 'course';
/** Kayan bitiş: tarama her gün yeniliyor, durursa Pro bu kadar sonra kendiliğinden düşer. */
const COURSE_PRO_TTL_MS = 30 * DAY_MS;
/** Kalan süre bunun altındaysa yenilenir (her gün her öğrenciye yazım olmasın). */
const COURSE_PRO_RENEW_BELOW_MS = 20 * DAY_MS;
const GRANTS_COLLECTION = 'courseProGrants';
/** Saf kararların "alanı sil" işareti; Firestore katmanı FieldValue.delete()'e çevirir. */
const DELETE = Symbol('delete');

function isFreeProCourse(course) {
  return !!course && course.freePro === true;
}

function classIdOf(user) {
  return user && typeof user.classId === 'string' && user.classId ? user.classId : null;
}

/**
 * Öğrenci şu an kurs Pro'sunu hak ediyor mu.
 * @param course Sınıfın kursunun (`classData.courseId`) dokümanı.
 * @returns `{ classId, courseId }` ya da null.
 */
function courseProEntitlement(user, classData, course) {
  if (!user || !classes.isStudentAccount(user)) return null;
  const classId = classIdOf(user);
  if (!classId || !classes.classIsActive(classData)) return null;
  const courseId = classData.courseId || null;
  if (!courseId || !isFreeProCourse(course)) return null;
  return { classId, courseId };
}

function numOrNull(v) {
  const n = Number(v);
  return Number.isFinite(n) && n > 0 ? n : null;
}

/**
 * Yapılacak yazımlar.
 * @param user `users/{uid}` (yoksa null), @param ledger `courseProGrants/{uid}` (yoksa null)
 * @returns `{ action: 'none'|'grant'|'renew'|'revoke', user: yama|null, ledger: nesne|'delete'|null }`
 *   Yamadaki [DELETE] alanı silmek demek. `ledger` nesneyse merge ile yazılır.
 */
function courseProPlan({ user, ledger, entitlement, nowMs }) {
  if (!user) {
    return ledger ? { action: 'revoke', user: null, ledger: 'delete' } : { action: 'none', user: null, ledger: null };
  }
  const coursePatch = { giftProUntil: nowMs + COURSE_PRO_TTL_MS, giftProSource: COURSE_PRO_SOURCE };

  if (entitlement && !ledger) {
    // Alandaki değer zaten kursunsa (defter elle silinmiş) kendi hediyesi sayılmaz.
    const current = user.giftProSource === COURSE_PRO_SOURCE ? null : user;
    return {
      action: 'grant',
      user: coursePatch,
      ledger: {
        courseId: entitlement.courseId,
        classId: entitlement.classId,
        ownGiftProUntil: current ? numOrNull(current.giftProUntil) : null,
        ownGiftProSource: current && typeof current.giftProSource === 'string' ? current.giftProSource : null,
        grantedAtMs: nowMs,
        renewedAtMs: nowMs,
      },
    };
  }

  if (entitlement && ledger) {
    const until = numOrNull(user.giftProUntil) || 0;
    const stale = until < nowMs + COURSE_PRO_RENEW_BELOW_MS
      || user.giftProSource !== COURSE_PRO_SOURCE
      || ledger.courseId !== entitlement.courseId
      || ledger.classId !== entitlement.classId;
    if (!stale) return { action: 'none', user: null, ledger: null };
    // Alanı başka bir yazım (ör. bu modülden önceki davet ödülü kodu) değiştirmişse o hediye kaybolmasın.
    const foreign = user.giftProSource !== COURSE_PRO_SOURCE && until > (numOrNull(ledger.ownGiftProUntil) || 0);
    return {
      action: 'renew',
      user: coursePatch,
      ledger: {
        courseId: entitlement.courseId,
        classId: entitlement.classId,
        renewedAtMs: nowMs,
        ...(foreign ? { ownGiftProUntil: until, ownGiftProSource: user.giftProSource || null } : {}),
      },
    };
  }

  if (!entitlement && ledger) {
    let restoreUntil = numOrNull(ledger.ownGiftProUntil);
    let restoreSource = typeof ledger.ownGiftProSource === 'string' ? ledger.ownGiftProSource : null;
    // Alanı başkası yazmışsa (kaynak 'course' değil) ve daha ileriyse o değer korunur.
    const current = numOrNull(user.giftProUntil);
    if (user.giftProSource !== COURSE_PRO_SOURCE && current && current > (restoreUntil || 0)) {
      restoreUntil = current;
      restoreSource = typeof user.giftProSource === 'string' ? user.giftProSource : null;
    }
    return {
      action: 'revoke',
      user: {
        giftProUntil: restoreUntil == null ? DELETE : restoreUntil,
        giftProSource: restoreSource == null ? DELETE : restoreSource,
      },
      ledger: 'delete',
    };
  }

  return { action: 'none', user: null, ledger: null };
}

/**
 * Hediye uzatan yazımlar (davet ödülü, yayın hediyesi) için: kurs Pro'su sürüyorsa kendi
 * hediye defterde durur, uzatma oraya yazılmalı.
 * @returns `{ inLedger, until }` — `until` uzatmanın tabanı (kendi hediyesinin bitişi).
 */
function ownGiftTarget(user, ledger) {
  if (ledger) return { inLedger: true, until: numOrNull(ledger.ownGiftProUntil) };
  return { inLedger: false, until: numOrNull(user && user.giftProUntil) };
}

function toFirestorePatch(patch, admin) {
  const out = {};
  Object.keys(patch).forEach((k) => {
    out[k] = patch[k] === DELETE ? admin.firestore.FieldValue.delete() : patch[k];
  });
  return out;
}

/**
 * Tek öğrencinin kurs Pro'sunu güncel duruma getirir (ver / yenile / geri al / hiçbir şey).
 * İdempotent; her çağrı yerinde (sınıfa katılma, ayrılma, sınıf silme, kurs bayrağı, günlük
 * tarama) aynı fonksiyon. Transaction: aynı anda gelen davet ödülüyle yarışmaz.
 */
async function syncCourseProForUser({ db, admin, uid, nowMs = Date.now() }) {
  const userRef = db.collection('users').doc(uid);
  const ledgerRef = db.collection(GRANTS_COLLECTION).doc(uid);
  return db.runTransaction(async (tx) => {
    const [userSnap, ledgerSnap] = await Promise.all([tx.get(userRef), tx.get(ledgerRef)]);
    const user = userSnap.exists ? userSnap.data() : null;
    const ledger = ledgerSnap.exists ? ledgerSnap.data() : null;
    let classData = null;
    let course = null;
    const classId = classIdOf(user);
    if (classId && classes.isStudentAccount(user)) {
      const classSnap = await tx.get(db.collection('classes').doc(classId));
      classData = classSnap.exists ? classSnap.data() : null;
      if (classData && classData.courseId) {
        const courseSnap = await tx.get(db.collection('courses').doc(classData.courseId));
        course = courseSnap.exists ? courseSnap.data() : null;
      }
    }
    const entitlement = courseProEntitlement(user, classData, course);
    const plan = courseProPlan({ user, ledger, entitlement, nowMs });
    if (plan.user) tx.update(userRef, toFirestorePatch(plan.user, admin));
    if (plan.ledger === 'delete') tx.delete(ledgerRef);
    else if (plan.ledger) tx.set(ledgerRef, plan.ledger, { merge: true });
    return {
      uid,
      action: plan.action,
      courseId: entitlement ? entitlement.courseId : (ledger && ledger.courseId) || null,
    };
  });
}

/**
 * Bir kursun kurs Pro'suyla ilgili öğrencileri: kursun bir sınıfında görünenler (users.courseId
 * öğrencide sınıfın kursu; öğretmenler classId olmadığı için ayıklanıyor) ve defterinde bu kurs
 * yazanlar (çıkmış ama henüz geri alınmamış olabilir).
 */
async function courseProCandidates(db, courseId) {
  const [usersSnap, grantsSnap] = await Promise.all([
    db.collection('users').where('courseId', '==', courseId).get(),
    db.collection(GRANTS_COLLECTION).where('courseId', '==', courseId).get(),
  ]);
  const uids = new Set();
  usersSnap.docs.forEach((d) => { if (classIdOf(d.data()) && classes.isStudentAccount(d.data())) uids.add(d.id); });
  grantsSnap.docs.forEach((d) => uids.add(d.id));
  return [...uids];
}

/**
 * Günlük tarama: bayraklı kursların öğrencilerini ve defterdeki herkesi senkronlar.
 * Hata veren öğrenci taramayı durdurmaz; ertesi gün yeniden denenir.
 */
async function runCourseProReconcile({ db, admin, nowMs = Date.now() }) {
  const counts = { grant: 0, renew: 0, revoke: 0, none: 0, errors: 0 };
  const coursesSnap = await db.collection('courses').where('freePro', '==', true).get();
  const uids = new Set();
  for (const c of coursesSnap.docs) {
    (await courseProCandidates(db, c.id)).forEach((u) => uids.add(u));
  }
  (await db.collection(GRANTS_COLLECTION).get()).docs.forEach((d) => uids.add(d.id));
  for (const uid of uids) {
    try {
      const r = await syncCourseProForUser({ db, admin, uid, nowMs });
      counts[r.action] = (counts[r.action] || 0) + 1;
    } catch (e) {
      counts.errors++;
      console.error('coursePro: senkronlanamadı', { uid, error: e.message });
    }
  }
  return { courses: coursesSnap.size, users: uids.size, ...counts };
}

module.exports = {
  COURSE_PRO_SOURCE,
  COURSE_PRO_TTL_MS,
  COURSE_PRO_RENEW_BELOW_MS,
  GRANTS_COLLECTION,
  DELETE,
  isFreeProCourse,
  courseProEntitlement,
  courseProPlan,
  ownGiftTarget,
  syncCourseProForUser,
  courseProCandidates,
  runCourseProReconcile,
};
