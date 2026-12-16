## Context

A planning probe on copies of the two files (origin/main a0e7e124d, npm 10.9.8, node 22.23.2) ran
`npm install vite@8.1.7 --save-dev --package-lock-only --ignore-scripts`. The lockfile stays at 975 entries and 18
packages move, all `dev`:

| Package | From | To | Why |
| --- | --- | --- | --- |
| `vite` | 8.1.6 | 8.1.7 | the patch |
| `rolldown` | 1.1.5 | 1.1.8 | vite 8.1.7 requires `~1.1.7`; npm resolves the newest match |
| 15 `@rolldown/binding-*` | 1.1.5 | 1.1.8 | rolldown pins them exactly |
| `@napi-rs/wasm-runtime` (nested in the wasm32-wasi binding) | 1.2.5 | 1.1.6 | rolldown 1.1.6 and later pin it exactly |

The `<root>` lockfile entry also mirrors the new floor. `npm audit` then reports no vulnerability.

## Decisions

1. **npm writes both files, never a hand edit.** `npm audit fix` is rejected because it may move other packages.
2. **Keep rolldown 1.1.8, not 1.1.7.** It is what npm resolves, and its only change over 1.1.7 is a fix for the
   linux-x64-gnu binding on baseline x86-64 CPUs, the binding CI and Docker use. Forcing 1.1.7 would need an override.
3. **The wasm-runtime downgrade is accepted.** It is upstream's own exact pin, and is used only by the wasm fallback.
4. **Proof of scope is an entry-by-entry comparison** of every lockfile `packages` entry with the base commit. The
   allowed differences are the 18 packages above and the `<root>` mirror. Anything else is a stop.
5. **Supply-chain check** for every moved package: `resolved` and `integrity` equal the registry's values, and publisher,
   publish date, install scripts and SLSA provenance (repository and workflow) compare sanely with the previous version.
   The rolldown provenance ref moves from `main` to the `v1.1` maintenance branch, which rolldown set up in 1.1.6.

## Risks / Trade-offs

- [The bundler moves, so shipped bytes may change] -> build base and head the same way, compare the file list, sizes and
  the HTML pages, explain differences, and run `npm run e2e:prod-build`.
- [A lockfile written on one machine can drop other platforms' bindings] -> the comparison requires all 15 to remain.

There is no UI change, so there is no visual check beyond the app loading from the dev server and the production build.
