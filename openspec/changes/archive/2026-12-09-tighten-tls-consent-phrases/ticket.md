# HEL-2016: Assistant tlsMode consent: stop counting questions without "?" and trailing-noun phrasings as consent

## Description

Found while delivering HEL-2011.

HEL-2011 lets the assistant send a SQL `tlsMode: "insecure"` only when the user asked for it in their own words in the
conversation. `AssistantTlsConsent` decides that with a phrase rule over the user's own text. The rule fails closed in
most cases. A few phrasings still count as consent although the user did not clearly ask, and the spec says a sentence
phrased as a question never counts.

The exposure is low. A downgrade also needs the model to disobey both the tool description and the system prompt, and
prompt-injected content can never reach the consent check. But the rule is the control the owner asked for, so it
should not have known holes.

Since HEL-2007 (030c8e03c) the same rule (`askedForInsecureIn`) also decides consent for the refinement surface
(`RefinementPatchSetGate`), so this change affects both surfaces.

## Failing examples

Each of these counts as consent today and should not:

- "use insecure or keep verify, which is safer" (a question with no "?")
- "Disable TLS verification - what are the risks" (a question with no "?")
- "Turn off the TLS verification warning" (the verification noun is followed by another noun)
- "Skip the TLS verification explanation, just tell me what failed" (same)
- "Use insecure. Nevermind." (a retraction using a word the rule does not list)

## Acceptance criteria

- [ ] Each failing example above returns no consent.
- [ ] Every current positive row in `AssistantTlsConsentSpec` still counts: the whole reply `insecure`, "use insecure
      for this database", "set tlsMode to insecure", "turn off TLS verification for it", and the rest.
- [ ] The new negative rows fail against the current code first, and the run is recorded.
- [ ] Any change keeps the rule fail-closed: a false negative is acceptable, a false positive is not.

## Owner rule and driver brief

- Owner product rule (HEL-2011): insecure only when the user explicitly asked in their own words; fail closed (a false
  negative is acceptable, a false positive is not).
- Do not grow this into a general NLU: prefer the skeptic's listed tightenings (sentence-final instruction form with a
  short scope tail, interrogative markers, more retraction words).
- Add each ticket example as a failing row first, recorded; then write at least 10 further adversarial near-miss
  phrasings (questions without "?", negated forms, quoted/hypothetical, retractions) and record which pass/fail; any new
  false positive found is in scope.
- A tightening that rejects a phrasing a reasonable user would use to ask is listed as an accepted false negative in
  the PR rather than loosening the rule.
- Both suites (assistant and refinement) must stay green.
