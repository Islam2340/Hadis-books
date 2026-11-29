import fs from "fs"; import zlib from "zlib"; import crypto from "crypto";
const h = crypto.createHash("sha256");
for (const f of ["data1.json.gz", "data2.json.gz"]) {
  h.update(zlib.gunzipSync(fs.readFileSync(`../app/src/main/assets/${f}`)));
}
console.log(h.digest("hex").slice(0, 20));
