## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 7f47823ebce2cadee264fe2526677a61ae94bd47 (planning artifacts only, no code changes yet).

### What I verified (with evidence)

- **Exposure is real and confined to pipeline create.** `RefinementService.parseAndValidate` (RefinementService.scala:123-135)
  calls `patchSetPreviewService.preview` on the stripped patch set. The preview context is built with `chargeFetches = true`
  (PatchSetPreviewService.scala:46), so `resolvePipelineCreate` (PatchSetPipelineResolvers.scala:143-163) dry-runs every inline
  root through `ctx.rootDryRun.rootSchema`. A grep of the patch-set resolvers finds no other `SourceService`/dry-run caller.
  `resolveDataSourceCreate` accepts only `dataset` (PatchSetDataSourceResolvers.scala:77-80). Pipeline update and delete
  do not fetch. D1's placement (gate before preview, inside `parseAndValidate`) covers both the first attempt and the repair attempt.
  Both go through `parseAndValidate` (lines 152 and 172). That means the stored and returned patch set only ever names admitted
  hosts, so a later apply does too.
- **Root walk and kind match.** The dispatcher matches `("pipeline","create")` exactly (PatchSetApplyResolvers.scala:105).
  `AssistantPatchSetGate` uses the same exact match, the same `createPipelineRequestFormat` decode, the same "non-blank
  `sourceId` skips" rule and the same `DataSourceKind.canonicalize` as `rootSpec` (PatchSetPipelineResolvers.scala:130-141).
  D3's shared-walk refactor is therefore behaviour-preserving if it is done literally.
- **Host decision is reusable.** `AssistantConnectionGate.checkRest/checkSql` is public, and so is `ApprovedHosts`. The
  connectorId-ownership, Host-header, connectorId+url and port rules all live there (AssistantConnectionGate.scala:40-60).
  Only the message is `test_connection`-specific. D3's "decision returns the refused key, messages built on top" is sound.
- **D4 (user text).** `displayTurns` user entries are written only by `RefinementConversationTurns.persistNew/persistContinuation`
  (lines 56 and 84), and each holds the raw `request.message`. The turn-1 `apiHistory` user message is
  `RefinementPrompt.userMessage(ctx, msg)`, which embeds the grounding (RefinementPrompt.scala:143-145). Repair turns are
  server-written user-role messages (RefinementService.scala:165-167). An authoring-flow record cannot be continued here
  (`latestPatchSet.isEmpty` gives NotFound, line 109). The web drawer sends only the typed textarea value
  (RefinementChatDrawer.tsx:81-86). D4's choice is correct.
- **TLS helper.** `AssistantTlsConsent` is `private[assistant]`. `check(Option[JsValue], Boolean)` and `askedForInsecure`
  both read through `UserOwnText` (`private[assistant]`). D3's "widen minimally plus a text-sequence entry point" works.
  `RefusalMessage` (AssistantTlsConsent.scala:22-24) does not name `test_connection`, so D5's conditional would reuse it as-is.
  See CR3.
- **Prompt line (D6).** `RefinementEditShape.Description` is used only by `RefinementPrompt` (grep), so the added line does not
  reach the assistant.
- **Error visibility.** The drawer shows the raw 422 message for `InvalidProposal` (`errorCopyFor` default branch,
  RefinementChatDrawer.tsx:43-52 and 305-311). Gate refusal text is therefore **user-facing as well as model-facing**.
- **Egress guard.** `ContentSourceSupport.isBlockedAddress` refuses loopback, RFC1918 and similar addresses
  (ContentSourceSupport.scala:94-100). Tests can bypass it only through the injectable resolver/isBlocked seams:
  `SourceService.sqlResolveHost` (SourceService.scala:48) and the REST connector driver's instance resolveHost/isBlocked.
- **Wiring order.** In `ApiRoutesServiceWiring` (a class), `refinementServiceOpt` is declared at line 251. The only
  `RepositorySavedHostLookup` (`assistantSavedHostLookup`) is declared at line 271, after it.

### Verdict: REFUTE

### Change Requests

1. **D7: the network-level "no request" proof is vacuous as written.** D7 suggests "the fixture bound on 127.0.0.1 while the
   user typed nothing". Production `SourceService`/connector egress already refuses loopback (`isBlockedAddress`). So:
   - the injected-host case would observe 0 requests even with the gate removed, which breaks the "remove the gate call"
     mutation (the ticket's third AC);
   - the typed-host and consent positive cases would never see a request either.

   Revise D7 and task 1.1 to require all of the following:
   - (a) A named test hostname that resolves to the loopback fixture through the existing seams: the REST connector
     driver's resolveHost/isBlocked and `SourceService.sqlResolveHost` (plus the SQL isBlocked seam it threads). Only that
     hostname is admitted, and the production default is not weakened.
   - (b) Every "0 requests / 0 accepts" case paired with a positive control that uses the same fixture, the same root config
     and the same seams, and differs only in the admitting factor (typed host, saved host, or consent). The control shows
     ≥1 request or accept, which proves the 0 comes from the gate and not from the egress guard or an earlier preview
     validation failure.
   - (c) The "remove the gate call" mutation recorded red specifically on the injected REST, injected SQL and
     insecure-without-consent cases.

   Optionally also `verify(never)` on `dryRunRestSchema`/`dryRunSqlSchema` with a spied `SourceService`, as
   AssistantPatchSetInjectionSpec does. This supplements the network check and does not replace it.

2. **D3/task 3.3: production wiring would silently pass `null`.** `refinementServiceOpt` (ApiRoutesServiceWiring.scala:251)
   is initialised before `assistantSavedHostLookup` (line 271). Referencing that val from the refinement arm yields `null`
   at construction time. `Try(lookup.load(user))`-style loading would then catch the NPE and "fail closed" to typed hosts
   only. Saved hosts would never be admitted in production, and the service-level specs (which inject a lookup) would stay
   green.

   The design must:
   - say the lookup is declared before `refinementServiceOpt` (move it up and share it with the assistant);
   - require a check that sees through the wiring. Either use a route/wiring-level test in which a saved host is admitted
     through the actually-wired `RefinementService`, or add a D7 mutation "wire `SavedHostLookup.Empty`/the later val in
     `ApiRoutesServiceWiring`" that turns a test red.

3. **D5: TLS refusal text is wrong for this surface.** `AssistantTlsConsent.RefusalMessage` ends "Do not retry: ask the
   user whether to turn verification off for this source." In refinement that text is fed into the repair prompt, which
   demands "ONLY a corrected JSON object" (RefinementPrompt.scala:150-153). These are contradictory instructions that
   invite a prose reply, which then fails parsing. Its second-failure form is also shown verbatim to the user in the drawer
   ("ask the user ..." addressed to the user).

   Replace D5's "reuse RefusalMessage as-is unless it names test_connection" with this: use `check` (and the consent
   detector) for the decision, and a refinement-worded line for the message. The line should tell the model to drop
   `tlsMode` (or the inline root), and should read sensibly to the user, telling them to ask for insecure TLS in their own
   message (for example with the word `insecure`) if they want it.

   Apply the same "reads correctly to both audiences" requirement to the host refusal, which is also user-visible.
   C15 forbids rewording the consent phrases (Forms). A different refusal sentence is not a consent phrase. The ticket's
   "reuse HEL-2011's helper" is the decision, not the assistant-loop instruction.

4. **D2/D4: the stated user-visible impact is inaccurate.** D2 says what the user sees changes "only when the model proposes
   a host the user neither typed nor owns (an injected host)". That is not the same set. Any host the model supplies from
   its own knowledge (a public API the user named but did not paste) is now refused too. Also, failed turns are never
   persisted (`startBuffered`/`continueBuffered` persist only on success, RefinementService.scala:64-69 and 86-92). So a URL
   or an "insecure" consent typed in a turn that ends in 422 does not carry into the next message. The user must put the
   URL (and any consent) in the same message that requests the pipeline.

   Correct D2's claim. Add to D4 that only successful turns' user text counts, and why that is acceptable. Make the
   CR3 message wording point the user at the fix ("include the URL in your message"). No escalation is needed: the ticket
   AC literally mandates "any other host is refused", so this is a documentation and wording correction, not a product
   question.

### Non-blocking notes

- helio-mcp's refinement tool forwards an external agent's `message` as the "user's own words". That is the caller's own
  request and the same trust level as the drawer, but D4 could say so in one line.
- Spec TLS requirement: "`tlsMode` is present and not `"verify"`". `check` admits `JsNull`, so say "present, non-null and
  not `"verify"`" to match the helper.
- D3's example signature `Either[Option[HostKey], Unit]` is fine. A small ADT (`Admitted | Refused(Option[HostKey])`) would
  read better, but this is the executor's call.
- Scratch path in tasks C13 is correct. RefinementServiceSpec is 261 lines and Support is 204, so new spec files are the
  right call.
