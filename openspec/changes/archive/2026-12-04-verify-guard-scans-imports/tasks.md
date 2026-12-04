## Standing Constraints

- [C1] The derived-set guard never asserts an exact hard-coded module list: only non-empty, contains verify.ts, contains verifySupport.ts (design-gate round 1).

## 1. Red-first evidence

- [x] 1.1 With the ORIGINAL guard, add a write literal to verifySupport.ts, run the full verifyPayloads.test.ts, record that it stays green (the gap) as .txt evidence, revert
- [x] 1.2 Write the new derived-set guard tests first; run them before the walk exists and commit the red transcript as .txt

## 2. Tests

- [x] 2.1 Implement the transitive relative-import walk from verify.ts (scripts/ only, .js→.ts, unresolvable specifier fails); confirm by inspection the five modules are found (no exact-list assertion, per C1)
- [x] 2.2 Scan every derived module except verifyPayloads.ts for non-read tool literals, reporting "<file>: <tool>"; verify green on the clean tree
- [x] 2.3 Add non-vacuous assertions (non-empty, contains verify.ts and verifySupport.ts); verify by a temporary parser break that they go red
- [x] 2.4 Mutation 1: write literal in verifySupport.ts → red naming it; remove → green; commit both transcripts as .txt
- [x] 2.5 Mutation 2: new scripts/ module imported by verify.ts with a write literal → red; remove → green; commit transcripts as .txt
- [x] 2.6 Label the describe/test as a guard proven failable by mutation, citing the evidence files; one comment sentence noting the whole-file verifyPayloads.ts exemption (a non-build* helper there is not scanned)
- [x] 2.7 Run root jest for helio-mcp, root lint, helio-mcp typecheck and build; all green; keep every touched file under ~400 lines
