## Evaluation Report — Cycle 7 (evaluation-7.md)

Reviewed commit: `ce1682f1da9dbd2f5a044c7290b3f0910e546380`, only what changed since `f24d57fe8`. Live review base: `0d0471b64ec8043b091af3e4c476ec68a198098c` (no `git fetch` was run by me).

### Phase 1: Spec Review — PASS

**Squash and archive.**

- `git diff f24d57fe8 216923b69` shows nothing outside `openspec/`.
- The change files moved unchanged. Two late gate reports were added, and `files-modified.md` was dropped, which no archived change on this branch keeps.
- Every requirement and scenario line of the three spec deltas is in the main specs.

**Merge.** It brings in exactly the files of HEL-2173 (vite 8.1.7) and had no conflicts. The only package file that differs from origin/main is the root `package.json`, by this PR's two npm scripts.

### Phase 2: Code Review — PASS

**The shared extractor.**

- On the four built pages it returns the same scripts as the old one.
- It catches `</script >`, `</script foo>`, `</script/>`, a tab or newline before `>`, and upper-case or mixed-case tags. It does not stop at `</scriptx>`, which is right.
- The check, the jest test and the e2e spec all import it. The selftest covers it through the check.

**My mutations, each restored:**

| Mutation | Result |
|---|---|
| end tag allows only spaces | selftest fails on `</script foo>` only |
| extractor case-sensitive | selftest fails on `<SCRIPT>` only |
| API origin not checked in `connect-src` | selftest fails on "a different API origin" |
| API origin matched by prefix, not equality | selftest still passes (see suggestions) |

**`connect-src` is exact equality.** On the real config, `https://api.helioapp.dev.evil.example`, `https://api.helioapp.dev/x` and the same lookalike for the MCP origin are all refused. The behaviour is the same as before the rewrite.

**Gates run by me on vite 8.1.7:** fresh build, hosting-headers and landing-build with selftests, jest `hosting` and `landing` (132 of 132), lint, format:check, typecheck, e2e types, openspec, spec-structure, precommit-ci-parity: pass. On PR #1513, CodeQL, its four analyses, `security` and the frontend jobs are green for this head.

### Phase 3: UI Review — PASS

- All 20 `@prod-build` specs pass on the vite 8.1.7 build.
- Each built page has exactly one font script, `sha256-JIcrKd+1S4ZH06bm+PGA0k0+tIosgoGVmCS8dfSg5ys=`, and that hash is in the policy.

### Overall: PASS

### Non-blocking Suggestions

- MINOR: the extractor skips a script with a `data-src` attribute, because `\bsrc` matches inside `data-src`. A browser would run that script inline. No Helio page has one, and this was so before the change; I missed it earlier.
- MINOR: no selftest case pins the exact match of a `connect-src` origin, so a prefix match would go unnoticed. A lookalike-host case would cover it.
- MINOR: `docs/deployment.md`, "Enforcing later", points to `openspec/changes/frontend-security-headers/design.md` "until that change is archived". It is archived now, so that path is gone. The sentence still reads correctly and the full checklist is in the docs.
