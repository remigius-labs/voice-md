#!/usr/bin/env node
// Usage: node transcribe.mjs <audio or video file> [en|ru|uk]
// Local only: ffmpeg decodes the file, TinyASR (WebAssembly) transcribes it.
import { readFileSync, existsSync } from "node:fs";
import { gunzipSync } from "node:zlib";
import { spawnSync } from "node:child_process";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const here = dirname(fileURLToPath(import.meta.url));
const [file, lang = "en"] = process.argv.slice(2);
if (!file || !existsSync(file)) { console.error("Usage: node transcribe.mjs <file> [en|ru|uk]"); process.exit(1); }
const ff = spawnSync("ffmpeg", ["-nostdin", "-v", "error", "-i", file, "-vn", "-ac", "1", "-ar", "16000", "-f", "f32le", "-"], { maxBuffer: 2 ** 31 - 1 });
if (ff.status !== 0) { console.error(String(ff.stderr || ff.error)); process.exit(1); }
const pcm = new Float32Array(new Uint8Array(ff.stdout).buffer);
const mod = new WebAssembly.Module(readFileSync(join(here, "src/web/tinyasr.wasm")));
const x = new WebAssembly.Instance(mod, { env: { now: () => performance.now() / 1000 } }).exports;
const mem = () => new Uint8Array(x.memory.buffer);
const put = b => { const p = x.tinyasr_alloc(b.length); mem().set(b, p); return [p, b.length]; };
const str = p => { if (!p) return ""; const m = mem(); return new TextDecoder().decode(m.slice(p, m.indexOf(0, p))); };
const model = n => gunzipSync(readFileSync(join(here, "models", n)));
const err = x.tinyasr_alloc(512); mem()[err] = 0;
const die = w => { console.error(w + ": " + str(err)); process.exit(1); };
const t0 = performance.now();
const a = put(model("en-ru-uk.tzf.gz")), v = put(model("silero_vad.onnx.gz")), p = put(model("tinypar.tpar.gz"));
const m = x.tinyasr_load(...a, ...v, err, 512) || die("load");
x.tinyasr_set_para(m, ...p, err, 512) || die("paragraphs");
const t1 = performance.now();
const l = put(new TextEncoder().encode(lang + "\0"));
const f = x.tinyasr_file_new(m, l[0], 0, err, 512) || die("language");
let out = "";
const drain = () => { for (let r; (r = x.tinyasr_file_next(f));) for (const w of JSON.parse(str(r))) out += w.join ? w.text : (out && !/\s$/.test(out) ? " " : "") + w.text; };
for (let i = 0; i < pcm.length; i += 16000) {
  const c = pcm.subarray(i, i + 16000), q = x.tinyasr_alloc(c.length * 4);
  new Float32Array(x.memory.buffer, q, c.length).set(c);
  x.tinyasr_file_push(f, q, c.length); x.tinyasr_dealloc(q, c.length * 4); drain();
}
x.tinyasr_file_finish(f); drain();
console.log(out.trim() || "(no speech)");
console.error(`[${(pcm.length / 16000).toFixed(1)} s audio, load ${((t1 - t0) / 1000).toFixed(1)} s, transcribe ${((performance.now() - t1) / 1000).toFixed(1)} s]`);
