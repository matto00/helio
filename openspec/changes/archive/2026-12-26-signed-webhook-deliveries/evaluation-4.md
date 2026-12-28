## Evaluation Report — EVAL_CYCLES=1 (evaluation-4.md)

Reviewed commit: `067bd02c7c4be0b691078f3a8bbfcb70af05dda8`, the whole change against `origin/main` `8c5e5b1c2`. Main's newest migration is V172,
so V173 is free and in order.

The merge is sound. One defect fails the review: a design-standard rule the form breaks. It was there before the merge, and evaluations 1 to 3 missed it.

### Phase 1: Spec Review — PASS

**Signed deliveries in both modes, on the running server.** For GitHub and Stripe, in `replace` and in `incremental`, each with a pipeline on the
source, I compared payload rows, columns, config, `updated_at`, `source_row_state`, the pending auto-run row and the number of runs before and after each
request. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2271/evidence/.concertino/scratch/HEL-2271/eval4-live.txt`.

| Request | Answer | Everything above |
| --- | --- | --- |
| wrong signature; Stripe time 301 s old | `401` | unchanged |
| broken JSON; a scalar | `400`; `422` | unchanged |
| merged columns over 1,000 (`incremental`) | `422` | unchanged |
| ping (GitHub, both modes) | `200`, `rowCount: 0` | unchanged |
| empty delivery (`incremental`) | `200`, `rowCount: 0` | unchanged |
| over the per-source limit | `429` | unchanged |

Two good deliveries left one payload in `replace` and two in `incremental`.

**The credential re-check.** `storeWebhookDelivery` calls `credential.claim` under the source lock before it compares the plan, and `attempt` calls
the store again on every try, so both kinds are checked each time. A refusing try rolls back `last_used_at` and the `stored` result. The spec
replaces the secret between try one and two and gets `401`; its mutation is shown red.

**The second exit table in D4a, against the code.** All four rows hold. The hand-over releases the unverified hold when the shared reservation is
taken, before `webhookPlan`, the first statement. `countDelivery` runs once, outside `attempt`, so tries are not counted again. Notes are written after
`held()` has released the shared reservation. Busy and `422` are noted; `401` is not.

**Nothing lost in the merge.** I read every line the branch removes from main. Each is replaced by a version that keeps HEL-606's behaviour: plan, redo,
append, trim, state row, `stored` in the status, mode switch, config only written by the switch. No HEL-604 or HEL-606 spec file is changed. Their
backend and browser specs pass.

**`service`** survives a mode switch, a switch with a rename, and the switch back; an edit that names it is `400`.

**The merged specs.** I read `webhook-ingest-source` in full beside `incremental-source-sync` and found no contradiction.

**`RlsPolicyGuardSpec`.** The three catalog checks moved to `RlsStructureChecks` word for word. The table list gained only `webhook_signing_secrets`, and the
test names and assertions are the same as on main.

### Phase 2: Code Review — PASS

| Gate, run by me on this commit | Result |
| --- | --- |
| lint, format, frontend typecheck, build | pass |
| `npm test` | pass: 1,431 + 14,081 tests |
| `sbt testFull`, all 12 of 12 shards | pass: 16,456 tests, 0 failed, 0 aborted |
| schemas, scala-quality, openspec, spec-structure, credential-leak, tokens, eslint-ts-rules, migration-versions, e2e-types, api-url-guard, e2e-user-cleanup, precommit-ci-parity, repo-integrity, test-temp-dir-hygiene checks | pass |
| Playwright `hel2271`, `hel604`, `hel606` | pass: 9 of 9 |

The time of a `401` for a 2 MiB wrongly signed body is still the same for every target: medians of 2.524 to 2.550 ms. No file passes 400 lines. Issues: none.

### Phase 3: UI Review — FAIL

I looked at both services in both modes and both themes at 1280, 390, 375 and 360 px. Each page says the right thing for its mode and service, including the
repeat note and the switch's question. Nothing overflows the page or either form control, focus and Escape work, and there were no console errors.

Issue: the selected option of the form's choices has no visible background (change request 1).

### Overall: FAIL

### Change Requests

1. **The selected option of "Who sends the data?" and "Each delivery" is marked by text colour alone.** DESIGN.md section 3 (HEL-866, [mechanical])
   gives a selected state on a modal interior (`--app-surface-strong`) the rung `--app-surface-soft`. The webhook form uses the shared indicator's
   `--app-surface-raised` there. In light both are `#ffffff`, so the pill is invisible; in dark they are `#232019` on `#262320`. Seen at 1280 px in light with the pointer
   away from the control (on hover a border appears, which hides the problem):
   `/home/matt/Development/helio/.concertino/runs/HEL-2271/evidence/.concertino/scratch/HEL-2271/eval4-shots/cancel-light.png`. (The missing Cancel button in that picture is an effect of how my
   script switched the theme, not a defect: with the app's own setting it is black on white.)

   `BigQueryForm.css` and `DashboardAppearanceEditor.css` already carry the fix for this same case. Add to
   `frontend/src/features/sources/ui/forms/WebhookSourceForm.css`:

   ```css
   .webhook-source-form .ui-segmented__indicator {
     background: var(--app-surface-soft);
   }
   ```

   The mode choice came with HEL-606 and has the same defect on main; this one rule fixes both. Add an assertion to `e2e/hel2271-signed-webhook.spec.ts`, in both
   themes, that the indicator's background differs from the dialog's, and show it red without the rule.

### Non-blocking Suggestions

1. An empty delivery in `incremental` mode shows "Stored, <time>." though it stored nothing. The design table says so on purpose; "Received, no rows" would
   be truer on the page.
2. In `WebhookSourceForm.css` the phone rule's `white-space: normal` repeats what HEL-606's rule above it now sets at every width.
3. The lane database holds 9 encrypted `webhook:` credentials without a link row. This is not a leak in the code: their sources still exist, and V173 was applied again on 2026-12-27 10:02,
   which emptied the link table. They go when the lane database is dropped.
