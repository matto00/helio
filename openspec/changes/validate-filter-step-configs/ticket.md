# HEL-1766: helio-mcp: filter step docs are truncated and bad filter configs are accepted silently

## Description

The `add_pipeline_step` description is cut off before the filter step's config, and the filter accepts wrong shapes with no error.

* Operator "neq" was accepted and matched 0 rows. "!=" works.
* A flat `{field, operator, value}` config was accepted and passed all 25 rows. The working shape is `{combinator, conditions:[...]}`, found only by reading another pipeline.
* `analyze_pipeline` flagged neither.

**Impact:** wrong data with no error. 5 filters had to be rewritten on Nov 17.

**Fix direction:** validate step configs at write time and reject unknown operators and shapes. Move per-step config docs somewhere that isn't truncated, such as a per-type schema lookup. Concise workspace context also drops step configs, so there's no example to copy.

**Seen:** 3 sessions on 2 days (Nov 10 build; Nov 17 scope build and Engage panels). The description loaded on Nov 18 still cuts off.

**Related:** HEL-617 (backfill `add_pipeline_step` description for text/datebucket ops), same truncation family. A cousin seen once: `chartOptions.bar.stacked` on `add_output` was accepted without any check.

## Acceptance criteria (from the delivery brief)

1. The backend validates filter step configs at WRITE time on every path that writes a step config (step create/update routes, `POST /api/pipelines` single-call, apply-proposal / combined proposal, patch-set apply, draft-save, and any other path found by enumeration, not assumption) and rejects an unknown operator and a non-`{combinator, conditions}` shape with a 4xx naming the field path, echoing no request input beyond the operator token (HEL-1924/HEL-1937). `analyze` reports an invalid stored filter config rather than passing it.
2. Agents can read every step type's config contract untruncated: verify where and why the description truncates (MCP client limit vs our own text), and move per-type config docs somewhere not truncated (a per-type lookup tool), with a test that fails if the filter docs are cut again.
3. The canonical operator set is derived from the engine's filter evaluation code, not from docs. `neq` is accepted as an alias only if the engine already treats it so.
4. Existing stored pipelines: a stored invalid filter config must not make an existing pipeline fail to load or run differently without an explicit decision; re-saving existing pipelines must keep working (escalate if not).
5. The frontend filter editor keeps working (its jest plus an e2e that saves a filter).
6. Red first (committed as .txt) plus mutations.
7. Say whether HEL-617 is now covered. Note the `chartOptions.bar.stacked` cousin; do not expand scope to `add_output`.
