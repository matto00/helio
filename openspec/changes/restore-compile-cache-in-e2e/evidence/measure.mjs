// Written before the CI run. usage: measure.mjs <run>. Conditions of evidence/measurements.md.
import { readdirSync, readFileSync } from "node:fs";
const here = new URL("./", import.meta.url).pathname, RUN = process.argv[2];
const BASE = "52196669117 52202642855 52239446383 52243676734 52278792844 52309336646 52315408713 52326580881 52330782610 52331027167 52331126329 52350585438 52354010874 52363287616 52368388159".split(" ");
const ts = (l) => Date.parse(l.replace(/^\ufeff/, "").slice(0, 28).replace(/(\.\d{3})\d*Z/, "$1Z")) / 1000;
const med = (a) => { const s = [...a].sort((x, y) => x - y), n = s.length; return n % 2 ? s[(n - 1) / 2] : (s[n / 2 - 1] + s[n / 2]) / 2; };
const read = (run) => { const o = {}; for (const f of readdirSync(here + "logs")) { const m = new RegExp(`^${run}-1\\.(e2e.*)\\.txt$`).exec(f); if (!m) continue;
  const L = readFileSync(here + "logs/" + f, "utf8").split("\n"); const at = (re) => { const l = L.find((x) => re.test(x)); return l ? ts(l) : NaN; };
  const start = at(/start-action display=Decide whether to restore/) || at(/start-action display=Start backend/), h = at(/\bbackend healthy after \d/);
  o[m[1]] = { W: h - start, J: h - ts(L[0]), T: h - at(/start-action display=Start backend/), key: L.map((l) => /Z ci-e2e-compile-cache: restored (\S+);/.exec(l)?.[1]).find(Boolean), n: L.map((l) => /Z e2e-backend: main source files compiled: (\S+)/.exec(l)?.[1]).find(Boolean), why: L.map((l) => /Z (ci-e2e-compile-cache: restore=.*)/.exec(l)?.[1]).find(Boolean) }; } return o; };
const base = BASE.map(read), now = read(RUN); let s = 0, sj = 0; const back = {};
const lost = Object.entries(now).filter(([, x]) => !Number.isFinite(x.W)).map(([g]) => g);
if (lost.length || !Object.keys(now).length) { console.error(`no verdict: no healthy line for ${lost.join(", ") || "any group"}`); process.exit(1); }
console.log("group\tW now\tW before (median)\tsaved s\tjob start to healthy now\tbefore\tcompiled\trestored key");
for (const [g, x] of Object.entries(now)) { const b = base.map((r) => r[g]).filter((y) => y && Number.isFinite(y.W)); const w = med(b.map((y) => y.W)), j = med(b.map((y) => y.J)); s += w - x.W; sj += j - x.J;
  back[g === "e2e-prod-build" ? g : `e2e (${g.slice(3)})`] = w - x.W; console.log([g, x.W.toFixed(0), `${w.toFixed(0)} (n=${b.length})`, (w - x.W).toFixed(0), x.J.toFixed(0), j.toFixed(0), x.n, x.key?.slice(-12) ?? x.why].join("\t")); }
console.log(`groups ${Object.keys(now).length}; saved ${(s / 60).toFixed(1)} runner min by W, ${(sj / 60).toFixed(1)} by job start to healthy`);
const jobs = JSON.parse(readFileSync(`${here}${RUN}-1.json`, "utf8")).jobs.filter((j) => j.conclusion !== "skipped" && j.name !== "ci-complete").map((j) => ({ name: j.name, dur: (Date.parse(j.completed_at) - Date.parse(j.started_at)) / 1000 }));
// Condition 3: the mean saving is added back to every group, so that a group's own noise does not count as a longer run.
for (const g of Object.keys(back)) back[g] = s / Object.keys(now).length;
const rnd = (seed) => { let q = seed; return () => (q = (q * 1103515245 + 12345) % 2147483648) / 2147483648; };
function wallOf(delta, seed) { const r = rnd(seed), key = jobs.map(() => r()); let t = 0, queue = [], running = [], pending = jobs.map((j, i) => ({ ...j, k: key[i] })); const done = new Set();
  while (pending.length || queue.length || running.length) { const ready = pending.filter((j) => !/^backend \(/.test(j.name) || done.has("backend-compile")).sort((a, b) => a.k - b.k); pending = pending.filter((j) => !ready.includes(j)); queue.push(...ready);
    while (queue.length && running.length < 20) { const j = queue.shift(); running.push({ name: j.name, end: t + j.dur + (delta[j.name] ?? 0) }); }
    t = Math.min(...running.map((x) => x.end)); for (const x of running) if (x.end <= t) done.add(x.name); running = running.filter((x) => x.end > t); } return t; }
let w = 0; for (let k = 1; k <= 200; k++) w += wallOf({}, k) - wallOf(back, k); console.log(`replayed whole run with the restore against without: ${(w / 200).toFixed(0)} s`);
const e = jobs.filter((j) => /^e2e/.test(j.name)); console.log(`browser jobs ${(e.reduce((a, j) => a + j.dur, 0) / 60).toFixed(1)}, all jobs ${(jobs.reduce((a, j) => a + j.dur, 0) / 60).toFixed(1)} runner min; longest browser group ${Math.max(...e.map((j) => j.dur))} s`);
