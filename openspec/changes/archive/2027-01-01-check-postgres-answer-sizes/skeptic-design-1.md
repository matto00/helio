## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Details are in the run's private evidence folder, `skeptic-design-1-private.md` ("the private note"), with a small local probe and its output.

### What I verified (with evidence)

- **D1, one input stream.** Read `PGStream`, `VisibleBufferedInputStream` and `MakeSSL` (42.7.15). Every byte the driver acts on comes from
  `socket.getInputStream`. A read that fails before it returns leaves nothing with the driver. `available` and the timed one-byte read are unaffected.
- **D2, message ends.** Compared each rule with the driver's code for `T t S A R v K Z C E N D 1 2 3 n s I G H c d`, at login, in the other login steps and in
  `processResults`. With the rules as written, the driver and the check agree on where each message ends. Types the driver has no case for end in its own refusal.
- **First byte.** `enableSSL` reads one byte. After `E` a new stream is opened; on a stream with no TLS request, a first `N` or `S` is refused by the driver. No divergence.
- **D4.** `SocketFactoryFactory` builds the `sslfactory` class from the `Properties` constructor, `MakeSSL` keeps `instanceof LibPQFactory`, the host name check and channel
  binding read `getSession`. Every TLS stream passes the two factories. The cancel stream and the reconnects use the same socket factory. No path skips the check.
- **D3, batch total.** The driver clears its count at ready-for-query when the Sync marker is the head of its queue; the plan's count equals it in an ordinary read.
- **D3, row cost.** `SqlRowReader` estimates 256 per row and at least 144 per column and stops at 160 MiB, so the cost of rows it keeps is at most 40 MiB. No row accepted
  today is refused.
- **D5, D6.** Nothing but `testConnection` would use the small limits; mysql reads neither changed value.
- **D7.** Checked against the changelog of 42.7.14 and 42.7.15. The listed items are right; one is missing (notes).
- **Scope and contract.** The tasks cover each acceptance criterion except as below. `SqlRowReader.scala` is not touched. No API or schema change.
- **Public text.** Read all files of the change folder: no wording breaks the rule (C1).

### Stated selection criterion

"Helio should check the sizes stated in an answer against those limits before the driver reads the data, in one place of its own." (proposal.md)

### Verdict: REFUTE

The stream, the message rules and the TLS design are sound. D3 needs more detail.

### Change Requests

1. **D3, "Kept messages" and "Session": notices.** Say how each is treated. Also state the effect of the driver's own type lookup. See the private note, item 1.
2. **D3, "Kept messages": say which message types count, and state each cost.** See the private note, item 2.
3. **D3: state the most one read, and one connection test, may hold in all, and compare it with what the read reserves.** No row accepted today may be refused by it. See the private note, item 3.
4. **tasks.md: add the proof for 1 to 3.** (a) Repeated reads on one pooled connection with notices at login and at the end of each transaction: what the connection keeps
   stays under its stated limit. (b) For each message type that counts, a measured check that the stated cost is not below what the driver holds, on 42.7.15.
   
### Non-blocking notes

- D4: say that `getInputStream` returns the same checked stream on each call, so that its state cannot start again, and that after an `S` reply a checked read other than through
  `handToTls` is refused.
- D7: also name the changed scan of `E''` strings (a doubled quote, or a continuation on a new line). It reaches `nativeSQL` and the statement split of a source's query, as the
  two listed changes do.
- D3: a passed notice total answers with the message about large rows. That is allowed by C3, but the text will not fit the cause; note it under Risks.
- Before 2.5, note that the plan's claim about real servers rests on one server version; D8 says so for other products, not for versions.

(Shortened after the review; the run's evidence keeps the full text.)
