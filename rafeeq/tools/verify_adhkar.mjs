// يراجع نصوص Adhkar.kt وPhrases.kt على مراجع مستقلة:
//   ١. النص موجود بحروفه في المرجع: الآيات في المصحف، والأدعية في الكتب الستة أو حصن المسلم.
//   ٢. إذا ذُكر رقم حديث فالنص في ذلك الحديث نفسه، وفي السنن لا يُقبل ما ضعّفه الألباني، ويطابق حكمُه ما كُتب.
//   ٣. لا يخالف التشكيل تشكيل المرجع.
//   ٤. ما بين « » و ﴿ ﴾ في الإرشادات موجود بلفظه.
// الاستعمال، في مجلد مؤقت خارج المستودع:
//   npm install --no-save @kazishariar/hisnul-muslim-data@1 @kazishariar/morning-evening-adhkar-data@1
//   for b in bukhari muslim abudawud tirmidhi nasai ibnmajah; do
//     curl -O https://raw.githubusercontent.com/fawazahmed0/hadith-api/1/editions/ara-$b.json; done
//   curl -O https://raw.githubusercontent.com/fawazahmed0/quran-api/1/editions/ara-quransimple.json
//   node verify_adhkar.mjs <node_modules> <مجلد ملفات ara-*.json>
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const [modules, editions] = process.argv.slice(2);
if (!editions) { console.error('الاستعمال: node verify_adhkar.mjs <node_modules> <مجلد ara-*.json>'); process.exit(2); }
const json = (...p) => JSON.parse(fs.readFileSync(path.join(...p), 'utf8'));
const core = path.join(path.dirname(fileURLToPath(import.meta.url)), '../core/src/main/kotlin/app/rafeeq/core');

// كل حرف مع حركاته. الهمزات والألفات والتاء المربوطة تُسوّى، فالمراجع تختلف في رسمها لا في لفظها.
const MAP = { أ: 'ا', إ: 'ا', آ: 'ا', ٱ: 'ا', ى: 'ي', ی: 'ي', ة: 'ه', ؤ: '', ئ: '', ء: '' };
const letters = (s) => {
  const out = [];
  s = s.normalize('NFC').replace(/صل[يى] ?الله عليه وسلم|ﷺ/g, ' ').replace(/\([^)]*\)/g, ' ')
    .replace(/السَّمَاوَات/g, 'السَّمَوَات').replace(/السماوات/g, 'السموات').replace(/السَّمَٰوَات/g, 'السَّمَوَات')
    .replace(/نَحْيَى/g, 'نَحْيَا');
  let skip = false;
  for (const ch of s) {
    if (/[\u064B-\u0652]/.test(ch)) { if (!skip && out.length) out[out.length - 1].m += ch; continue; }
    if (!/[\u0621-\u063A\u0641-\u064Aٱی]/.test(ch)) continue;
    const c = MAP[ch] ?? ch;
    skip = c === '';
    if (!skip) out.push({ c, m: '' });
  }
  return out;
};
const key = (ls) => ls.map((l) => l.c).join('');
const index = (text) => { const ls = letters(text); return { ls, k: key(ls) }; };
// ما بين القوسين تنبيه للقارئ أو شكّ من الراوي، فيُفحص ما قبله وما بعده كلٌّ على حدة.
const parts = (text) => text.split(/\([^)]*\)/).map(letters).filter((l) => l.length);

const NAMES = { 'صحيح البخاري': 'bukhari', 'صحيح مسلم': 'muslim', 'سنن أبي داود': 'abudawud', 'سنن الترمذي': 'tirmidhi', 'سنن النسائي': 'nasai', 'سنن ابن ماجه': 'ibnmajah' };
// ترقيم صحيح مسلم المشهور (عبد الباقي) هو الجزء الصحيح من arabicnumber، وما خلا منه يُحصر بين جاريه.
const muslimNumbers = (all, i) => {
  const at = (j) => all[j]?.arabicnumber && Math.floor(Number(all[j].arabicnumber));
  let a = i, b = i;
  while (a > 0 && !at(a)) a--;
  while (b < all.length - 1 && !at(b)) b++;
  return [at(a), at(b)];
};
const BOOKS = Object.entries(NAMES).map(([name, file]) => ({
  name,
  hadiths: json(editions, `ara-${file}.json`).hadiths.map((h, i, all) => ({
    numbers: file === 'muslim' ? muslimNumbers(all, i) : [h.hadithnumber, h.hadithnumber],
    albani: h.grades.find((g) => g.name === 'Al-Albani')?.grade, ...index(h.text),
  })),
}));
const HISN = [
  ...json(modules, '@kazishariar/hisnul-muslim-data/data.json').data,
  ...json(modules, '@kazishariar/morning-evening-adhkar-data/data.json').data,
].map((r) => index(r.arabic));
const MUSHAF = index(json(editions, 'ara-quransimple.json').quran.map((a) => a.text).join(' '));

// مخرّجة خارج هذه المراجع، رُوجعت في مصدرها.
const QUOTES_BY_HAND = ['ثلاث دعوات لا تُردّ', 'لم يمنعه من دخول الجنة إلا أن يموت', 'فأنا الزعيم لآخذنّ بيده'];
const BY_HAND = { duha_istighfar: 'الأدب المفرد ٦١٩', rad: 'الأدب المفرد ٧٢٣', raditu: 'السلسلة الصحيحة ٢٦٨٦' };
// صيغ مأخوذة من معنى الحديث المذكور لا من حروفه، ومعها ما يُبحث عنه فيه.
const FROM_MEANING = {
  barik_lah: 'فليدعُ له بالبركة', bismillah_home: 'فذكر الله عند دخوله',
  takbir34: 'تكبرا أربعا وثلاثين', safar_takbir: 'كبر ثلاثا',
};
// يقطعها الراوي في الأصل بكلام؛ يُفحص ما قبل هذا الموضع وما بعده كلٌّ على حدة في الحديث نفسه.
const CUT_AT = { amsayna_mulk: 'لَهُ الْمُلْكُ', afw_afiyah: 'عَوْرَاتِي', afini: 'اللَّهُمَّ إِنِّي أَعُوذُ بِكَ مِنَ الْكُفْرِ' };
// لفظها الكامل في حصن المسلم.
const IN_HISN = {
  asbahna_mulk: 'في الحديث: وإذا أصبح قال ذلك أيضًا', sayyiban: 'في بعض نسخ البخاري: اللهم صيبًا نافعًا',
  tahlil: 'الحديث ٢٦٩٣ ساقط من بيانات hadith-api، ورُوجع في حزمة sahih-muslim',
};

const latin = (s) => s.replace(/[٠-٩]/g, (d) => '٠١٢٣٤٥٦٧٨٩'.indexOf(d));
const has = (text, doc) => parts(text).every((p) => doc.k.includes(key(p)));
const problems = [];
const fail = (label, why) => { problems.push(`${label}: ${why}`); return `✗ ${why}`; };

const VOWELS = /[\u064B-\u0650\u0652]/g;
function vowelConflicts(text, doc) {
  const out = [];
  for (const p of parts(text)) {
    const at = doc.k.indexOf(key(p));
    if (at < 0) continue;
    for (let i = 0; i < p.length; i++) {
      const a = p[i].m, b = doc.ls[at + i].m;
      const va = (a.match(VOWELS) ?? []).join(''), vb = (b.match(VOWELS) ?? []).join('');
      const word = (ls, o) => ls.slice(Math.max(0, o - 5), o + 4).map((l) => l.c + l.m).join('');
      if ((va && vb && va !== vb) || (va && vb && a.includes('\u0651') !== b.includes('\u0651')))
        out.push(`${word(p, i)} ≠ ${word(doc.ls, at + i)}`);
    }
  }
  return out;
}

const adhkar = fs.readFileSync(path.join(core, 'Adhkar.kt'), 'utf8');
const phrases = fs.readFileSync(path.join(core, 'Phrases.kt'), 'utf8');
const vowels = [];
for (const [, id, text, source, rest] of adhkar.matchAll(/^\s+d\("([^"]+)", "([^"]+)", "([^"]+)"(.*)\)$/gm)) {
  const notes = [];
  let doc;
  const cut = CUT_AT[id] ? text.replace(CUT_AT[id], `()${CUT_AT[id]}`) : text;
  if (rest.includes('quran = true')) {
    doc = parts(text).every((p) => MUSHAF.k.includes(key(p))) ? MUSHAF : undefined;
    notes.push(doc ? 'المصحف' : fail(id, 'ليس في المصحف بلفظه'));
  } else {
    const cite = Object.keys(NAMES).map((name) => [name, source.match(new RegExp(`^${name} ([٠-٩]+)`))]).find(([, m]) => m);
    if (cite) {
      const [name, m] = cite, n = Number(latin(m[1]));
      const same = BOOKS.find((b) => b.name === name).hadiths.filter((h) => h.numbers[0] <= n && n <= h.numbers[1]);
      doc = same.find((h) => has(cut, h));
      if (FROM_MEANING[id]) notes.push(same.some((h) => has(FROM_MEANING[id], h)) ? `من معنى: ${FROM_MEANING[id]}` : fail(id, `المعنى ليس في ${name} ${n}`));
      else if (!doc && IN_HISN[id]) notes.push((doc = HISN.find((h) => has(text, h))) ? `اللفظ كاملًا في حصن المسلم (${IN_HISN[id]})` : fail(id, 'ليس في حصن المسلم'));
      else notes.push(doc ? 'النص في الحديث نفسه' : fail(id, `ليس بلفظه في ${name} ${n}`));
      if (!name.startsWith('صحيح')) {
        const grade = (doc?.albani ?? same[0]?.albani) ?? '';
        const claimed = source.includes('وصححه الألباني') ? 'Sahih' : source.includes('وحسّنه الألباني') ? 'Hasan' : '?';
        const ok = !/Daif|Munkar|Mawdu|Shadh/i.test(grade) && grade.startsWith(claimed);
        notes.push(ok ? `الألباني: ${grade}` : fail(id, `المكتوب ${claimed} وحكم الألباني «${grade}»`));
      }
    } else {
      doc = HISN.find((h) => has(text, h)) ?? BOOKS.flatMap((b) => b.hadiths).find((h) => has(text, h));
      if (doc) notes.push('اللفظ في حصن المسلم أو الكتب الستة');
      if (BY_HAND[id]) notes.push(`رُوجع: ${BY_HAND[id]}`);
      if (!notes.length) notes.push(fail(id, 'لم يُوجد في المراجع'));
    }
  }
  if (doc) for (const c of vowelConflicts(cut, doc)) vowels.push(`${id}: ${c}`);
  console.log(`${id} — ${source} ⇐ ${notes.join('، ')}`);
}
for (const text of [adhkar, phrases]) {
  for (const [, quote] of text.matchAll(/«([^»]{12,})»/g)) for (const part of quote.split('…')) if (part.trim()) {
    if (QUOTES_BY_HAND.some((q) => part.startsWith(q))) { console.log(`«${part}» ⇐ رُوجع في مصدره المذكور`); continue; }
    const where = [...BOOKS.filter((b) => b.hadiths.some((h) => has(part, h))).map((b) => b.name), ...(HISN.some((h) => has(part, h)) ? ['حصن المسلم'] : [])];
    console.log(`«${part}» ⇐ ${where.join('، ') || fail('اقتباس', part)}`);
  }
  for (const [, aya] of text.matchAll(/﴿([^﴾$]+)﴾/g)) console.log(`﴿${aya}﴾ ⇐ ${has(aya, MUSHAF) ? 'المصحف' : fail('آية', aya)}`);
}
console.log(vowels.length ? `\nاختلافات تشكيل تُراجع يدويًا (${vowels.length}):\n${vowels.join('\n')}` : '\nلا اختلاف في التشكيل.');
console.log(problems.length ? `\n${problems.length} مشكلة:\n${problems.join('\n')}` : '\nكل نص في مصدره المذكور، ولا ضعيف فيها.');
process.exitCode = problems.length ? 1 : 0;
