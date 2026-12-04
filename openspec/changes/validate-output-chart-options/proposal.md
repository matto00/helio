## Why

An Output config write accepts any `chartOptions` content: only `chartOptions.histogram.binCount` is checked (HEL-1311).
A typo such as `chartOptions.bar.stacked` (the product reads `bar.stacking`) is stored silently and never rendered, so
an agent writing through helio-mcp `add_output` / `update_output` gets no signal. HEL-1766 closed the same gap for
`filter` step configs; this closes it for chart options.

## What Changes

- Every Output config write judges `chartOptions` against the keys and value types the product actually reads, per
  chart type (`line`, `bar`, `pie`, `scatter`, `histogram`). An unknown chart-type entry, an unknown option key or a
  wrongly typed / out-of-range value is a 400 naming the key path (e.g. `chartOptions.bar.stacked`).
- The message names paths from our own vocabulary, echoes an unknown key name only when it is a short plain identifier,
  and never echoes a request value (HEL-1924/HEL-1937).
- The existing tolerance rule extends to `chartOptions` paths: a path re-sent with the value already stored is not
  judged, so stored Outputs holding such keys keep loading, rendering, updating and rolling back.
- `schemas/` Output request contracts, the backend `KeysDoc`, and helio-mcp `add_output` / `update_output` descriptions
  document the accepted shape.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `output-routes-api`: Output config writes validate every `chartOptions` key and value type (new requirement).

## Impact

- Backend: `OutputConfigValidation` (shared by create, update, single-call pipeline create, patch-set apply/preview,
  pipeline draft save); one new chart-options rules object.
- Contracts: `schemas/outputs/create-output-request.schema.json`, `update-output-request.schema.json`,
  `schemas/pipelines/create-pipeline-transactional-output-request.schema.json`.
- helio-mcp: `src/tools/outputsDocs.ts` (4096-character description cap applies).
- Frontend: no behaviour change; a seam fixture proves the chart-options editor's output passes the server.

## Non-goals

- Checking that `scatter.sizeField` / `colorField` name a real column (capabilities-time concern, as for
  `fieldMapping`).
- Rewriting or migrating stored Outputs that already hold unknown keys.
- Panel `appearance.chart` styling (legend, tooltip, colors), which is not Output config.
- Adding a `bar.stacked` option: it is a typo of the existing `bar.stacking`.
