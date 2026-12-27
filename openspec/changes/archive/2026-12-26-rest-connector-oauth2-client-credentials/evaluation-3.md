## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed commit `9075a3ed550cfeff7dec7db43d1d5d932628cebb` (since the last review: `0e4d2bcc0..9075a3ed5`), live base `ca0b532479c1ac0ace6ec66d132fec6335edfc0f`.

### Phase 1: Spec Review — FAIL

The change request of `skeptic-final-1.md` is met as written: the escaped spellings it measured are now redacted in the error text, the test message and the log line, with red runs and three mutations. But acceptance criterion 3 and
the scenario "An error body that echoes the secret" are still broken for one kind of secret that was redacted before this commit (change request 1), and for one common way of nesting an error (change request 3).

### Phase 2: Code Review — FAIL

Probe specs were run in a throwaway worktree of the reviewed commit.

| Question | Result |
| --- | --- |
| Mixed spellings in one value | Holds: 60,000 random values of `/ \ % " + space u`, digits, letters and non-ASCII characters, each character spelled at random, all redacted whole when text follows them |
| Repeated and overlapping values | Holds: one replacement for an overlap, one each for neighbours |
| Text without a value | Holds: 20,000 random texts come back as the same string |
| Text that ends right after or inside a value | **Fails**: change request 1 |
| Cost | **Fails**: up to 1.2 s for one scrub: change request 2 |
| More than 64 readings redacts the rest | Holds, and errs on the safe side. It is stated in a code comment only |
| `bearer` and `api_key` errors and test messages | Unchanged on 20,000 random texts |
| Google Sheets fetch errors | Unchanged on the same texts |
| Google Sheets test messages | Changed in two harmless ways, see the suggestions |
| Values under 4 characters in test messages | Reaches only requests that carry the attribute: client credentials and Google Sheets. A Google token is never that short, so in practice only a client secret of 1 to 3 characters |

Gates, run by the evaluator:

| Gate | Result |
| --- | --- |
| lint, `format:check`, schema drift, OpenSpec hygiene, Scala quality | exit 0 |
| Jest, connector files (no frontend file changed) | 165 passed |
| Backend: this change's specs, every REST spec, connection test, connector, completion, retirement, Google Sheets, BigQuery and read-limit specs (105 suites) | 1,110 passed, 0 failed |

`issueRepeat` and `CompletionLookupRequest`'s `toString` are correct. `issueRepeat` differs from `issuePage` only in the text for a passed limit.

### Phase 3: UI Review — N/A

No frontend, route or schema file changed since the UI review of `evaluation-2.md`.

### Overall: FAIL

### Change Requests

1. **A whole secret at the very end of the text is not redacted when it ends with `%`, `\`, or `%` and one hex digit.** In `RedactionMatcher.matchEnd`, a position where `truncatedEscape` is true skips `literal` and the other
   readings. The last `%` or `\` of a value that ends the text looks like a cut-off escape, so it is never compared with itself. The match is then lost unless 8 characters came before it.
   - Measured: `scrub("bad secret Pass12%", "Pass12%")` returns the text unchanged. The same holds for `Pass12\`, `Pass%2`, `Pas%2f1%` and `a%`; each is redacted when a character follows it.
   - The connection test decodes the JSON string first, so the secret often ends its text. A 403 with `{"message":"bad secret Pass12%"}` gives the user `It said: "bad secret Pass12%".` The literal replacement before this commit caught this.
   - Required: treat a truncated escape as one more reading beside the others, not instead of them. Add the five values above to `RestTokenRedactionSpec`, at the end of the text and in a test message.
   - Fix the cut inside one character as well: `abcdefgh%C3` for a value `abcdefgh` followed by `é`, and `\ud83d` without its second half, are left in clear after 8 matched characters. `design.md` D3 says a value cut off at the very end is still taken.

2. **Bound the cost of one scrub.** The API chooses the text and the token URL chooses the token, so both can be made hostile. With a 4,096-character text and a 16,384-character token of `\` groups, one warm scrub on this machine takes:

   | Token groups | Text groups | Time |
   | --- | --- | --- |
   | 10 `\` + `x` | 20 `\` + `x` | 168 ms |
   | 30 | 60 | 512 ms |
   | 50 | 100 | 958 ms |
   | 60 | 120 | 1,231 ms |

   It runs on the actor system's dispatcher, and a connection test scrubs twice. The 64-position limit does not help, because these texts stay just below it. The existing case allows 10 s and uses texts that either overflow at once or have one reading,
   so it cannot notice.
   - Required: a real bound, for example a step budget per call after which the rest is redacted (the rule the code already has for 64 readings), or a duplicate check without the inner scan plus a lower position limit.
   - Put the group cases in the spec with a limit that would fail today (250 ms leaves room on CI if the bound is a step budget; asserting the budget itself is better than a clock).
   - Correct "one pass over the text" in `design.md` D3 and state the redact-the-rest rule there.

3. **A token inside a JSON string inside JSON is not redacted.** An API that passes on another service's error body as a string escapes twice. With HTML-safe JSON, the token `tok-AAAABBBB==` reads `tok-AAAABBBB\\u003d\\u003d` and is left whole in the
   error text; `/` written as `\\\/` and `%252F` behave the same. Tokens that end in `=` are common.
   - Required: accept a run of backslashes where one starts an escape (and `%25` repeated before a percent escape), with a spec case. If the owner of the design prefers not to, `design.md` D3 must name nested escaping as not recognised; today it names
     only "other encodings, HTML entities for one".

### Non-blocking Suggestions

- Google Sheets test messages: an echoed `Bearer <token>` is two `[redacted]` instead of one, because the token is replaced before the whole header value. It shows nothing new.
- BigQuery error texts go through the same `scrub`; `changed-files.md` could say so.
