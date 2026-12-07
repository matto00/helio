# HEL-1862: Assistant test_connection can be steered by prompt injection to send data out

## Description

Found in the Nov 24 pre-release security review. Each piece is in the code; the full attack path is inferred.

### Why

* `services/assistant/AssistantToolExecutor.scala:106,185` runs `test_connection` with no user confirmation. It makes an outbound REST or SQL request to any public host, with a URL, headers and body the model chooses.
* Untrusted text reaches the model through `get_resource`, which includes up to 5 sample rows per Output (`WorkspaceContextService.scala` ~400) from third-party APIs or CSVs, and through dashboards shared by other users (`WorkspaceSearchService.scala:186-196`).
* A crafted row could get the assistant to send workspace data to an attacker's host.

## Acceptance criteria

- [ ] `test_connection` needs the user's approval in the UI, or is limited to hosts already saved as the user's connectors.
- [ ] The assistant system prompt marks tool results and row data as untrusted.
- [ ] A test shows an injected instruction in sample rows doesn't cause an outbound call to a new host.

## Driver brief notes (claims, verified in premise-validation.md)

- Product call (approval vs saved-host allowlist vs combination) is escalated in Planning; the owner's ruling is recorded below once answered.
- The injection test must be deterministic: a scripted model transport, no live model call, no ANTHROPIC_API_KEY.
- Avoid HEL-1863's files (`AskAccess`, ask routes, dashboard read paths) and HEL-1987's (`SourceReadLimits`, SQL/REST read paths).

## Owner ruling (2026-12-06, escalation answered via chat, recorded as `c-saved-plus-typed-hosts`)

Option (c). `test_connection` runs directly only for (1) hosts of the user's own saved connectors / rest_api / sql
sources, or (2) hosts that appear in the text of the user's OWN messages in this conversation (never tool results, row
data, shared content or web_search results). Any other host is refused, and the tool result tells the model to ask the
user to paste or confirm the URL. Backend only, no UI, no migration. AC1's "the user's approval in the UI" is read as
the user's own typed message; the PR states that reading. "Host" must be defined precisely (scheme/host/port, IDN,
IP literals, trailing dots, case, userinfo tricks, SQL host:port) and the tricky forms tested red first.
