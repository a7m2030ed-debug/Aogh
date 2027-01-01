// يتحقق من نصوص Adhkar.kt مقابل مراجع مستقلة، بمقارنة الرسم دون تشكيل:
//   • الآيات مقابل نص المصحف (حفص)
//   • الأدعية مقابل حصن المسلم والكتب الستة، ويطبع أين وُجد كل نص ليُقارن بالتخريج المكتوب
//   • ما بين « » و ﴿ ﴾ في الإرشادات
// الاستعمال (من مجلد tools):
//   npm install --no-save @quran.ws/text@1 @kazishariar/hisnul-muslim-data@1 @kazishariar/morning-evening-adhkar-data@1 \
//     sahih-al-bukhari sahih-muslim sunan-abi-dawud jami-al-tirmidhi sunan-al-nasai sunan-ibn-majah
//   node verify_adhkar.mjs [مجلد node_modules]
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const modules = process.argv[2] ?? path.join(here, 'node_modules');
const read = (p) => fs.readFileSync(path.join(modules, p));
const json = (p) => JSON.parse(p.endsWith('.gz') ? zlib.gunzipSync(read(p)) : read(p));
const core = path.join(here, '../core/src/main/kotlin/app/rafeeq/core');

// الهمزات والألفات والتاء المربوطة تُسوّى، فالمراجع تختلف في كتابتها لا في لفظها.
const skeleton = (s) => s.normalize('NFKC')
  .replace(/[\u0610-\u061A\u064B-\u065F\u0670\u06D6-\u06ED\u0640\u08D3-\u08FF\u200e\u200f]/g, '')
  .replace(/صلي? ?الله عليه وسلم|صلى الله عليه وسلم|ﷺ/g, ' ').replace(/\([^)]*\)/g, ' ')
  .replace(/[أإآٱ]/g, 'ا').replace(/[ىی]/g, 'ي').replace(/[ؤئء]/g, '').replace(/ة/g, 'ه')
  .replace(/[^\u0621-\u064A ]/g, ' ').replace(/السماوات/g, 'السموات').replace(/\s+/g, ' ').trim();
// يُتجاهل الفرق في واو العطف والمسافات بين الكلمات: «وَ اجعل» و«واجعل».
const squash = (s) => skeleton(s).replace(/ /g, '');

const book = (name, pkg, file) => [name, json(`${pkg}/data/${file}.json.gz`).hadiths.map((h) => squash(h.arabic)).join('|')];
const BOOKS = [
  ['حصن المسلم', [
    ...json('@kazishariar/hisnul-muslim-data/data.json').data,
    ...json('@kazishariar/morning-evening-adhkar-data/data.json').data,
  ].map((r) => squash(r.arabic)).join('|')],
  book('البخاري', 'sahih-al-bukhari', 'bukhari'),
  book('مسلم', 'sahih-muslim', 'muslim'),
  book('أبو داود', 'sunan-abi-dawud', 'dawud'),
  book('الترمذي', 'jami-al-tirmidhi', 'tirmidhi'),
  book('النسائي', 'sunan-al-nasai', 'nasai'),
  book('ابن ماجه', 'sunan-ibn-majah', 'majah'),
];
const QURAN = [['المصحف', json('@quran.ws/text/data/hafs.json').rasm_imlai.map((w) => squash(w ?? '')).join('')]];
// ما بين القوسين تنبيه للقارئ أو شكّ من الراوي، فيُفحص ما قبله وما بعده كلٌّ على حدة.
const where = (text, refs) => {
  const parts = text.split(/\([^)]*\)/).map(squash).filter(Boolean);
  return refs.filter(([, body]) => parts.every((p) => body.includes(p))).map(([name]) => name);
};

const adhkar = fs.readFileSync(path.join(core, 'Adhkar.kt'), 'utf8');
const phrases = fs.readFileSync(path.join(core, 'Phrases.kt'), 'utf8');
// نصوص مخرّجها خارج هذه الكتب، رُوجعت في مصدرها.
const CHECKED_BY_HAND = { duha_istighfar: 'الأدب المفرد ٦١٩' };
let missing = 0;
const report = (label, text, refs, claim) => {
  const found = where(text, refs);
  if (CHECKED_BY_HAND[label]) found.push(CHECKED_BY_HAND[label]);
  if (!found.length) missing++;
  console.log(`${found.length ? '✓' : '✗'} ${label} — ${claim}  ⇐  ${found.join('، ') || 'لم يُوجد: ' + text}`);
};
for (const m of adhkar.matchAll(/^\s+d\("([^"]+)", "([^"]+)", "([^"]+)"(.*)\)$/gm)) {
  report(m[1], m[2], m[4].includes('quran = true') ? QURAN : BOOKS, m[3]);
}
for (const text of [adhkar, phrases]) {
  for (const m of text.matchAll(/«([^»]{12,})»/g)) for (const part of m[1].split('…')) if (part.trim()) report('اقتباس', part, BOOKS, part.trim());
  for (const m of text.matchAll(/﴿([^﴾]+)﴾/g)) report('آية', m[1], QURAN, m[1]);
}
console.log(missing ? `\n${missing} نص لم يُوجد في المراجع بلفظه.` : '\nكل النصوص موجودة في المراجع بلفظها.');
process.exitCode = missing ? 1 : 0;
