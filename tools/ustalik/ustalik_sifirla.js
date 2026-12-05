// Bir hesabın YALNIZ ustalık ve lig verilerini siler: users/{uid}/masteryProgress/* belgeleri.
// Ünite ilerlemesi, toplam ustalık kupası ve lig (eski ortak `league`, yeni ünite başına alan)
// hepsi bu alt koleksiyonda; başka koleksiyona dokunulmaz (ders ilerlemesi, kupa yolu, altın kalır).
//
// Kullanım:
//   node tools/ustalik/ustalik_sifirla.js <kullaniciAdi>          (kuru çalışma: silinecekleri listeler)
//   node tools/ustalik/ustalik_sifirla.js <kullaniciAdi> --yaz    (siler)

const path = require('path');
const { fail, openFirestore, normalizeName, usersByName } = require(path.join('..', 'kurs', 'ortak.js'));

const COLLECTION = 'masteryProgress';

async function main() {
  const args = process.argv.slice(2);
  const write = args.includes('--yaz');
  const name = args.find((a) => !a.startsWith('--'));
  if (!name) fail('Kullanıcı adı ver: node tools/ustalik/ustalik_sifirla.js <kullaniciAdi> [--yaz]');

  const { db } = openFirestore();
  // Kullanıcı adı bazı hesaplarda `userId`, bazılarında yalnız `name` alanında.
  let matches = (await usersByName(db)).get(normalizeName(name)) || [];
  if (matches.length === 0) {
    const all = await db.collection('users').get();
    matches = all.docs.filter((d) => normalizeName(d.get('name')) === normalizeName(name));
  }
  if (matches.length === 0) fail(`"${name}" kullanıcı adında hesap yok.`);
  if (matches.length > 1) fail(`"${name}" adında ${matches.length} hesap var: ${matches.map((d) => d.id).join(', ')}`);

  const user = matches[0];
  console.log(`Hesap: ${user.get('userId')}  uid=${user.id}`);
  const snap = await user.ref.collection(COLLECTION).get();
  if (snap.empty) {
    console.log('Ustalık belgesi yok; silinecek bir şey yok.');
    return;
  }
  snap.docs.forEach((d) => console.log(`  ${d.ref.path}  [${Object.keys(d.data()).sort().join(', ')}]`));
  console.log(`${snap.size} belge.`);

  if (!write) {
    console.log('Kuru çalışma: hiçbir şey silinmedi. Silmek için --yaz ekle.');
    return;
  }
  const batch = db.batch();
  snap.docs.forEach((d) => batch.delete(d.ref));
  await batch.commit();
  console.log(`Silindi: ${snap.size} belge.`);
}

main().catch((e) => fail(e.stack || String(e)));
