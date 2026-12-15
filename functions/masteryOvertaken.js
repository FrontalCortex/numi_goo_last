'use strict';

/**
 * USTALIK "SENİ GEÇTİ" BİLDİRİMİ — karar ve metin (yan etkisiz).
 *
 * AKIŞ
 *   İstemci uygulama arka plana geçerken, kullanıcının en son oynadığı Ustalık ünitesinde bir
 *   rakibin onu İLK geçeceği anı hesaplıyor (MasteryNudge.kt) ve `users/{uid}/notifyHints/mastery`
 *   belgesine yazıyor: atMs, rivalName, tier, rankAfter, unitId, writtenAtMs. Saatlik tarama
 *   (`sendMasteryOvertakenNotices`, index.js) anı gelmiş ipuçlarını burada karar veriyor.
 *
 * ÇOK ÖNEMLİ: çocuk rakiplerin gerçek oyuncu olmadığını bilmemeli. Metinde rakip yalnızca adıyla
 * anılıyor; kullanıcıya görünen hiçbir yerde başka bir ayrım yok.
 */

const { normalizeOffset, localHourOf } = require('./notifications');

/** Bildirim yalnızca yerel bu saatler arasında gider (dahil–dışında): okul sonrası, sessiz saatten önce. */
const MASTERY_NOTICE_LOCAL_HOURS = { from: 15, to: 21 };

/** İpucu anı bu kadar eskiyse vazgeçilir: "seni geçti" haberi 48 saat sonra anlamsız. */
const MASTERY_NOTICE_MAX_AGE_MS = 48 * 60 * 60 * 1000;

/** Kayan 7 günde en fazla kaç "seni geçti" bildirimi. */
const MASTERY_NOTICE_WEEKLY_MAX = 2;

const WEEK_MS = 7 * 24 * 60 * 60 * 1000;

/** Lig adları — uygulamanın strings dosyalarındaki `ui_lig_*` ile aynı (tr/en/in/ar). */
const TIER_NAMES = {
  bronze: { tr: 'Bronz Lig', en: 'Bronze League', id: 'Liga Perunggu', ar: 'دوري البرونز' },
  silver: { tr: 'Gümüş Lig', en: 'Silver League', id: 'Liga Perak', ar: 'الدوري الفضي' },
  gold: { tr: 'Altın Lig', en: 'Gold League', id: 'Liga Emas', ar: 'الدوري الذهبي' },
  sapphire: { tr: 'Safir Lig', en: 'Sapphire League', id: 'Liga Safir', ar: 'دوري الياقوت الأزرق' },
  ruby: { tr: 'Yakut Lig', en: 'Ruby League', id: 'Liga Rubi', ar: 'دوري الياقوت الأحمر' },
  diamond: { tr: 'Elmas Lig', en: 'Diamond League', id: 'Liga Berlian', ar: 'دوري الماس' },
};

/** İstemciden gelen ad: denetimsiz metin olduğu için kısaltılıp kontrol karakterleri atılıyor. */
function cleanRivalName(raw) {
  if (typeof raw !== 'string') return '';
  return raw.replace(/[\u0000-\u001f\u007f]/g, '').trim().slice(0, 30);
}

/** `ledger.masteryOvertakenSent` (ms listesi) içinden son 7 günde gönderilenler. */
function recentMasterySends(list, nowMs) {
  if (!Array.isArray(list)) return [];
  return list.map(Number).filter((t) => Number.isFinite(t) && t > nowMs - WEEK_MS && t <= nowMs);
}

/**
 * Bu ipucu için bildirim gönderilmeli mi.
 *
 * @param hint   `notifyHints/mastery` verisi.
 * @param ctx    { utcOffsetMinutes, lastSeenMs (seri belgesi, yoksa null), sentMs (ledger listesi) }
 * @returns `{ send: true, text, textEn, textId, textAr, data }` ya da `{ send: false, reason }`.
 *   `reason: 'wait'` sonraki taramada yeniden değerlendirilir; diğerleri kalıcı ret.
 */
function masteryOvertakenDecision(hint, ctx, nowMs) {
  const h = hint || {};
  const c = ctx || {};
  const atMs = Number(h.atMs);
  if (!Number.isFinite(atMs) || atMs <= 0) return { send: false, reason: 'bad_hint' };
  if (atMs > nowMs) return { send: false, reason: 'not_yet' };
  if (atMs <= nowMs - MASTERY_NOTICE_MAX_AGE_MS) return { send: false, reason: 'expired' };
  if (Number(h.sentForAtMs) === atMs) return { send: false, reason: 'already_sent' };

  const rival = cleanRivalName(h.rivalName);
  const unitId = typeof h.unitId === 'string' ? h.unitId.slice(0, 64) : '';
  const tier = TIER_NAMES[h.tier] ? h.tier : null;
  const rank = Math.trunc(Number(h.rankAfter));
  if (!rival || !unitId || !tier || !Number.isFinite(rank) || rank < 2 || rank > 20) {
    return { send: false, reason: 'bad_hint' };
  }

  // Geçildikten sonra uygulamayı açmışsa "seni geçti" artık güncel değil (açıp oynamış olabilir).
  if (c.lastSeenMs != null && c.lastSeenMs > atMs) return { send: false, reason: 'seen' };

  if (recentMasterySends(c.sentMs, nowMs).length >= MASTERY_NOTICE_WEEKLY_MAX) {
    return { send: false, reason: 'weekly_max' };
  }

  const offset = normalizeOffset(c.utcOffsetMinutes);
  if (offset === null) return { send: false, reason: 'no_offset' };
  const localHour = localHourOf(nowMs, offset);
  if (localHour < MASTERY_NOTICE_LOCAL_HOURS.from || localHour >= MASTERY_NOTICE_LOCAL_HOURS.to) {
    return { send: false, reason: 'wait' };
  }

  const names = TIER_NAMES[tier];
  return {
    send: true,
    text: {
      title: `${rival} seni geçti! 😮`,
      body: `${names.tr}'de ${rank}. sıraya düştün. Yerini geri almak için 1 tur yeter.`,
    },
    textEn: {
      title: `${rival} passed you! 😮`,
      body: `You dropped to #${rank} in the ${names.en}. One round is enough to take your spot back.`,
    },
    textId: {
      title: `${rival} menyalipmu! 😮`,
      body: `Kamu turun ke peringkat ${rank} di ${names.id}. Satu ronde cukup untuk merebut tempatmu kembali.`,
    },
    textAr: {
      title: `${rival} تخطّاك! 😮`,
      body: `نزلت إلى المركز ${rank} في ${names.ar}. جولة واحدة تكفي لاستعادة مكانك.`,
    },
    data: { unitId },
  };
}

module.exports = {
  MASTERY_NOTICE_LOCAL_HOURS,
  MASTERY_NOTICE_MAX_AGE_MS,
  MASTERY_NOTICE_WEEKLY_MAX,
  TIER_NAMES,
  cleanRivalName,
  recentMasterySends,
  masteryOvertakenDecision,
};
