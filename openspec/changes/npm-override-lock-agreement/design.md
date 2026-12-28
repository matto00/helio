## Context

Reproduced in scratch copies with npm 10.9.8 and CI's 10.9.9, `--ignore-scripts`:

| Root tree                      | `npm ci`                                                                      | `npm ls --package-lock-only --all` |
| ------------------------------ | ----------------------------------------------------------------------------- | ---------------------------------- |
| main                           | passes                                                                        | fails: brace-expansion invalid     |
| #1615                          | fails: lock file's brace-expansion@1.1.22 does not satisfy brace-expansion@2.1.8 | fails: the same                    |
| main without the override      | passes                                                                        | passes                             |
| #1615 without the override     | passes                                                                        | passes                             |

`frontend/` and `helio-mcp/` pass everywhere.

**Why main passes and #1615 does not.** On both trees npm sees that 1.1.22 breaks the override and resolves 2.1.8. It places it in the highest free slot. On main `node_modules/brace-expansion` is free, so 2.1.8 goes there; the nested 1.1.22 still hides it from `minimatch`, nothing can reach it, npm prunes it, and the comparison with the lock file sees no change. In #1615 `typescript-eslint` moved to 8.77 and a hoisted 5.1.6 fills that slot, so 2.1.8 replaces the nested 1.1.22 and the comparison fails. (Traced through npm's own tree builder.)

**Is main exposed?** No. The override came with HEL-707 (#404) for GHSA-mh99-v99m-4gvg and GHSA-rgw5-rvv9-x895, fixed in 1.1.17 and 1.1.18. The later ones (6j4f, qhr7, q2hr) are fixed in 1.1.19, 1.1.20 and 1.1.21. The security job reads the locked versions, not the overrides, so it judged 1.1.22 correctly.

## Decisions

1. **Remove the override; do not force it.** `minimatch` 3.1.5 asks for `^1.1.7` and gets a patched 1.x. Forcing 2.x would change the tree, put `minimatch` on a major it does not ask for, and gain nothing. The lock file does not change: `npm install --package-lock-only` on main without the override writes the same bytes.
2. **The check asks npm.** `scripts/check-npm-lock.mjs` runs `npm ls --package-lock-only --all --json` in the three directories and fails on any reported problem. It needs no network, no `node_modules` and no dependency, and takes about 0.75 s in total. Rejected: comparing ranges in our own code. It is faster, but it has to repeat npm's rules for nested, versioned and `.` overrides, and semver, and would be wrong in cases nobody sees.
   - It fails closed: no `npm`, output that is not JSON, or a non-zero exit without a listed problem is a failure.
   - The result must not depend on the caller: dev dependencies are included explicitly, since `NODE_ENV=production` or an `omit` setting would drop the very packages in question, and `--depth=Infinity` and `--no-link` stop a `depth` or `link` setting from hiding them.
   - npm 11 does not report this mismatch (11.21.3 passes on main and on #1615, both `ls` and `ci`). So the check means something only under the npm that CI installs with. If CI moves to an npm that does not report it, the self-test's mismatch case goes red, and the check can be removed or replaced then.
3. **CI only, not the hook.** CI cannot be bypassed and uses the npm version that matters. The steps sit next to `check:dependabot` in the `frontend` job.
4. **The self-test** builds small `package.json` + lock pairs in a temporary directory. Cases: agreement passes; an override the lock ignores fails, naming the package and the directory, with the top-level slot free (main's shape, which `npm ci` accepts); the same with `NODE_ENV=production`; an unreadable lock file fails. Every negative case asserts the reason text.

## Risks

- The check reports any invalid or missing edge, not only overrides. All three trees are clean today, on main and with #1615's bumps, once the override is gone.
- #1615 may have other problems behind the failed install. Dependabot refreshes it after this merges; its branch is not touched here.
