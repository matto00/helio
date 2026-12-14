# HEL-2038: Long assistant replies show "Network Error" but still finish in the background

## Description

Many sends show "Network Error". After one or two page refreshes, or after sending another message, the "failed"
message and the assistant's full reply both show up in the chat. The work succeeded; only the request the browser
was waiting on failed. People retry, see duplicates, or give up on a reply that was coming.

Likely cause (not yet proven): the assistant's reply comes back as one request that only returns after the whole
tool loop finishes. The backend doesn't set a request timeout, so the server's default 20-second limit applies (the
same limit HEL-1997 works around for REST reads). A multi-step dashboard build easily runs longer than 20 seconds.
The server then answers the browser with a timeout error, likely without CORS headers, so the browser reports a bare
"Network Error". The turn keeps running and is saved, which is why a refresh shows it.

This is the short-term fix. Streaming (HEL-721) is the lasting one and should keep these guarantees.

## Acceptance Criteria

- [ ] Confirm the cause: reproduce with a reply that runs past 20 seconds, and check the response the browser gets.
- [ ] A multi-step reply that takes up to a few minutes never shows "Network Error".
- [ ] If the request is still cut off, the chat keeps showing that the assistant is working and picks up the saved
      reply without a manual refresh. No duplicate turns.
- [ ] A real failure shows a clear error message, never a bare "Network Error".
- [ ] A test covers a reply that runs longer than the old limit.

## Owner ruling (2026-12-14, relayed by the driver; recorded in the driver's overnight queue file)

- Any per-route timeout on the converse route stays UNDER Cloud Run's 300 s default, plus client recovery that
  re-fetches the saved reply (no duplicate turns, idempotency key from HEL-698).
- NO infra or deploy change (no Cloud Run `--timeout`, no `infra/` or workflow deploy edits).
- Anything needing more than 300 s is HEL-721's job (streaming).

## Agent notes (from the ticket)

- Frontend: `frontend/src/features/assistant/services/assistantConversationsService.ts` `converse()` is one
  blocking POST to `/api/assistant-conversations/:id/converse` that returns the whole transcript.
- Backend: `backend/src/main/resources/application.conf` sets no `pekko.http.server.request-timeout`, so Pekko's
  20 s default applies. Route: `backend/src/main/scala/com/helio/api/routes/assistant/AssistantConversationRoutes.scala`.
- Options: `withRequestTimeout` on the converse route only (stay under Cloud Run's 300 s default), and make sure the
  timeout response carries CORS headers (see the HEL-750 note in application.conf).
- Client recovery: on a timeout or network error after send, re-fetch the conversation (HEL-698 idempotency key)
  instead of marking the message failed.
- Related: HEL-1997, HEL-1887, HEL-721.
