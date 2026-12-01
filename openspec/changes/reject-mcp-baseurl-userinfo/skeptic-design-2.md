## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 512c130597fde6e2f87c695b6a89fb3623fe0c51 (change dir untracked; artifacts read from the working tree).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/reject-mcp-baseurl-userinfo/HEL-1917`.
- **Round-1 CR1 (false premise for empty userinfo) is resolved via option (a).** design.md Context now says the empty forms are re-serialized by `buildRequestUrl` and WORK today; Decision 1a gives the reasons they are refused anyway; Risks names it as a deliberate break; proposal.md "What Changes" says so in bold as BREAKING and commits to the PR body. The false sentences from round 1 ("still carries the `@`", "already failed every request" for all forms) are gone.
- **Round-1 CR2 (dangling citation)**: ticket.md now cites `/home/matt/Development/helio/.concertino/runs/HEL-1917/evidence/premise-validation.md`; the file exists (1213 bytes) and records its checks. It honestly marks the owner ruling as relayed/UNVERIFIABLE from that session. ticket.md also records the design-gate correction about the empty forms.
- **Round-1 CR3 (ambiguous raw-authority extraction)**: Decision 1 now specifies the procedure. I implemented it literally in `/home/matt/Development/helio/.concertino/scratch/HEL-1917/skeptic2-probe.mjs` and ran it on Node v22.23.2 against 18 inputs. Combined with the parsed username/password check, it rejects every userinfo form: `https://@h`, `https://:@h`, `http:@h`, `HTTPS://@h`, `https:///ops:pw@h`, `https:\\@h`, `https:/\/@h`, the tab-split `https://h\t@x`, `ht\ttps://u@h`, `https://ops:p%40ss@h` and `https://u:p@ss@h`. It accepts every non-userinfo form: `https://h/a@b`, `https://h?x@y` (the query check catches it later), `https://h#@y`, `https://h\a@b`, `https://[::1]:8080/a@b`, `https://h:8080/helio`. I found no false positive or false negative. `http:@h` and `HTTPS://@h` are in task 1.1.
- `validateApiBaseUrl` (config.ts:29-47) is the single rule. The stdio path calls it via `loadConfig` (trimmed), and the HTTP path via `loadHttpConfig` (httpConfig.ts:80, `required()`). index.ts:43-50 prints only `helio-mcp: <message>` and exits 1, so Decision 4's adapted startup test (non-zero exit, no targeting line, no needles on stderr) can be met. The Decision 3 message contains none of the startup test's existing needles (`ops`, `s3cretPW`, `p@ss|w;rd`, `ss|w;rd`, `p%40ss%7Cw%3Brd`, `pw0rdX`, PAT). It does not contain "credential".
- Decision 2's order (scheme, then userinfo, then query/fragment) keeps the existing `ftp://user:s3cret@h` scheme-message test working.
- `openspec validate reject-mcp-baseurl-userinfo --strict` -> "Change 'reject-mcp-baseurl-userinfo' is valid". The kept title "Startup line masks userinfo" is a constraint of the validator, as the orchestrator stated.
- README has two config tables, stdio (line 46) and HTTP mode (line 129). Task 3.1 says "section(s)" and puts the rule below each table to avoid re-padding the table HEL-1912 is editing. This is consistent with C15.
- AC trace: AC1 (refuse, no echo, red on main) -> tasks 1.1, 2.1 and 2.2(a)/(b). AC2 (masking stays) -> Non-Goals, Decision 4, and no change to requestUrl.ts or httpClient.ts.

### Verdict: CONFIRM

### Non-blocking notes

- The spec scenario "Userinfo is rejected without being echoed" lists 6 forms, and task 1.1 tests 9. That is fine because tests are a superset. The executor should still include all 9.
- Mutation 2.2(c): my probe confirms the parsed-field check is redundant with the raw `@` scan for every input tried. Expect no test to go red, and label it belt-and-braces in the PR as the task says.
- The scenario title "Startup line masks userinfo" no longer describes its body. The validator forces this, so it is acceptable. A one-line note in the PR would help a later reader.
