## Evaluation Report — EVAL_CYCLES=1 (evaluation-6.md)

Reviewed `8762640dfd44b832bf049fd45d7fa17282b51b05` (PR #1584) against live base `20e0bbe360ca8c9fa855b3bf297072a3f6aa7034`. Scope: the one
commit since the PASS of evaluation-5, which answers `skeptic-final-2.md`.

### Phase 1: Spec Review — PASS
- The skeptic's change request is met: U+FFFF is refused wherever U+0000 is, in names, values and the root selector.
- Both copies of the delivery-bounds text, the scenario, the live spec's selector rule, the design and the api-contract skill name
  the character. V170 is still free on `origin/main`.

### Phase 2: Code Review — PASS

**Live server, both forms.** Each case was sent to a source holding one good row, then previewed:

| Body | Answer | Earlier row |
| --- | --- | --- |
| Escaped, in a value, a top-level name, a nested name, a nested value (either letter case) | 422 | still previews |
| Raw, inside a value or a name | 422 | still previews |
| Raw after a complete body: alone, before junk, before more rows | 422 | still previews |
| Raw at the start, between tokens, or as the whole body | 422 | still previews |
| U+FFFE (raw, escaped), U+1FFFF, and the plain text `\uffff` with an escaped backslash | 200 | replaced, and reads back as sent |

All thirteen refusals carry the same fixed message. A raw U+FFFF with a wrong token gets the usual `401`. A create with a raw one in the
selector is `400`; the spec test covers the escaped one, also `400`.

**The raw-body check:**
- **Order.** It runs in `WebhookPayloadReader.read`, which is reached only after the token, type, rate and length checks, and
  only once the parse reservation is held. It sits between the UTF-8 decode and the parser, so nothing can be cut off unseen.
- **Cost.** One `indexOf` over the decoded text, with no allocation. At 2 MiB with the character last, the whole refused request
  took 16 to 20 ms median; an accepted 2 MiB delivery takes 38 ms. So it is cheap, and refusing here saves the parse.
- **Release.** 200 refused 2 MiB bodies, eight at a time, were all `422` with no `503`, and eight good deliveries right after were
  all `200`. The refusal takes the same return path as every other one.

**The shared rule and the round-trip test.** `storableText` gains one comparison and still serves names, values and the selector. The new
test sends every BMP code as an escape, in a name and in a value, and parses the stored text back the way the engine does. It also
pins the refused set to exactly U+0000, the surrogates and U+FFFF, so a rule that is too wide fails as well. Both committed red runs
fail for the right reason, including `[{"a":1}]` being stored from a longer body.

An escaped U+FFFF outside the selected rows is accepted. That is correct: that text is never stored.

| Gate, run by me on this commit | Result |
| --- | --- |
| `lint`, `format:check`, `typecheck`, `check:schemas`, `check:openspec`, `check:scala-quality` | exit 0 |
| `*Webhook*`, `api.routes.sources`, `services.sources` | 1,309 passed |

I did not run Jest, e2e or the other backend packages: the commit changes no frontend file and only one backend source file. PR CI
runs them on this head; when I finished, most checks were still running and none had failed.

### Phase 3: UI Review — N/A for this commit
No frontend, route or schema file changed. I used the live server for the checks above. It is stopped, the test user is deleted, and
the server log held no token.

### Overall: PASS

This is a verdict on the change, not permission to merge.

### Non-blocking Suggestions
- `WebhookIngestBoundsSpec`, the test "refuse a U+FFFF in a value or a name and keep the earlier rows readable": its comment says the raw
  character "is already a 400". It is now `422`, as the next test shows. Fix the words if the file is touched again.
