// Запуск: node purge.mjs --auto  (или node purge.mjs purge_list.json)
import fs from "fs";
import zlib from "zlib";

const arg = process.argv[2] || "--auto";
const listFile = arg === "--auto" ? "purge_list.json" : arg;

const RE_ARABIC = /[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF\uFB50-\uFDFF\uFE70-\uFEFF]/;
const RE_CYR = /[а-яА-ЯёЁ]/g;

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

let payload = null;
if (fs.existsSync(listFile)) {
  const raw = fs.readFileSync(listFile, "utf8").trim();
  if (raw) payload = JSON.parse(raw);
}

const partsToProcess = payload ? [String(payload.part || "1")] : ["1", "2"];
if (arg === "--auto") {
  for (const p of ["1", "2"]) if (!partsToProcess.includes(p)) partsToProcess.push(p);
}

for (const part of partsToProcess) {
  const dataPath = `../app/src/main/assets/data${part}.bin`;
  if (!fs.existsSync(dataPath)) continue;

  const isTarget = payload && String(payload.part || "1") === part;
  const delSet = new Set(isTarget ? (payload.hashes || []) : []);
  const delBooks = new Set(isTarget ? (payload.books || []) : []);
  const merges = isTarget ? (payload.merges || {}) : {};
  const droppedByMerge = new Set();
  for (const kh of Object.keys(merges)) {
    (merges[kh].d || []).forEach(dh => droppedByMerge.add(dh));
  }

  const data = JSON.parse(zlib.gunzipSync(fs.readFileSync(dataPath)).toString("utf8"));
  let removedRecs = 0, removedArabic = 0, removedBooks = 0, mergedCount = 0;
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
        const h = th(t);
        if (droppedByMerge.has(h) || delSet.has(h)) {
          removedRecs++;
          return;
        }
        let finalTxt = t;
        if (merges[h]) {
          finalTxt = merges[h].t;
          mergedCount++;
        }
        const cyrCount = (finalTxt.match(RE_CYR) || []).length;
        if (RE_ARABIC.test(finalTxt) && cyrCount < 3) {
          removedArabic++;
          return;
        }
        const oldKey = `${si}.${bj}.${i}`;
        const newIdx = kept.length;
        kept.push(finalTxt);
        if (data.v && data.v[oldKey]) {
          newV[`${newS.length}.${newB.length}.${newIdx}`] = data.v[oldKey];
        }
      });
      if (kept.length > 0) newB.push({ n: B.n, r: kept });
      else removedBooks++;
    });
    if (newB.length > 0) newS.push({ n: S.n, b: newB });
  });

  if (removedRecs || removedArabic || removedBooks || mergedCount) {
    const outBuf = zlib.gzipSync(Buffer.from(JSON.stringify({ s: newS, v: newV }), "utf8"), { level: 9 });
    fs.writeFileSync(dataPath, outBuf);
    console.log(`Часть ${part}: объединено ${mergedCount}, удалено ${removedRecs}, арабских ${removedArabic}, книг ${removedBooks}`);
  } else {
    console.log(`Часть ${part}: изменений нет`);
  }
}

if (arg === "--auto" && fs.existsSync(listFile)) {
  fs.unlinkSync(listFile);
  console.log("Removed", listFile);
}