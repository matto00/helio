## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD `58a38e251e6cc7fc4f0abde955f99e1d714580a3`. The change dir is untracked, and the planning artifacts are the whole diff. `openspec validate cache-uploaded-image-responses --strict` (run from `openspec/`) printed "Change 'cache-uploaded-image-responses' is valid".

### Round-2 change requests: were they fixed?

- **CR1 (the D4 / 2.3(d) mutation mechanism): fixed in substance.**
  - D4 now names the working mutation: `mapResponseHeaders` adding `Cache-Control` around the whole `ApiRoutesTree.routes` value, outside `handleExceptions(topLevelExceptionHandler)`. It also states that the mount-level variant is inert, and gives the correct reason: `mapResponse` → `mapRouteResult` is `fast.map` over the inner future, so it never runs when `onSuccess(find(id))` fails.
  - I re-checked this against `ApiRoutesTree.scala:87-91`: `routes = handleRejections(cors…){ cors { handleExceptions(topLevelExceptionHandler) { …`. A wrapper around `routes` sits outside `handleExceptions` and maps the `Complete(500)` it produces, so the mutation is real.
  - tasks.md 2.3(d) now gives only the whole-tree form and states that the mount-level wrapper is not the mutation. The structural-guard escape hatch was removed from 2.3.
- **CR2 (the stale "malformed id that never matches" wording in the proposal): fixed.** The proposal's "What Changes" now reads "an unknown or non-UUID id `404`, a storage or database failure `5xx`", which is consistent with D4 and task 1.3.
- **Round-2 non-blocking note:** proposal "Impact" now lists `openspec/specs/pwa-installability/spec.md`. Addressed.

### Fresh review (what I verified, with evidence)

- **Route ground truth.** `PublicUploadRoutes.scala` has one `onSuccess(imageUploadService.find(id))`, with `None` → 404 and `Some` → `complete(HttpEntity(...))`. Nothing wraps it. Adding the header on the success branch only is a minimal and correct change.
- **1.4 is feasible with no production change.** `ImageUploadService.find` (`:101-106`) does `repo.findById` and then `fileSystem.read`. `LocalFileSystem.read` (`:72-76`) is `Files.readAllBytes` inside a `Future`, so a deleted stored file gives a failed future, which `topLevelExceptionHandler` turns into a 500. The fallback clause in task 1.4 ("if no seam can be reached…") is therefore not expected to trigger. It needs a recorded reason if it does, which is acceptable.
- **D5 / PWA.** `pwaRuntimeCaching` lives in `frontend/src/pwaConfig.ts:78` and is consumed by `frontend/vite.config.ts:63`. Task 2.4 cites the correct file. The pwa-installability MODIFIED delta keeps the base header and all three scenarios, adds one scoping sentence, and narrows one scenario to "service-worker cache". This was already verified in round 2 and is unchanged.
- **AC coverage.**
  - AC1 (a long-lived header, with `public` vs `private` decided): D1 and D2 cover it, and tasks 1.1 and 2.1 implement it.
  - AC2 (errors are not cached): D4 covers it, and tasks 1.2–1.4 test it.
  - AC3 (a route test for success and error): tasks 1.1–1.4.
  - Each pin has a named mutation that can kill it: (a) for 1.2 and 1.3, (b) and (c) for 1.1, (d) for 1.4.
  - No scope drift: the change has no frontend, schema or migration work.
- **No placeholders or contradictions.** No TODO or TBD remains. The proposal, design, tasks and both deltas agree on the header value `private, max-age=2592000, immutable` and on which outcomes carry no header.

### Verdict: CONFIRM

### Non-blocking notes

- design.md "Context" cites `frontend/vite.config.ts` and `pwaRuntimeCaching` together. The constant is defined in `frontend/src/pwaConfig.ts`, and vite.config imports it. D5 and task 2.4 already cite pwaConfig.ts, so this is cosmetic.
- tasks.md has an empty "Standing Constraints" heading. It can be filled from the lane constraints or deleted.
- Carry forward from round 1: the prod reachability of panel and markdown images through root-relative URLs remains a follow-up candidate. It is out of scope here.
