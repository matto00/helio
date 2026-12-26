## Evaluation Report — EVAL_CYCLES=1 (evaluation-4.md)

Reviewed `53160e048476208e767ce3b5164dae409a76de27` (PR #1584) against live base `aa1568811afd71aeb07b6d20794e2ff0a86f6f2e`.
Scope: what changed since the PASS of evaluation-3 on `32a8b6a5a`.

### Phase 1: Spec Review — PASS
- **Squash `2b686b186`:** outside `openspec/` its tree is identical to `32a8b6a5a` (empty diff). Inside it, only `changed-files.md`,
  `evaluation-3.md` and `skeptic-final-1.md` differ.
- **Merge `53160e048`:** no conflict and no hand edit. It brings in only HEL-2256's SQL connector files and archive.
- The spec now covers the selector's characters and the flag-off page. V170 is still free on `origin/main`.

### Phase 2: Code Review — PASS

**Commit `f4d3f8f14`, item by item:**
- **CI heap.** Only `backend-compile` changes, 3 GB to 6 GB; the test legs keep 3 GB. No script checks the old figure. The job passed on
  this PR in 5 min.
- **Root selector.** U+0000 and an unpaired surrogate are now the usual `400`; live, both give it and an emoji pair is still `201`. It
  reuses the payload check. The red run shows the `500`.
- **Log text.** A webhook mismatch says "delivery refused, the stored rows are kept". REST keeps its wording by default argument.
- **V170 spec.** It migrates to V169, seeds rows as the non-superuser's privileged role, applies V170 and compares. Its mutation run
  fails when a row is changed.
- **Header e2e.** It now also checks that no header element passes the panel's edge. This closes the gap I reported in evaluation-3, and
  the committed mutation run fails as it should.

**The `hel2034-add-source-suite` fix: it settles before it measures and hides nothing.** It registers for the brand response before the
click, then waits until the picker shows exactly that many tiles. No assertion or tolerance changed. I ran the committed suite twice more:

| Condition | Result |
| --- | --- |
| Brand list delayed by 2 s | passes, every gap 16 px |
| Wrong gap injected (12 px extra) | fails, "expected 16, measured 28" |

A brand request that fails still ends in an error after three attempts.

**Gates run by me on this commit:**

| Gate | Result |
| --- | --- |
| `lint`, `format:check`, `typecheck`, `check:schemas`, `check:openspec`, `check:scala-quality`, the CI guards and selftests, frontend build | exit 0 |
| `npm test` (2 workers) | 1,427 + 13,853 passed |
| `*Webhook*`, `api.routes.sources`, `services.sources` | 1,275 passed |
| `domain.connectors`, `*Selector*` (covers the merged SQL work) | **first run 1 failed of 1,949; second run 1,949 passed** |
| e2e `hel604` and `hel2034-add-source-spacing` | 10 passed; the gap test 6 more times, all passed |

**The one failure:** `RestRowShapeRowLimitSpec`, "build only the rows it keeps, and still report the reply's row count": 9.5 MB allocated
against a limit of 8 MB. I judge it a flake, not a defect of this change:
- The method it measures only gained arguments with default text in this change.
- The probe counts allocation on every live thread of the JVM, so work left over from another spec is counted too.
- It passed four times alone and once in the same shard again, on the same commit. It also passed in all four earlier logs I checked.
- Not proven: I did not catch which thread allocated the extra memory. It is not on the lane's flake list.

I did not rerun the other backend packages on this commit. I last ran or read them on `62be86226` and `32a8b6a5a`; the PR's CI covers them.

### Phase 3: UI Review — PASS
With the flag turned off live for an owner who has a token (1280 dark, 390 light):
- The section says "Deliveries are turned off for this account. Senders get 401. The source and its stored rows are kept." A valid
  token does get `401`.
- The token reads "Token not accepted". Only Copy and Revoke are offered. After a revoke, focus moves to "No token", the token row is
  gone and the delivery is kept.
- For an owner with the flag on, the notice never flashed while the page loaded.
- No console errors, no sideways scroll. Servers are stopped and test users deleted.

### Overall: PASS

This is a verdict on the change, not permission to merge. When I wrote this, the PR's backend legs and e2e legs were still
running; the other checks had passed.

### Non-blocking Suggestions
- **Follow-up, MINOR, not from this change:** make `RestRowShapeRowLimitSpec`'s allocation check robust against other threads, or
  give it more room. Shaping all 100,000 rows would allocate far more than 8 MB, so a higher limit would still catch the defect.
- While the flag is off, the section still shows the example request and "Replace YOUR_TOKEN with the token". Harmless, but it could be hidden.
