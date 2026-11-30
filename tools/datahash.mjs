import fs from "fs"; import zlib from "zlib"; import crypto from "crypto";
const h = crypto.createHash("sha256");
h.update(zlib.gunzipSync(fs.readFileSync("../app/src/main/assets/data.bin")));
console.log(h.digest("hex").slice(0, 20));