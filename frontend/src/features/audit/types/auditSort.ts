// The server-side sort of `GET /api/audit-events` (HEL-2047). The allow-list is pinned to
// `shared-test-fixtures/audit-sort/sort-options.json` (and the schema enums) by `auditSort.contract.test.ts`; the server
// refuses anything else with a 400, so the client never sends a value outside it.

export const AUDIT_SORT_KEYS = ["createdAt", "action", "resource", "actor", "source"] as const;
export type AuditSortKey = (typeof AUDIT_SORT_KEYS)[number];

export const AUDIT_SORT_DIRECTIONS = ["asc", "desc"] as const;
export type AuditSortDirection = (typeof AUDIT_SORT_DIRECTIONS)[number];

/** The sort a request asks for; also the shape of the table's controlled `sortState`. */
export interface AuditSort {
  key: AuditSortKey;
  direction: AuditSortDirection;
}

/** Newest first: what the server does when no sort is sent. */
export const DEFAULT_AUDIT_SORT: AuditSort = { key: "createdAt", direction: "desc" };
