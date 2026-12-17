# HEL-2043: Review and apply assistant proposals in the conversation, not on a separate screen

## Description

Proposals live on a temporary screen between the conversation and the dashboard. They should live in one place. The screen is lost on refresh, and once you leave it, the conversation doesn't show whether the proposal was applied or rejected.

Decision (owner ruling 2026-12-14, recorded as a comment on HEL-2043): proposals live IN THE CONVERSATION. Not to be re-opened.

Absorbs HEL-692 ("Accepting or rejecting a proposal isn't recorded in the conversation"): record the outcome back onto the conversation so reopening it shows what happened; once decided, the card stops rendering as an actionable prompt and shows the recorded outcome (e.g. "Applied: dashboard created" with a link).

## Acceptance criteria

- [ ] A proposal can be reviewed, applied or rejected right in the conversation, using the readable summary from the proposal review ticket (HEL-2042).
- [ ] The outcome (applied, rejected, or failed with a reason) is recorded in the conversation and survives a refresh (from HEL-692).
- [ ] After applying, the conversation links to the dashboard or pipeline that changed.
- [ ] The separate review screen is retired, or kept only as a full-size view opened from the conversation.
- [ ] Works for every proposal kind: dashboard, pipeline, combined and patch.

## Split (owner ruling 2026-12-14: `split-a-b`)

This delivery is **Part A**. **HEL-2156** (Part B) owns: pipeline and combined proposal cards in the conversation (the rest of the "every proposal kind" criterion), retiring `/pipeline-proposals/review` and `/combined-proposals/review`, the hel1585 route tour update, re-pointing HEL-2154 (stays open), the combined-review e2e real-source-name assertion, the combined review's list-load failure line, and pipeline/combined e2e.

Part A acceptance: the server side (outcome record, apply/reject routes, schemas, seam, RLS) for ALL four kinds; the in-conversation card meeting AC1-AC4 for dashboard and patch-set proposals (pipeline/combined keep the old hand-off until HEL-2156); `/proposals/review` no longer a production screen.

## Folded-in scope kept in Part A (from HEL-2042's review notes)

- [ ] The "Show details" button gets a chevron like other disclosures.
- [ ] The helio-mcp `sort` doc comment in `helio-mcp/src/apiTypes/panels.ts` says it is applied, while the schema says it is never applied: fix the comment.
- [ ] A failed Outputs list load on the dashboard review shows a failure state.
- [ ] A nested `config` object in a patch-set create does not read "Config: an object".

## Driver constraints (binding)

- Apply stays idempotent and safe under double-click, two tabs, and a refresh mid-apply: an outcome recorded twice or a proposal applied twice is a defect.
- Proposals are never applied by the model (HEL-659: apply is never a tool); the user's click is the only apply path.
- `/pipeline-proposals/review` has an open intermittent error-state bug (HEL-2154): do not fix it here; if the route is retired or changed, state what happens to HEL-2154 and to hel1585's route tour, which visits it.
- Out of scope: HEL-1655 (progressive build-in motion), HEL-717 (unify chat surfaces), HEL-721 (SSE streaming).
- Works with HEL-2038 converse recovery polling, HEL-2039 stick-to-bottom, HEL-2040 markdown and HEL-2041 tool-step sentences.
- Red first: backend spec for the outcome write and its idempotency, jest for the card, e2e at 390 and 1280 px in both themes covering each proposal kind, apply, reject, a failed apply and a refresh after each, with mutations. No real model calls.
- Schemas in the same change as server and client, with a seam test (real routes write a fixture the client reads).
- If it does not fit one delivery, escalate a split proposal rather than cutting acceptance criteria silently.
