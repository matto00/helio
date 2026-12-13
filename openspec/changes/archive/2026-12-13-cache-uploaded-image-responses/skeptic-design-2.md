## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `58a38e251e6cc7fc4f0abde955f99e1d714580a3`. The change dir is untracked; the planning artifacts are the only diff. `openspec validate cache-uploaded-image-responses --strict` → "Change 'cache-uploaded-image-responses' is valid".

### Round-1 change requests: were they addressed?

- **CR1 (malformed-id analysis): addressed in design.md and tasks.md. Not carried into proposal.md.** D4 now says `ImageUploadIdSegment` is `Segment.map`, that a non-UUID id reaches the route's own `None` 404, and that an empty segment falls through to `authenticate` (401 anonymous, rejection-handler 404 authenticated). That matches `IdParsing.scala:29` and `ApiRoutesTree.scala:139-145`. Task 1.3 now tests `not-a-uuid` as the route's own 404. But proposal.md "What Changes" still lists "a malformed id that never matches the route". That is the round-1 error, and it now contradicts D4. See CR 2.
- **CR2 (every error pin failable by a named mutation): re-worded, not resolved.** Mutation (d) was added, but the primary form the design gives cannot make 1.4 red, and the design says it can. See CR 1.
- **CR3 (pwa-installability conflict): addressed.** The MODIFIED delta keeps the requirement header exactly as in the base (`### Requirement: API responses are never cached`, base `openspec/specs/pwa-installability/spec.md:51`). It reproduces the full requirement body and adds one scoping sentence. All three base scenarios are present. "API requests bypass the cache" is narrowed to "a service-worker cache", and the other two are verbatim. Nothing from the base is dropped, so it works as a full-requirement replacement, and strict validation passes. The scoping matches the requirement's evident intent (runtime caching rules, the 401 interceptor). D5's point that the opted-in route never answers 401 is consistent with the route code.

### What I verified (with evidence)

- **Route nesting.** `ApiRoutesTree.scala:87-91`: `routes = handleRejections(corsRejectionHandler){ cors { handleExceptions(topLevelExceptionHandler) { handleRejections(topLevelRejectionHandler) { ...`. The `PublicUploadRoutes` mount is at `:142`, inside `optionalAuthenticate` (`:139`), and so **inside** `handleExceptions` (`:90`).
- **Pekko semantics (pekko-http 1.1.0, `build.sbt:271`). I read the sources jar from the coursier cache, at `BasicDirectives.scala`:**
  - `:79-80`: `mapRouteResult(f) = Directive { inner => ctx => inner(())(ctx).fast.map(f) }`.
  - `:121-122`: `mapResponse` = `mapRouteResultPF { case Complete(r) => Complete(f(r)) }`.
  - `:133-134`: `mapResponseHeaders` = `mapResponse(_.mapHeaders(f))`.
  - So a `mapResponseHeaders` placed around the mount at `:142` maps over a **failed** future when `onSuccess(imageUploadService.find(id))` fails. `fast.map` leaves the future failed, and the function never runs. The failure then reaches `handleExceptions` at `:90`, which completes the 500 with no header. **The mount-level form of mutation (d) is inert against 1.4.**
  - A `mapResponseHeaders` around the whole `routes` value (outside `handleExceptions`, wrapping `:88`) maps the `Complete(500)` that the handler has already produced. That form **does** turn 1.4 red.
- **Harness reaches both forms.** `UploadRoutesSpec` builds `new ApiRoutes(...)` (`:125`, `:147`). `ApiRoutes.routes = new ApiRoutesTree(...).routes` (`ApiRoutes.scala:227-230`). The spec's `LocalFileSystem(tmpDir)` (`:76`) lets 1.4 delete the stored object without a production seam. Round 1's feasibility finding holds.
- **Success-branch-only design (D1-D4 core).** `PublicUploadRoutes.scala` matches the design's description: one `complete` in `Some`, nothing wrapping. This is unchanged from round 1 and still sound.
- **image-upload delta.** The requirement header matches the base (`openspec/specs/image-upload/spec.md:49`). Both base scenarios are kept, and two new ones are added. This is a valid full replacement.

### Verdict: REFUTE

This is narrow and cheap to fix. The design states a false mechanism for the one mutation the round-1 CR asked for. The fallback clause then lets the executor ship 1.4 labelled as a structural guard, even though a working mutation exists. One stale sentence in the proposal also contradicts the corrected D4.

### Change Requests

1. **design.md D4 ("How the error pins are proven failable") and tasks.md 2.3(d): specify the mutation that actually works, and remove the false claim.** D4 says `mapResponseHeaders` "around the `PublicUploadRoutes` mount in `ApiRoutesTree.scala` ... then applies to the handled `500`". That is false. The mount (`ApiRoutesTree.scala:142`) is inside `handleExceptions` (`:90`), and `mapResponseHeaders` → `mapResponse` → `mapRouteResult` is `fast.map` over the inner future (pekko-http 1.1.0 `BasicDirectives.scala:79-80,121-134`), which does not run on the failed `onSuccess` future. Required:
   - Rewrite D4 to name the mutation as `mapResponseHeaders` adding `Cache-Control` around the whole `ApiRoutesTree.routes` value, **outside** `handleExceptions(topLevelExceptionHandler)` (wrapping `:88`). This is the realistic regression class: a header added globally at the tree.
   - State that the mount-level variant is inert, and why.
   - In tasks.md 2.3(d), drop the mount-level example and the "or around the whole tree" alternative in favour of the single working form. Drop the "if (d) cannot make 1.4 red, label it a structural guard" escape hatch, since a working mutation exists. Keep the escape hatch only if the planner records a concrete reason the whole-tree form fails.
2. **proposal.md "What Changes", second bullet: remove "a malformed id that never matches the route".** Per corrected D4, a malformed (non-UUID) id matches and gets the route's own 404. The only non-matching input, an empty segment, is a 401 or rejection-handler 404 that never enters this route. Reword it to match D4, e.g. "an unknown or non-UUID id `404`, a storage or database failure `5xx`". The delta's "(an unknown id, a malformed id, ...)" wording is fine, because both cases are route 404s.

### Non-blocking notes

- proposal.md "Impact" lists `openspec/specs/image-upload/spec.md` via the delta but not `openspec/specs/pwa-installability/spec.md`, which now also carries a delta. Add it for completeness.
- Round-1 notes (the `pathPrefix` vs `path` suffix match, the follow-up candidate on root-relative panel and markdown image URLs in prod) are still accurately reflected or deferred. Nothing new.
