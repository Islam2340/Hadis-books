// Запуск: node purge.mjs --auto  (или node purge.mjs purge_list.json)
import fs from "fs";
import zlib from "zlib";

const arg = process.argv[2] || "--auto";
const listFile = arg === "--auto" ? "purge_list.json" : arg;
const ASSETS = "../app/src/main/assets";
const DATA_PATH = `${ASSETS}/data.bin`;

const RE_ARABIC = /[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF\uFB50-\uFDFF\uFE70-\uFEFF]/;
const RE_CYR = /[а-яА-ЯёЁ]/g;
const RE_DIALOG_CONT = /^([а-яё—–\-]|(он|она|они|пророк|посланник|имам|тогда|затем|и\s+он|и\s+она|и\s+они|на\s+что|после\s+чего|в\s+ответ)\s+(сказал|ответил|спросил|произн[её]с|добавил|воскликнул|пояснил|молвил))/i;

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

function normKey(t) {
  return t.toLowerCase().replace(/ё/g, "е").replace(/[^а-яa-z0-9]/g, "");
}

const SEC_MAP = {
  "Молитва и поклонение": "Молитва и очищение",
  "Смерть и загробная жизнь": "Смерть, могила и Судный день",
  "Семья и общество": "Семья, женщины и воспитание",
  "Пророки и история": "Пророки и сподвижники",
  "Сборники хадисов": "Общие сборники и наставления",
};

let changed = false;
let data = null;

// ==========================================
// STEP 1: ONE-TIME UNIFICATION (data1.bin + data2.bin -> data.bin)
// ==========================================
if (!fs.existsSync(DATA_PATH) && fs.existsSync(`${ASSETS}/data1.bin`)) {
  console.log("Unifying data1.bin + data2.bin -> data.bin ...");
  const d1 = JSON.parse(zlib.gunzipSync(fs.readFileSync(`${ASSETS}/data1.bin`)).toString("utf8"));
  const d2 = fs.existsSync(`${ASSETS}/data2.bin`)
    ? JSON.parse(zlib.gunzipSync(fs.readFileSync(`${ASSETS}/data2.bin`)).toString("utf8"))
    : { s: [], v: {} };

  const secOrder = [];
  const secMap = new Map();
  const addSec = (name) => {
    const mapped = SEC_MAP[name] || name;
    if (!secMap.has(mapped)) {
      secMap.set(mapped, []);
      secOrder.push(mapped);
    }
    return secMap.get(mapped);
  };

  let glued = 0, removedAr = 0;
  const ingest = (d) => {
    const oldV = d.v || {};
    d.s.forEach((S, si) => {
      const targetBooks = addSec(S.n);
      S.b.forEach((B, bj) => {
        const recs = [];
        const vars = [];
        B.r.forEach((raw, i) => {
          const t = raw.trim();
          const cyrCount = (t.match(RE_CYR) || []).length;
          if (RE_ARABIC.test(t) && cyrCount < 3) {
            removedAr++;
            return;
          }
          const ok = `${si}.${bj}.${i}`;
          const vlist = oldV[ok] ? oldV[ok].slice() : [];
          // Smart dialogue / lowercase continuation glue
          if (recs.length > 0 && t.length < 700 && RE_DIALOG_CONT.test(t) && recs[recs.length - 1].length < 2200) {
            recs[recs.length - 1] += "\n" + t;
            if (vlist.length) vars[vars.length - 1].push(...vlist);
            glued++;
          } else {
            recs.push(t);
            vars.push(vlist);
          }
        });
        if (recs.length > 0) {
          targetBooks.push({ n: B.n, r: recs, _v: vars });
        }
      });
    });
  };

  ingest(d1);
  ingest(d2);

  // Cross-book deduplication: keep longest/richest version, put near-duplicates into variants
  const seen = new Map(); // sig -> { si, bi, ri, len, t }
  const dedupedS = [];
  const newV = {};
  let exactDups = 0, nearDups = 0;

  secOrder.forEach((secName) => {
    const books = secMap.get(secName);
    books.sort((a, b) => a.n.localeCompare(b.n, "ru"));
    const finalBooks = [];
    books.forEach((B) => {
      const keptR = [];
      const keptV = [];
      B.r.forEach((t, i) => {
        const nk = normKey(t);
        if (nk.length >= 45) {
          const sig = nk.slice(0, 110);
          if (seen.has(sig)) {
            const ref = seen.get(sig);
            if (nk === ref.nk) {
              exactDups++;
              return;
            }
            // Near duplicate: attach as variant to the primary record
            const vKey = `${ref.si}.${ref.bi}.${ref.ri}`;
            newV[vKey] = newV[vKey] || [];
            if (newV[vKey].length < 5 && !newV[vKey].includes(t)) {
              newV[vKey].push(t);
            }
            nearDups++;
            return;
          }
          seen.set(sig, { si: dedupedS.length, bi: finalBooks.length, ri: keptR.length, nk });
        }
        keptR.push(t);
        keptV.push(B._v[i] || []);
      });
      if (keptR.length > 0) {
        const bi = finalBooks.length;
        const si = dedupedS.length;
        keptV.forEach((vl, ri) => {
          if (vl.length) {
            const vk = `${si}.${bi}.${ri}`;
            newV[vk] = (newV[vk] || []).concat(vl);
          }
        });
        finalBooks.push({ n: B.n, r: keptR });
      }
    });
    if (finalBooks.length > 0) {
      dedupedS.push({ n: secName, b: finalBooks });
    }
  });

  data = { s: dedupedS, v: newV };
  changed = true;
  const totalR = dedupedS.reduce((a, s) => a + s.b.reduce((x, b) => x + b.r.length, 0), 0);
  console.log(`Unified: ${dedupedS.length} sections, ${totalR} recs | glued: ${glued}, arabic: ${removedAr}, exactDups: ${exactDups}, nearDups->variants: ${nearDups}`);

  // Clean up old split files
  for (const oldF of ["data1.bin", "data2.bin", "part1.html", "part2.html"]) {
    const p = `${ASSETS}/${oldF}`;
    if (fs.existsSync(p)) {
      fs.unlinkSync(p);
      console.log("Removed old file:", oldF);
    }
  }
} else if (fs.existsSync(DATA_PATH)) {
  data = JSON.parse(zlib.gunzipSync(fs.readFileSync(DATA_PATH)).toString("utf8"));
} else {
  console.log("No data files found.");
  process.exit(0);
}

// ==========================================
// STEP 2: APPLY purge_list.json FROM APP
// ==========================================
let payload = null;
if (fs.existsSync(listFile)) {
  const raw = fs.readFileSync(listFile, "utf8").trim();
  if (raw) payload = JSON.parse(raw);
}

if (payload) {
  const delSet = new Set(payload.hashes || []);
  const delBooks = new Set(payload.books || []);
  const merges = payload.merges || {};
  const edits = payload.edits || {};
  const renames = payload.renames || {};
  const moves = payload.moves || {};

  const droppedByMerge = new Set();
  for (const kh of Object.keys(merges)) {
    (merges[kh].d || []).forEach(dh => droppedByMerge.add(dh));
  }

  let removedRecs = 0, removedBooks = 0, mergedCount = 0, editedCount = 0, movedCount = 0;
  const secMap = new Map();
  const secOrder = data.s.map(s => s.n);
  secOrder.forEach(n => secMap.set(n, []));

  const oldV = data.v || {};
  const newV = {};

  data.s.forEach((S, si) => {
    S.b.forEach((B, bj) => {
      if (delBooks.has(B.n)) {
        removedBooks++;
        removedRecs += B.r.length;
        return;
      }
      const newName = renames[B.n] || B.n;
      const targetSec = moves[B.n] || moves[newName] || S.n;
      if (targetSec !== S.n) movedCount++;
      if (!secMap.has(targetSec)) {
        secMap.set(targetSec, []);
        secOrder.push(targetSec);
      }

      const kept = [];
      const keptVars = [];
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
        if (edits[h]) {
          finalTxt = edits[h];
          editedCount++;
        }
        const ok = `${si}.${bj}.${i}`;
        kept.push(finalTxt);
        keptVars.push(oldV[ok] || null);
      });
      if (kept.length > 0) {
        secMap.get(targetSec).push({ n: newName, r: kept, _v: keptVars });
      } else {
        removedBooks++;
      }
    });
  });

  const newS = [];
  secOrder.forEach((sn) => {
    const bks = secMap.get(sn);
    if (!bks || !bks.length) return;
    const si = newS.length;
    const finalBks = bks.map((B, bi) => {
      B._v.forEach((vl, ri) => {
        if (vl) newV[`${si}.${bi}.${ri}`] = vl;
      });
      return { n: B.n, r: B.r };
    });
    newS.push({ n: sn, b: finalBks });
  });

  data = { s: newS, v: newV };
  changed = true;
  console.log(`Applied purge_list: merged=${mergedCount}, edited=${editedCount}, moved=${movedCount}, removedRecs=${removedRecs}, removedBooks=${removedBooks}`);

  if (arg === "--auto" && fs.existsSync(listFile)) {
    fs.unlinkSync(listFile);
    console.log("Removed", listFile);
  }
}

if (changed) {
  const outBuf = zlib.gzipSync(Buffer.from(JSON.stringify(data), "utf8"), { level: 9 });
  fs.writeFileSync(DATA_PATH, outBuf);
  console.log("Saved", DATA_PATH, `(${(outBuf.length / 1024 / 1024).toFixed(2)} MB)`);
} else {
  console.log("No changes to data.bin");
}