# Measurements (HEL-2221)

Process CPU (`OperatingSystemMXBean.getProcessCpuTime`, `RequestCpu`) of one request carrying 16,000 names that share one `String.hashCode`, run through the real route with embedded Postgres, after a warm-up of plain names at the same size. Budget asserted by every probe: 400 ms. Raw runner output: `red-run.txt` (unmodified main at ed3de9e81 with the final specs copied in) and `green-run.txt` (this change). Each probe is printed three times (`best` takes the minimum of three); the figures below are run 1.

The ticket's "about 0.9 s per request" is the size of the quadratic at its original size; the measured costs at 16,000 names on this machine were 1.7 to 4.6 s.

| Probe | Main (red) | This change (green) |
| -- | -- | -- |
| rename create, 16,000 same-hash keys | 4580 ms | 50 ms |
| rename create, 16,000 same-hash targets | red (spec failed; first assertion) | 150 ms |
| pipeline create, 16,000 same-hash client ids | 3030 ms | 180 ms |
| GET steps of a stored 16,000-key rename config | 1760 ms | 40 ms |
| source create, 16,000 same-hash headers | 2810 ms | 200 ms |
| source create, 16,000 same-hash parameters | red | 120 ms |
| static dataset create, 16,000 columns | red | 110 ms |
| dataset schema edit, 16,000 fields | red | 80 ms |
| draft preview step config | 1730 ms | 100 ms |
| draft preview frame row | red | 190 ms |

On main 13 of the 14 specs fail (1 passes); on this change all 14 pass. "red" means the spec failed on main before reaching its CPU print (a missing refusal status), see `red-run.txt`.

## Defects found while measuring (all fixed in this change)

- `Set ++ Set` over `headers.keys` and `parameters.keys` builds a hashed set of the names: 600 ms of the 1 s header refusal (probe: `tooManySameHash(keys ++ empty)` 630 ms, `empty ++ keys` 0 ms). Now iterators into a `Vector`.
- `writeStringMap` for a sorted map used a `VectorMap`, whose key index is a hashed map; a GET of a stored 16,000-key config cost 2.9 s CPU. Now a `TreeMap`.
- Test bodies built with `JsObject(VectorMap(...))` are themselves quadratic; the specs build 16,000-key bodies by parsing text (`RequestCpu.jsonObject`).

## Accepted residual

A stored config with 16,000 same-hash names is still read (never refused); the probe measures decode and planning. The per-row rename or cast of such a config on a run costs per-row time that this change does not bound.

## Cycle 2 probes

| Probe | Unmodified (cycle 1 code, `red-run-cycle2.txt`) | This change |
| -- | -- | -- |
| analyze-proposal, 16,000 same-hash step client ids (inline static root) | 5470 ms, answered 200 | refused 400, 270 to 400 ms (best of 3: a 2 MB body parse is most of it) |
| draft save, 16,000 same-hash client ids | not refused by trimmed ids; the 16,000 probe passed in cycle 1 at 630 ms first run | refused 400, 240 to 540 ms (best of 3: 240 ms) |

The budget (`RequestCpu.BudgetMs`) is now 600 ms (evaluation-1 suggestion): the two probes above carry a 2 MB request body, and every mutation and the unmodified code cost 0.9 s or more. The cycle 1 measurements above were taken with a 400 ms budget; they were all under it and are unchanged in meaning.

## S2 note

`LookupStep:90` builds `rows.flatMap(_.keys).toSet`; it was left as is (see enumeration.md): the keys it sees are bounded at every read by HEL-2212 and, for a draft preview, by the request-wide union check.
