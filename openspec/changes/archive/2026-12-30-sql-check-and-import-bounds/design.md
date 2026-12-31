## Context

HEL-2338 (Stricter read-only check for SQL sources) and HEL-2339 (Bounded checks for dashboard imports). Details in Linear;
measurements and comparisons are kept with the run's private evidence, not in this repository.

## Goals / Non-Goals

**Goals:** a stricter read-only check for SQL sources in every dialect of the shared guard; bounded checks for dashboard
imports and the other requests that share the same helpers; no change for ordinary queries, exports and layouts.

**Non-Goals:** the Snowflake guard (it refuses the word outright), new limits on the number of panels or items, routes,
schemas, migrations.

## Decisions

1. **Column labels by position.** `ReadOnlySqlGuard.intoIsColumnLabel` asks a small helper whether the `AS` before the word is
   the keyword that introduces a label, from the tokens to its left. The other two label rules stay as they are. One rule for all
   dialects of the shared guard; no per-dialect branch.
2. **One id limit per request.** `RequestNameLimits.problem` runs over all ids of an import (panels, layout items, group members) as one
   collection, before anything is built from them; the same check runs in `validateDashboardLayoutPayload` (layout write, repair,
   patch-set preview), over the trimmed ids of all breakpoints together, and in the output-control id check. The existing message and `400` are reused.
3. **Collections for caller-chosen ids.** Where ids are de-duplicated with a mutable hashed collection, use `DistinctNames`
   (already the rule for source column names). `LayoutPolicy.sameItems` compares sorted items. `DashboardLayoutRepair` looks
   items up by panel id (its completeness and moved-item checks) instead of scanning the list per panel.
4. **Layout check in one ordered pass.** `LayoutValidator.violations` sorts items by top edge and compares each only with the items
   still open at that height, using `Long` sums. Up to 1,000 problems the result is exactly the former list, in the former order; at
   1,000 it stops, and `LayoutPolicy.message` says "at least". `isValid` stops at the first problem. The pairwise version in the test uses the same `Long` sums.
   `DashboardLayoutRepair` uses the same bounded message (ten problems shown), and `LayoutValidator.describe` shortens a long id. The shared
   frontend/backend fixture stays the contract.
5. **Tests at the cheapest level.** New spellings join the existing tables of accepted and refused queries. The layout check is
   compared with the plain pairwise version over generated layouts. One route spec covers the import, layout write and repair limits
   and a round trip of a normal export. No browser test. The comparison with real database servers is a one-off proof kept with
   the run's evidence, because CI has no MariaDB.

## Risks / Trade-offs

- A saved query could be refused by a stricter rule: checked against real servers over generated queries; no plain read is affected.
- A layout with more than 1,000 problems gets a shorter message than before; the verdict is the same.
