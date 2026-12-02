## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 0bccee9cfa419ead7e47b946b10c4c1803070108 (main; change dir untracked). Spawn-cwd guard: READY.

### What I verified (with evidence)

- **Code on main:** `helio-mcp/src/config.ts:29-33` `rawAuthority` and `:54` `rawAuthority(raw.trim()).includes("@")`. No tab/newline strip, as the design says. `loadConfig` (`:83`) and `loadHttpConfig` (`httpConfig.ts:80`, via `required()`, which JS-trims) both go through `validateApiBaseUrl`, so one fix inside it covers both modes (Decision 1 holds).
- **Ticket forms are real on main.** I probed with node 22.23.2 using a verbatim JS copy of `rawAuthority` and the userinfo branch, plus the proposed strip. The script is `/home/matt/Development/helio/.concertino/scratch/HEL-1935/skeptic-probe.cjs`. `"https:/\t/@h"`, `"https:\t//@h"`, `"https:/\n/@h"`, `"https:\r//@h"`, `"https:/\r\n/@h"`, `"https:\\\t\\@h"` and `"https:\t\n\r//@h"` all parse to `https://h/` with an empty username. Each one LOADS on main and is refused by the proposed check.
- **Decision 2 claims. I probed each one, and none is contradicted:**
  - Leading C0 or space (`"\u0001https://@h"`, `" https://@h"`) and a tab inside the scheme (`"ht\ttps://@h"`, `"https\t://@h"`): already refused on main. The first `:` is always the scheme separator.
  - Trailing C0 or space (`"https://@h\u0001"`, `"https://@h "`): already refused on main.
  - Backslash plus tab (`"https:\\\t\\@h"`): loads on main and is refused after the fix. This is a genuine red case.
  - `%40` and fullwidth U+FF20 (`"https://%40h"`, `"https://\uFF20h"`, `"https://h\uFF20"`): `new URL` throws ERR_INVALID_URL. They are refused as not absolute, so no test is needed, as the design says.
  - Extra I checked beyond the design: internal C0 controls that are not tab, LF or CR (`\u0000`, `\u0001`, `\u000b`, `\f`, space inside the slash run) make host parsing throw. They are already refused, so no hole there.
- **Exhaustive differential fuzz (my own oracle, not the design's reasoning).**
  - Oracle: does the parser see any `@` in the authority? I tested this as `new URL(s.replaceAll("@","x@"))` having a non-empty username or password.
  - Inputs: every string over the alphabet `/ \ \t \n \r @ h : \u0001 space ? # %40` up to length 5, after the prefixes `https:`, `HTTP:`, `ht\ttp:` and `\u0001https:`, with `h` appended. That is 201,036 parseable cases.
  - Result: **0 misses** (the parser sees an authority `@` but the proposed check loads) and **0 false refusals** (the proposed check refuses but the parser sees no authority `@`).
  - This backs Decision 1's "no false refusal" claim and the claim that the strip closes the class.
- **Accepted forms still load under the proposal:** `https://h/a@b`, `"https:/\t/h/a@b"` and `"https://h\t/a@b"`.
- **Spec delta:**
  - I extracted the requirement block from `openspec/specs/mcp-request-path-safety/spec.md` and diffed it against the delta. The only changes are the added SHALL sentence and the new scenario. Every existing scenario is preserved, so no scenario is silently dropped by MODIFIED.
  - `openspec validate refuse-split-empty-userinfo --strict` reports it as valid.
- **AC coverage:**

  | Acceptance criterion | Covered by |
  |---|---|
  | Strip `[\t\n\r]` | Decision 1 / task 2.1 |
  | Three forms refused in both modes | Task 1.2, both `USERINFO_CASES` tables (these already assert the variable name, "userinfo" and no echo) |
  | Red first, committed as `.txt` | Task 1.2 |
  | `https://h/a@b` still loads | Existing GUARD tests plus task 2.1 |
  | No "credential" | Task 3.1 |
  | Driver mutation | Task 2.2(a) |
  | Driver other-normalization sweep | Decision 2 / task 1.1 probes |

  Nothing is out of scope, and no contract or schema delta is needed (env-var config only).
- No placeholders or TBDs. Tasks are unambiguous, and each has an acceptance signal.

### Verdict: CONFIRM

### Non-blocking notes

- **Leading-whitespace test choice.** In both `loadConfig` and `loadHttpConfig`, the env value is JS-`trim()`med before `validateApiBaseUrl`. A leading or trailing space or tab test therefore never reaches the parser's own strip. Prefer `"\u0001https://@h"` and `"https://@h\u0001"`, which JS `trim` does not remove, for the leading/trailing C0 cases.
- **These cases pass on main.** The leading/trailing-C0 cases, and `"https\t://@h"` if it is added, are refused today. In `red-run.txt` they are guards, not red tests. Task 1.2 already says so; the executor should not label them RED-FIRST in prose. The shared `it.each` title already says RED-FIRST for the whole table, which is acceptable but slightly misleading.
- **Mutation (b).** Stripping only `\t` turns `"https:/\n/@h"` and the CR form red. I confirmed both LOAD on main.
