# HEL-2221: Helio's own request settings with many same-hash names slow the backend

## Description

HEL-2212 limits names that share one String hash code in data Helio reads. The same trick still works in settings a user sends Helio directly: REST headers and params, rename and cast configs, and dataset column lists all become Scala `Map[String,String]`. 16,000 names that share a hash cost about 0.9 s of backend CPU per request.

Fix: apply the same same-hash limit (`SourceReadLimits.tooManySameHash`, refused with no name quoted) where these request bodies are decoded, or use a map that does not degrade.

origin_kind: followup
origin_ticket: HEL-2212

## Acceptance Criteria

(Derived from the description and the driver brief; the brief's statements were verified in premise-validation.md.)

1. Every request-body decode site that builds a hashed collection keyed by names the caller chooses is listed in design.md, with the approach chosen for it (refuse, or a structure that does not degrade) and why.
2. A request with more than `SourceReadLimits.MaxSameHashNames` (8) different names sharing one hash code at a refusing site is refused with the existing `ErrorResponse` shape and that route's existing status for a bad config or body (`400`; `422` on the step-config write routes that already answer config problems with 422, design D7; the driver's "400" was corrected there), and the message quotes no name.
3. At every site class the slow case is reproduced red first (measured CPU, the ticket's ~0.9 s at 16,000 same-hash names), and measured again after the fix.
4. Ordinary requests behave exactly as before: the existing route specs pass unchanged, and a boundary test shows 8 allowed and 9 refused.
5. The helio-api-contract skill (and `schemas/` if a schema documents the affected bodies) records the new refusal.
6. No migration.
