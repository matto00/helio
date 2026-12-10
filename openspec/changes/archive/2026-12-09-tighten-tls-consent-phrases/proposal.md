## Why

`AssistantTlsConsent` (HEL-2011, reused by the refinement gate since HEL-2007) decides whether the user asked, in their
own words, to turn TLS verification off. Its instruction forms are anchored at the start of a sentence but not at the
end, interrogatives without a `?` are not treated as questions, and its retraction list misses common words. So
"Turn off the TLS verification warning", "Disable TLS verification - what are the risks" and "Use insecure. Nevermind."
all count as consent today. The owner rule is fail-closed; these are false positives.

## What Changes

- An instruction form counts only when it ends its sentence, optionally followed by a short scope tail ("for it",
  "for this database", "for <host or URL>") and closing punctuation, and the TLS-verification form admits only a
  closed set of qualifier words between the verb and "verification".
- A `?` or an interrogative marker word ("which", "what", "how", "whether", "why", "safer", "risk(s)", and the like)
  in any sentence voids the whole text block, with or without `?`.
- More retraction and joke words ("nevermind", "forget", "cancel", "actually", "joking", "lol", ...) and reported or
  pasted text (a line ending in `:`, "said", "docs", ...) void the whole text block, as negations already do.
- A later user message that mentions TLS, certificates, verification or `secure`/`insecure` without itself consenting
  revokes an earlier request. Hypothetical lead-ins ("if", "hypothetically", a line ending in `,`) void the block.
- The bare-word reply `insecure` (whole text block) is unchanged.
- The rule stays deterministic and phrase-based; no new NLU.

## Capabilities

### New Capabilities

### Modified Capabilities
- `assistant-sql-tls-consent`: the "user consent is decided from the user's own words" requirement gains the
  sentence-final rule, the interrogative-marker rule and the wider retraction list.

## Impact

- `backend/src/main/scala/com/helio/services/assistant/AssistantTlsConsent.scala` (the rule).
- `backend/src/test/scala/com/helio/services/assistant/AssistantTlsConsentSpec.scala` (new negative and adversarial
  rows; every current positive row kept).
- Both consumers: the assistant tool executor / patch-set gate and `RefinementPatchSetGate` (no code change there; their
  suites must stay green).
- No API, schema, migration or frontend change.
