## 1. Red first (C12)

- [x] 1.1 Planted-name red: build a fixture tree under the main checkout's `.concertino/scratch/HEL-1896/` with one Scala file containing an inline `org.scalatest.BeforeAndAfterEach` mixin; run `node scripts/check-scala-quality.mjs <fixtureRoot>` on the UNCHANGED guard and record the exit-0 output (the defect) as `evidence/red-planted.txt` under the change dir.
- [x] 1.2 Add the selftest red case (`org.scalatest.` inline mixin) and green case (`import org.scalatest...`) to `scripts/check-scala-quality.selftest.mjs`; run `node scripts/check-scala-quality.selftest.mjs` against the unchanged guard, record the failing output as `evidence/red-selftest.txt`.
- [x] 1.3 Commit the red evidence and the selftest cases before touching `scripts/check-scala-quality.mjs` (if the hook refuses, keep the .txt evidence and note it).

## 2. Implementation

- [x] 2.1 Add `"org.scalatest."` to `FQN_PREFIXES` in `scripts/check-scala-quality.mjs`.
- [x] 2.2 Replace the inline name in `backend/src/test/scala/com/helio/services/insights/InsightRenderServiceSpec.scala:34` with a top-of-file `import org.scalatest.BeforeAndAfterEach`.
- [x] 2.3 Leave `backend/scripts/check-scala-quality.mjs` untouched; record the proof that it is unused (grep of the tree for callers) as `evidence/backend-copy-unused.txt`.

## 3. Green and mutation

- [x] 3.1 Planted-name green: same fixture tree, fixed guard -> exit 1 naming the planted line; remove the planted line -> exit 0. Record both in `evidence/green-planted.txt`.
- [x] 3.2 `npm run check:scala-quality` on the branch: selftest passes and the tree is clean. Record in `evidence/green-check.txt`.
- [x] 3.3 Mutation: temporarily remove `"org.scalatest."` from `FQN_PREFIXES`, run `npm run check:scala-quality`, confirm non-zero exit from the selftest; restore. Record in `evidence/mutation.txt`.
- [x] 3.4 Compile and run `InsightRenderServiceSpec` (sbt, `-J-Xmx3g`, `nice -n 19`, lane DB per C14, ANTHROPIC_API_KEY empty); record the summary in `evidence/insight-spec.txt`.
