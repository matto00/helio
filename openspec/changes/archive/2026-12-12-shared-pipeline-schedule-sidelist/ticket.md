# HEL-2096: Show a shared pipeline's schedule in the grantee's side list

## Description

Found while delivering HEL-2077. After HEL-2077, a grantee sees pipelines shared with them in the side list, but no
schedule appears for those pipelines. Their own pipelines show one.

`GET /api/pipelines/:id/schedule` already admits editor and viewer grantees (HEL-1837), so the data a grantee may read
exists. The HEL-2077 lane rated wiring it into the list as large.

## Acceptance Criteria

- A grantee's side list shows a shared pipeline's schedule the same way it shows their own, read-only.
- Schedule write controls stay owner-only.
- The list does not make one schedule read per pipeline. Show the statement count for a list of many shared pipelines.
- A revoked grant drops the schedule along with the pipeline. Prove it on a harness that enforces RLS.

## Related

- HEL-2077 (shared pipelines in grantees' folder lists, `GET /api/pipelines?include=shared`)
- HEL-1837 (grantee schedule read: `GET /api/pipelines/:id/schedule` admits owner/editor/viewer; PUT/DELETE owner-only)
