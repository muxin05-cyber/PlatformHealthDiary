/* check-json-encoding.mjs — почему JSON «портится» при импорте в конструкторе.

   Запуск:
     node tools/check-json-encoding.mjs "путь/к/файлу.json"

   Что делает: повторяет ровно ту логику, которую применяет окно «Импорт»
   (`decodeBytes` в js/builder-medical-methodology.js): BOM → UTF-8/UTF-16,
   строгий UTF-8, при невалидном UTF-8 — Windows-1251. Дополнительно проверяет,
   не испорчена ли кодировка внутри самого файла (двойное перекодирование).
   Ничего не меняет и не пишет. Зависимостей нет, Node 18+.

   Коды выхода: 0 — кодировка в порядке, 1 — проблема, 2 — неверный вызов. */
import { readFileSync } from 'node:fs';

const file = process.argv[2];
if (!file) {
  console.error('Укажите путь к файлу: node tools/check-json-encoding.mjs "опрос.json"');
  process.exit(2);
}

const bytes = new Uint8Array(readFileSync(file));
const hex = i => bytes[i].toString(16).toUpperCase().padStart(2, '0');

/* ---------- как decodeBytes() в окне «Импорт» ---------- */
const starts = (...sig) => sig.every((b, i) => bytes[i] === b);
const utf8Strict = (buffer) => { try { return new TextDecoder('utf-8', { fatal: true }).decode(buffer); } catch { return null; } };
let text = null, encoding = '';
if (starts(0xEF, 0xBB, 0xBF)) { text = new TextDecoder('utf-8').decode(bytes); encoding = 'UTF-8 (BOM)'; }
else if (starts(0xFF, 0xFE)) { text = new TextDecoder('utf-16le').decode(bytes); encoding = 'UTF-16 LE (BOM)'; }
else if (starts(0xFE, 0xFF)) { text = new TextDecoder('utf-16be').decode(bytes); encoding = 'UTF-16 BE (BOM)'; }
else { text = utf8Strict(bytes); if (text != null) encoding = 'UTF-8'; else { text = new TextDecoder('windows-1251').decode(bytes); encoding = 'Windows-1251'; } }

const cyrillic = s => (s.match(/[\u0400-\u04FF]/g) || []).length;

console.log(`Файл:              ${file}`);
console.log(`Размер:            ${bytes.length} байт`);
console.log(`Первые байты:      ${[0, 1, 2, 3].filter(i => i < bytes.length).map(hex).join(' ')}`);
console.log(`«Авто» →            ${encoding}`);
console.log(`Кириллица:         ${cyrillic(text)} символов`);
console.log('\nТекст, который попадёт в окно «Импорт» (первые 240 символов):');
console.log('  ' + text.slice(0, 240).replace(/\s+/g, ' '));

/* ---------- поиск двойного перекодирования ---------- */

/* Таблицы «символ → байт» строим из самих декодеров, чтобы не держать руками
   весь набор Windows-1251/1252. */
function reverseTable(encoding) {
  const map = new Map();
  for (let b = 0; b < 256; b++) {
    const ch = new TextDecoder(encoding).decode(new Uint8Array([b]));
    if (ch && ch !== '\uFFFD' && !map.has(ch)) map.set(ch, b);
  }
  return map;
}
const CP1251 = reverseTable('windows-1251');
const CP1252 = reverseTable('windows-1252');
const toBytes = (source, map) => {
  const out = [];
  for (const ch of source) {
    const cp = ch.codePointAt(0);
    const byte = map === 'raw' ? (cp <= 0xFF ? cp : undefined) : map.get(ch);
    if (byte === undefined) return null;
    out.push(byte);
  }
  return new Uint8Array(out);
};
/* Доля «естественных» символов: ASCII, А–я, Ё/ё. В испорченном тексте много
   џ, Ђ, Ð, Ñ, ¾ и прочего, что в русском JSON не встречается. */
const natural = s => {
  const chars = [...s.replace(/\s/g, '')];
  if (!chars.length) return 1;
  const ok = chars.filter(ch => {
    const cp = ch.codePointAt(0);
    return cp < 0x80 || (cp >= 0x0410 && cp <= 0x044F) || cp === 0x0401 || cp === 0x0451;
  }).length;
  return ok / chars.length;
};

const base = natural(text);
const repairs = [];
for (const [map, label] of [[CP1251, 'UTF-8, прочитанный как Windows-1251'], [CP1252, 'UTF-8, прочитанный как Windows-1252/Latin-1'], ['raw', 'UTF-8, прочитанный как ISO-8859-1']]) {
  const encoded = toBytes(text, map);
  if (!encoded) continue;
  const decoded = utf8Strict(encoded);
  if (decoded && natural(decoded) > base + 0.15) repairs.push({ decoded, label });
}

if (repairs.length) {
  console.log('\nВНИМАНИЕ: испорчена кодировка внутри самого файла — ошибся инструмент,');
  console.log('который создавал или пересохранял файл, а не окно «Импорт».');
  console.log('Выбор кодировки в окне «Импорт» это не починит: неверные символы уже в файле.');
  for (const item of repairs) {
    console.log(`\nВосстановление возможно (${item.label}); первые 240 символов:`);
    console.log('  ' + item.decoded.slice(0, 240).replace(/\s+/g, ' '));
  }
  process.exit(1);
}

let parsed = null, error = null;
try { parsed = JSON.parse(text.replace(/^\uFEFF/, '')); } catch (e) { error = e.message; }
if (error) {
  console.log(`\nКодировка в порядке, но JSON не разбирается: ${error}`);
  const nulShare = (text.match(/\u0000/g) || []).length / Math.max(1, text.length);
  if (nulShare > 0.1) {
    console.log('Файл похож на UTF-16 без BOM (между символами стоят нулевые байты).');
    console.log('Пересохраните его в UTF-8 — иначе ни окно «Импорт», ни другие редакторы его не прочитают.');
  } else if (encoding === 'Windows-1251') {
    console.log('Возможно, это UTF-16 без BOM или другая кодировка: пересохраните файл в UTF-8.');
  }
  process.exit(1);
}

const survey = parsed?.survey ?? parsed;
const questions = Array.isArray(survey) ? survey : survey?.questions;
console.log(`\nКодировка в порядке. Формат: ${parsed?.format ?? '—'} ${parsed?.formatVersion ?? ''}`.trimEnd());
console.log(`Вопросов: ${Array.isArray(questions) ? questions.length : 0}, разделов: ${Array.isArray(survey?.sections) ? survey.sections.length : 0}`);
console.log('Импорт должен показать текст без искажений.');
