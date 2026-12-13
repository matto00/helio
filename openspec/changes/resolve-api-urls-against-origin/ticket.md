# HEL-2117: Resolve every root-relative /api URL against the API origin (run-events stream and a repo-wide sweep)

## Description

HEL-2104 found that in production, a URL starting with `/api/...` built by the browser goes to Firebase Hosting, not the backend. Hosting has no `/api` rewrite and a `**` catch-all to `app.html`, so the request gets the app's HTML page instead of the API answer. HEL-2104 fixed upload image URLs. Other calls may have the same bug.

The pipeline run-status stream is one: `frontend/src/features/panels/services/pipelineRunFanout.ts` (about line 271) fetches `/api/pipelines/<id>/run-events` with no `API_BASE_URL`. In production that likely never reaches the backend, so live run-status updates would not arrive. This is confirmed in the code, not yet in production.

## Acceptance criteria

* The run-events stream builds its URL from `API_BASE_URL`, like `httpClient` does.
* A repo-wide sweep finds every other browser request or URL that starts with `/api` and does not go through `API_BASE_URL` (fetch, EventSource, `<img>`/`<a>` URLs, window.open, and so on). Each one is fixed, or listed with the reason it is safe (for example dev-only).
* A guard fails when a new root-relative `/api` URL is added outside the allowed builders (a lint rule or a static test), proved red by a mutation.
* `API_BASE_URL` is used without a trailing slash: strip one if present, so a value ending in `/` never produces `//api`.
* Dev and e2e keep working: `API_BASE_URL` is empty there, so URLs stay root-relative.

Release and a live production check are owner-side after merge.

## Driver brief (claims to verify, not facts)

- HEL-2104's archived change (merge 19d6203be) added `frontend/src/services/uploadImageUrl.ts`; `frontend/firebase.json` has no `/api` rewrite and a `**` catch-all to `/app.html`. Its read-only prod check is in `.concertino/runs/HEL-2104/evidence/`.
- No prod access in this lane. Prove the bug class locally with tests that set `API_BASE_URL` to a different origin.
- Reuse one helper for base + path joining; do not add a third builder.
- Strip a trailing slash once at the definition (MCP_ORIGIN is the precedent); test both forms.
- Run the e2e specs that touch run-status and images to show nothing regressed.
- Any file this PR creates or grows past ~400 lines is split in this PR.
