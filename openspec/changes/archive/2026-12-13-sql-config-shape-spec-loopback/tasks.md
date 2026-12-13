## Standing Constraints

- [C1] Never run a mutation (or combination) that gets past both validateConfigShape and buildJdbcUrl against the ORIGINAL spec (publicResolver would dial 93.184.216.34); record it as not run.

## 1. Tests: red first

- [x] 1.1 Run the ORIGINAL `SqlConnectorConfigShapeSpec` green; apply each design D5 mutation (a)-(g), (i), (j) one at a time, run the full spec file, record result per test in `mutations.md` (original column); revert each; record (h) as "not run: would dial 93.184.216.34" (D5a), never run it here
- [x] 1.2 Add a red-proving probe: commit a `.txt` capture of the original spec staying GREEN under mutation (c) (and any other mutation it misses) as the red evidence for the gap

## 2. Tests: spec change

- [x] 2.1 Replace `publicResolver` with a per-test recording resolver (D1); assert zero calls in every `connect`/`execute`/`testConnection`/`checkConfigEgress` refusal case; restructure the `connect` case to `Try` + listener, zero-calls, failure-type/message asserts in that order (D3)
- [x] 2.2 Pin each `checkConfigEgress` URL-syntax case to the `Egress refused: Invalid host:` branch and its sub-branch (charset vs URI) per host (D2)
- [x] 2.3 Change the default `cfg` host to `db.example.invalid` (D4)
- [x] 2.4 Confirm no remaining public literal: `grep -n "93.184\|getByName" SqlConnectorConfigShapeSpec.scala` returns nothing

## 3. Tests: mutation ledger

- [x] 3.1 Run the NEW spec green; re-apply each mutation (a)-(j) and any added variants (including (h), new spec only, recording the failing assertion and the exception it threw), run the full spec file, record result per test in `mutations.md` (new column) with the failing assertion; revert each
- [x] 3.2 Confirm every pre-existing assertion (accept and refuse cases, listener included) is red on its own mutation under the new spec; state any that was green before and red now
- [x] 3.3 Confirm the final diff touches only the spec and this change dir (`git diff --stat`)
