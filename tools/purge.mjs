// Запуск: node tools/purge.mjs tools/purge_list.json
import fs from "fs";
import zlib from "zlib";

const listFile = process.argv[2] || "purge_list.json";
if (!fs.existsSync(listFile)) {
  console.error("Файл со списком удалённого не найден:", listFile);
  console.error("Скопируйте JSON из Корзины в приложении и сохраните в", listFile);
  process.exit(1);
}

const payload = JSON.parse(fs.readFileSync(listFile, "utf8"));
const part = String(payload.part || "1");
const delSet = new Set(payload.hashes || []);
const delBooks = new Set(payload.books || []);

function th(t) {
  let a = 5381, b = 0;
  const n = Math.min(t.length, 300);
  for (let i = 0; i < n; i++) {
    const c = t.charCodeAt(i);
    a = ((a << 5) + a + c) | 0;
    b = (Math.imul(b, 31) + c) | 0;
  }
  return (a >>> 0).toString(36) + (b >>> 0).toString(36) + t.length;
}

const dataPath = `../app/src/main/assets/data${part}.json.gz`;
const data = JSON.parse(zlib.gunzipSync(fs.readFileSync(dataPath)).toString("utf8"));

let removedRecs = 0, removedBooks = 0;
const newS = [];
const newV = {};

data.s.forEach((S, si) => {
  const newB = [];
  S.b.forEach((B, bj) => {
    if (delBooks.has(B.n)) {
      removedBooks++;
      removedRecs += B.r.length;
      return;
    }
    const kept = [];
    B.r.forEach((t, i) => {
      if (delSet.has(th(t))) {
        removedRecs++;
      } else {
        const oldKey = `${si}.${bj}.${i}`;
        const newIdx = kept.length;
        kept.push(t);
        if (data.v && data.v[oldKey]) {
          newV[`${newS.length}.${newB.length}.${newIdx}`] = data.v[oldKey];
        }
      }
    });
    if (kept.length > 0) {
      newB.push({ n: B.n, r: kept });
    } else {
      removedBooks++;
    }
  });
  if (newB.length > 0) {
    newS.push({ n: S.n, b: newB });
  }
});

const outBuf = zlib.gzipSync(Buffer.from(JSON.stringify({ s: newS, v: newV }), "utf8"), { level: 9 });
fs.writeFileSync(dataPath, outBuf);
console.log(`Готово! Часть ${part}: удалено записей: ${removedRecs}, удалено книг: ${removedBooks}`);
