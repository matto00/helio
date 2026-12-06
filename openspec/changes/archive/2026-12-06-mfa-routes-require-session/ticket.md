# HEL-1995: MFA routes: require a session (a PAT can enroll, disable and regenerate backup codes)

## Description

Follow-up from HEL-1858. That work found this but did not fix it, because it was out of that ticket's scope.

### Why

The authenticated MFA routes are mounted in the same block as every other authenticated route, so a session or a PAT is accepted: status, enroll, enroll/confirm, backup-codes/regenerate and disable under `/api/auth/mfa/`.

A leaked PAT can therefore disable MFA on the account or regenerate its backup codes. HEL-1858 closed the same gap for token create and revoke.

## Acceptance criteria

- [ ] Every authenticated `/api/auth/mfa/*` route returns 403 to a PAT caller and changes nothing.
- [ ] A session caller behaves exactly as today.
- [ ] Test through the real routes, red first.

## Agent notes

- origin_kind: followup; origin_ticket: HEL-1858. Owner ruled standalone (2026-12-06), Platform Readiness security queue.
- Routes: `backend/src/main/scala/com/helio/api/routes/auth/MfaRoutes.scala` (`authenticatedRoutes`), mounted from `ApiRoutesTree.scala`.
- Precedent: HEL-1858 guards on `user.tokenId.isDefined` in the service. If `ServiceError.Forbidden` producers are added, update the pin in `ExistenceNotLeakedRows.scala` and `forbidden-classification.md` together.
- The public `POST /api/auth/mfa/verify` route is unauthenticated and out of scope. HEL-499's lockout (failed MFA verify codes count, charged before the check) must stay intact.

## Driver brief

The binding driver brief and constraints C1-C14 for this run are at
`/home/matt/Development/helio/.concertino/scratch/HEL-1995/driver-brief.md` (main checkout). Every sub-agent reads it.
