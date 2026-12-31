## Why

A plain `sbt` in `backend/` runs with a quarter of the computer's memory (16 GB here). The documented cap,
`SBT_OPTS=-J-Xmx3g`, does nothing there: the desktop's sbt runner ignores `SBT_OPTS` when `backend/.sbtopts` exists.
Several tickets at once can then use far more memory than planned. Separately, `WebhookSigningSecretBodySpec` fails now
and then, because the server closes a broken request without an answer when the database is slow.

## What Changes

- `backend/.sbtopts` names a new tracked file, `backend/.sbt-heap.flags`, that sets a 6 GB maximum heap for the sbt JVM.
- Any `-Xmx` still wins, so `sbt -J-Xmx8g`, `JAVA_TOOL_OPTIONS=-Xmx6g`, CI and the image build keep their values.
- A small backend test holds the cap and its override.
- The sbt lines in `CLAUDE.md`, `CONTRIBUTING.md` and `MISTAKES.md` say what is true.
- `WebhookSigningSecretBodySpec` accepts a closed connection for the three cases the owner named, and is run once per case
  with the database held. A fourth case with the same fault (an over-long chunked body) stays strict: it needs the owner.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `local-dev-resource-caps`: a new requirement, the sbt JVM's own cap and its one-off override.

## Impact

`backend/.sbtopts`, `backend/.sbt-heap.flags`, two backend specs, three documentation files. No product code, no workflow, no
Dockerfile.

## Non-goals

- Changing the forked test JVM's 3 GB cap or any CI or image-build value.
- Changing how the server ends a broken request.
- Making `SBT_OPTS` work in `backend/`.
- Capping sbt runs outside `backend/`.
