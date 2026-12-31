### Backend

## 1. The cap

- [x] 1.1 Write `SbtHeapCapSpec` (design D4), run it red on the unchanged `.sbtopts`, commit the raw output as `evidence/red-sbt-heap-cap.txt`
- [x] 1.2 Add `backend/.sbt-heap.flags` and the `.sbtopts` line (D1); the spec is green
- [x] 1.3 Show the real JVM: plain `sbt -batch "eval ...maxMemory"` in `backend/` before and after, plus `-J-Xmx3g` and `JAVA_TOOL_OPTIONS=-Xmx5g`,
      in `evidence/real-sbt-heap.txt`; then a one-off clean compile (own empty compile cache) with the plain cap
- [x] 1.4 Repeat the runner matrix on the committed files, `evidence/heap-matrix-after.txt`; compare the CI and image rows with the before file
- [x] 1.5 Mutations of 1.1: `-J-Xmx6g` in `.sbtopts`, `MaxRAM`, flags file removed, another value; each red (`evidence/mutations-sbt-heap.txt`)

## 2. Documentation

- [x] 2.1 `CLAUDE.md`: exactly the one row in design D6 (the new text to the letter)
- [x] 2.2 `CONTRIBUTING.md`: the sbt row, the paragraph below the table, the `CI` sentence
- [x] 2.3 `MISTAKES.md`: the two sbt bullets and the new trap

### Tests

## 3. The webhook spec

- [x] 3.1 Red first: the lock-held tests of the three named cases against the old expectations, raw output in `evidence/red-webhook-slow-database.txt`
- [x] 3.2 Implement design D5 in `WebhookSigningSecretBodySpec`; the whole file green, plus 10 repeats of the three cases
- [x] 3.3 Mutations, each red in a closed case and an answered case where both exist: an unreadable body stored, repeated in the answer, logged;
      an answer of 500 and of 408 instead of 400; the connection closed for a case that is not one of the three (`evidence/mutations-webhook.txt`)
- [x] 3.4 One full backend suite through `run-gate.sh`, with the plain cap; sample the sbt JVM's and the test JVM's heap and resident memory
      (`evidence/full-suite-memory.txt`), and fill the marked place in design D2
- [x] 3.5 Lint, format, Scala quality, test rules, OpenSpec checks; `changed-files.md` names every file in full

## Standing Constraints

- [C1] The webhook case "5,000 chunked bytes" stays strict: only the three cases the owner named may end in a closed connection
