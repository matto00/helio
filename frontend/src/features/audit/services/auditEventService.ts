import type { PagedResult } from "../../../types/models";
import { httpClient } from "../../../services/httpClient";
import type { AuditEvent, AuditEventFilters } from "../types/auditEvent";
import type { AuditSort } from "../types/auditSort";

/** `GET /api/audit-events` — owner-scoped, paginated, optionally filtered and
 *  sorted (HEL-488, HEL-2047). `filters`/`offset`/`limit`/`sort` are all
 *  optional; an omitted filter imposes no additional restriction server-side
 *  and an omitted sort means newest first. The server sorts across ALL of the
 *  caller's events before paging. */
export async function fetchAuditEvents(
  filters: AuditEventFilters = {},
  offset?: number,
  limit?: number,
  sort?: AuditSort,
): Promise<PagedResult<AuditEvent>> {
  const params: Record<string, string | number> = { ...filters };
  if (offset !== undefined) params.offset = offset;
  if (limit !== undefined) params.limit = limit;
  if (sort) {
    params.sort = sort.key;
    params.direction = sort.direction;
  }

  const response = await httpClient.get<PagedResult<AuditEvent>>("/api/audit-events", { params });
  return response.data;
}
