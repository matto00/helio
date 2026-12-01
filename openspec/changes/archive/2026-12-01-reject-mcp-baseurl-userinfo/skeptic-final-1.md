## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 5a51b69662a4134a752f4a7055c2c502565c2c1d. Diff base, resolved live with resolve-review-base.sh: 512c130597fde6e2f87c695b6a89fb3623fe0c51.

### What I verified (with evidence)
- **Spawn cwd:** assert-cwd.sh printed `READY ambient=/home/matt/Development/helio branch=task/reject-mcp-baseurl-userinfo/HEL-1917`.
- **Diff scope:** `git diff --stat BASE...HEAD` lists only helio-mcp/{README.md, src/config.ts, src/config.test.ts, src/httpConfig.test.ts, src/userinfoStartupLine.test.ts} and the change dir. httpClient.ts is not in the diff (C15). Added lines under helio-mcp/src that match "credential", case-insensitive: 0. The README adds two prose paragraphs below the config tables and re-pads no rows.
- **Merge with current origin/main (28216fe87, HEL-1912):** `git merge-tree --write-tree origin/main HEAD` exits clean.
- **AC1, refusal at config load:** `validateApiBaseUrl` (config.ts:54-58) rejects when `url.username`/`url.password` is non-empty or the raw authority contains `@`. It is the single rule, called by `loadConfig` (config.ts:83) and `loadHttpConfig` (httpConfig.ts:80). No other non-test path in helio-mcp/src reads HELIO_API_BASE_URL. The message is a fixed string that interpolates only `${expected}`.
- **AC1, red on main:** I ran my own probe of the BASE `config.ts` (extracted with `git show` into scratch). All 9 test values (`https://ops@h`, `ops:pw`, `ops:p%40ss`, `:pw`, `@h`, `:@h`, `http:@h`, `HTTPS://@h`, `https:///ops:pw@h`) are ACCEPTED on base. This corroborates red-run.txt (`Tests: 22 failed, 59 passed`; FAIL in config.test.ts, httpConfig.test.ts and userinfoStartupLine.test.ts). The red run was committed together with the implementation, not before it. files-modified.md discloses this deviation, and the red evidence holds regardless of commit order.
- **AC1, no echo:** the tests assert the message names HELIO_API_BASE_URL and "userinfo", and contains neither the needles `ops`, `pw`, `p%40ss`, `p@ss` nor the whole value, in both entry points. The evaluator's mutation (echo `raw` in the message) turned 21 tests red (eval-mut-a.txt). The tests cannot pass vacuously: if loadConfig does not throw, `message` stays "" and the `toContain` assertions fail.
- **AC2, masking kept:** `maskUrlUserinfo` is still used on the startup line (index.ts:46) and in httpClient.ts:48-67, 282 and 426. It is still covered by requestUrl.test.ts. The startup-line test was adapted (non-zero exit, no targeting line, no needles on stderr) rather than deleted, and its no-userinfo case is unchanged.
- **Gates (fresh, by me):** `nice -n 19 npx jest --maxWorkers=3 helio-mcp/src` from the repo root: exit 0, 82 suites, 923 tests passed (/home/matt/Development/helio/.concertino/scratch/HEL-1917/skeptic-jest.txt). The frontend/backend gates do not apply because no frontend/** or backend/** file changed.
- **Adversarial edge probe** (skeptic-probe.mts in scratch): `" https://@h"`, `"\u0001https://@h"`, `"https://\t@h"`, `"https://%40@h"`, `"https://h:@x"` and `"https:/\t/ops:pw@h"` are all rejected. `https://h/a@b` is accepted. One miss, below.
- **UI:** none (no frontend change), so no servers were started.

### Verdict: CONFIRM

### Non-blocking notes
- **Empty userinfo with an embedded tab or newline is accepted.** `"https:/\t/@h"`, `"https:\t//@h"` and `"https:/\n/@h"` pass validation. WHATWG strips ASCII tab and newline, but `rawAuthority` does not, so it stops at the second `/` (the evaluator noted this as well). Nothing secret can leak this way: non-empty userinfo is still caught by the parsed-field check, and the empty form works at request time. It is still a gap in the "not even an empty `@`" rule the README states. Fix: strip `[\t\n\r]` from the raw value before calling `rawAuthority`.
- In specs/mcp-request-path-safety/spec.md, the scenario titled "Startup line masks userinfo" now describes a refusal. Retitle it.
- userinfoStartupLine.test.ts:3: the rewritten doc-comment line is long, and the describe title still says only HEL-1904.
