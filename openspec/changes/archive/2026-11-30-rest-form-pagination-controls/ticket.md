# HEL-1899: REST source form: configure pagination when adding or editing a source

## Description

HEL-1013 added pagination to REST sources: link, next_url, cursor, page and offset, plus a per-source max requests (1..100, default 20). The backend, the REST source schema and the helio-mcp zod schema accept it, but the add-source form (`RestApiForm`) has no way to set it. A user can only configure pagination through the API or MCP.

**Restated scope (owner ruling on the HEL-1899 ticket-drift escalation, `proceed-with-restated-scope`).** Premise validation found that no edit surface for a REST source's config exists. `RestApiForm` is used only by the create-only `AddSourceModal`, and `PATCH /api/data-sources/:id` accepts only `name`. This ticket therefore covers the add-source (create) form only. Editable source config, pagination included, is HEL-1907 and is out of scope here. No backend behaviour change and no migration. Test-only backend specs are allowed.

## Acceptance criteria (restated, binding)

1. The add-source REST form can set, change and clear each pagination style (link, next_url, cursor, page, offset) and its fields, plus max requests (1..100, default 20 when omitted), before create.
2. Client validation matches the backend validator (`RestPagination.parse`) and the schema (`schemas/sources/data-source.schema.json` `RestPagination`, `openspec/specs/rest-source-pagination/spec.md`): same required fields, same bounds, same per-style key set. The bounds are derived from those sources, never restated from memory.
3. The configured pagination reaches the create (and infer/test) request body exactly as configured. A form with pagination unset, or set and then cleared, sends no `pagination` key at all (never a default block). Proven by a seam test against the backend parser and by a live DB row check of the stored source config.
4. Visual check against the running app in both themes, following DESIGN.md (shared components and tokens), at phone width too.

## Original acceptance criteria (as filed)

* The REST source form can set, change and clear each pagination style and its fields, and max requests.
* Validation matches the backend and the schema (`openspec/specs/rest-source-pagination/spec.md`).
* An existing source's pagination round-trips through edit unchanged. (Edit half moved to HEL-1907.)
* Visual check against the running app in both themes, following DESIGN.md.

## Agent notes

* Owner ruling from HEL-1013: a source with no pagination config behaves as before, and the paging warning appears only at create/infer.
* Premise evidence: `.concertino/runs/HEL-1899/evidence/premise-validation.md`.
