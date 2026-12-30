## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Reviewed commit: 387733ce59615cd30d8ee8910dfd1c64e43e2807, base 7e0506f5b87f5d2d81da14a78c43741ba17e23ec (origin/main).
Scope: only what changed since the PASS in evaluation-1.md on 933c1a639.

### Phase 1: Spec Review — PASS

- `4391e9574` changes comments only: the R2 comment in `WideRowRunSameHashSpec` and one word in the header of `WideRowConsumersSameHashSpec`, plus
  evaluation-1.md. Both comments are now true.
- The merge has no conflict and no hand edit: `git merge-tree` of its two parents gives exactly the committed tree (72ccedb59). None of this
  ticket's own files changed in it.
- `WebhookSigningSecretBodySpec` is the same blob as on origin/main (e4a213e35). No diff to origin/main in `backend/src/main`, `frontend` or `schemas`.

Issues: none. `changed-files.md` does not list `WideRowConsumersSameHashSpec.scala` (one comment word); not blocking.

### Phase 2: Code Review — PASS

**The full backend suite, read from its log** (`backend-test-1798623539699-682234.log`, commit 387733ce5): 1605 suites, 16,987 passed, 2 failed, 27 canceled,
exit status 1. The gate itself is therefore red. The canceled titles I read are gated measurements and memory probes.
All specs of this ticket ran in it and passed. R2 excess 0.05 (limit 0.50), R1 control 0.15 (limit 0.80), and every same-hash probe passed on its fast path.

**The two failures are not caused by this change.** Both are in `AuthorizationCodeTokensSpec`.

- The spec, its harness chain (`ConnectorSignInApiHarness`, `ClientCredentialsApiHarness`, `CorsExposeApiBase`) and its fakes use none of the helpers changed
  here. The spec is unchanged from main and was already on the old base.
- The log shows how it failed. The harness gives the token client a 2 s deadline. In the "re-keyed" case the fake provider holds the
  renewal's answer while its hook sends the re-key request. The hook built its routes at 01:09:24.958. At 01:09:26.954 the client logged
  `deadline`, and the test failed with 30 rows against 28. At 01:09:27.074, after that failure, the log has "Could not resolve host 'token.fake.test'".
- The likely cause is that the hook was waiting on a real DNS lookup that took about 2 s. That is an inference from the times; I did not plant a slow lookup to prove it.
- The second failure (`access-[5]` against `access-[3]`) comes directly after it, on the same shared provider, while the first test's hook was still finishing. A knock-on is
  the likely explanation, also not proven.
- `authcode-alone.txt`: 24 passed, 0 failed. That shows it can pass on this code, not that it is stable.
- Main's #1632 did touch the callback route this spec signs in through, but only to pass a name for a log line. Nothing in that explains a 2 s wait.

check:scala-quality passes on this head, and Prettier is clean on the files I checked. I ran no test again, as asked.

Issues: none in this change.

### Phase 3: UI Review — PASS

`mode.ts` is unchanged since evaluation-1.md, where its six Discard cases passed. The merge brought main's own connector dialogs, which are not this ticket's; not run again.

### Overall: PASS

### Change Requests

none

### Non-blocking Suggestions

- Tell the driver about `AuthorizationCodeTokensSpec` as a new candidate flake, with the times above: "leave no grant, state or token row when the Connector is
  re-keyed to another client meanwhile" and, after it, "leave a newer sign-in alone when the old renewal is answered with new tokens". A test that does
  a real DNS lookup inside a 2 s deadline can fail again, on CI too. It is not one of the eleven.
- The PR should say that the full suite ended with 2 failures, name them, and say why they are not from this change.
- The suggestions of evaluation-1.md about the PR text still stand: ten of eleven, the two `SqlRowReaderSpec` tests, the uncovered late-answer case, the plain
  `ListAppender` specs.
