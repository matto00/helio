# HEL-1945: HEL-1944 wave 1: split helio-mcp files over ~400 lines

## Description

Wave 1 of HEL-1944. Split every tracked file under `helio-mcp/` that is over the CONTRIBUTING.md ~400-line
limit, with no behaviour change.

## Acceptance criteria

* Re-measure at start: every tracked `.ts` file under `helio-mcp/` over 400 lines (15 at 7b07fac3d). Record the
  before and after line counts in the PR.
* Split each file into cohesive units: no behaviour change and no public tool-surface change. Tool names,
  descriptions and schemas stay byte-identical unless a split forces a module path change.
* The full helio-mcp jest suite (run from the repo root), typecheck and lint stay green. Golden files are unchanged.
* `CredentialSurfaceEnumerationSpec` still passes, with no new "credential" string under `helio-mcp/src`.
* Fold in any open split ticket for these files, and close it as a duplicate of HEL-1944.

## Agent notes

* Owner ruling 2026-12-02: HEL-1944 runs as area waves, one PR each. Order: helio-mcp, scripts+e2e, frontend,
  backend tests, backend main.
* Refactor discipline: structure only. A bug found while splitting becomes a separate ticket; it is not fixed inline.
* The MCP deploy is the owner's.
* Driver override for this ticket: the run closes HEL-1945 only (never HEL-1944). Open split tickets for these files
  are raised to the driver in an escalation to close as duplicates; this run does not close them itself.
