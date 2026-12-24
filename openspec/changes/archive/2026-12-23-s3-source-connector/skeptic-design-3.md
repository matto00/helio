## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed tree: `cb5ad311503ffcb6d87c70278e95d960a504fad0`. After `git fetch`, HEAD is the same commit as origin/main. The change dir is untracked planning output.
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/s3-source-connector/HEL-568`.

Read in full:
- the brief p568.txt; its OWNER rulings are binding;
- design.md, proofs.md, tasks.md and the s3-source-connector spec delta, all changed since round 2;
- skeptic-design-2.md, read as a set of claims.

The Pekko checks below come from the 1.1.0 sources extracted at `.concertino/scratch/HEL-568/skeptic-d2/src/`.

### What I verified (with evidence)

**Round-2 CR1 (signed host vs the Host Pekko sends): closed in substance, and the mechanism is correct against Pekko 1.1.0.**

The plan now states the mechanism in three places:
- design D5 (design.md:63-67);
- the spec endpoint rule (spec.md:15-17): https only, no user info, path, query or fragment, host lowercased and a default `:443` dropped at validation;
- P1 host cases (proofs.md:28) and task 2.5.

The signed `host` comes from `Uri(url).authority`. I traced the path from the URL to the Host header:

1. `GuardedObjectFetch.get` builds `HttpRequest(uri = url, ...)` (GuardedObjectFetch.scala:42). The string-to-`Uri` implicit is `Uri.apply(input: String)`. That is `parseUriReference()` (Uri.scala:233, 262-263) → `createUriReference()`, which builds `Authority(_host, normalizePort(_port, _scheme), _userinfo)` (UriParser.scala:382-385). So the parsed authority already has its port set to 0 for `https:443`, and its reg-name host is lowercased by the parser (the round-2 finding at UriParser.scala:241-245).
2. `singleRequest` → `sharedPoolIdFor` keys the pool with `HostConnectionPoolSetup(request.uri.authority.host.toString(), request.uri.effectivePort, ...)` (Http.scala:806-813). `effectivePort` is 443 when the port is 0 (Uri.scala:66).
3. `PoolInterface` adds `headers.Host(hcps.host, Uri.normalizePort(hcps.port, scheme))` as a DEFAULT header (PoolInterface.scala:171-176). `normalizePort(443, "https")` is 0 (Uri.scala:876-879).
4. `Host.renderValue` renders `host` and adds `:port` only when the port is above 0 (headers.scala:647). `renderAuthority` renders `userinfo@` if it is present, then `host`, then `:port` when the port is not 0 (Uri.scala:1007-1013).

Conclusion: with user info refused at validation, `Uri(url).authority` renders byte-for-byte as the Host value Pekko sends:
- `minio.example.com`;
- `r2.example.com` for an explicit `:443`;
- `minio.example.com:9443` for a non-default port;
- `127.0.0.1:<port>` for the P2 stub.

Lowercasing and dropping `:443` at validation is defence in depth on top of a derivation that is already exact. `pinnedPoolSettings` changes only the TCP target, so it does not change the Host value (round 2, ContentSourceSupport.scala:121-151). Nothing in the plan adds an explicit `Host` header that would win over the default.

**Round-2 CR2 ("GCS specs unedited"): closed.**

`git grep`-style search of the change dir for "unedited"/"GCS spec": all five places now say the same thing.
- design.md:28-29 (D2) and design.md:132-133 (Risks);
- tasks.md:8 (C6) and tasks.md:23 (2.6);
- proofs.md:68-69 (P3).

Each one says the GCS specs stay unedited except one additive entry: the extracted helper joins `GcsNoAmbientCredentialsSpec`'s scan list. proofs.md:44-45 also takes the round-2 env-helper note: the helper is copied into the S3 spec, not extracted. That removes the second hidden GCS-spec edit.

**Round-2 notes applied: no new blocking defect.**

- **D10 error mapping.** 400 now maps to "check the bucket's region", other 4xx/5xx map to "S3 returned an error (HTTP n)", and the zero-byte case has its own S3 text.
  - This fits the seam: `ObjectStoreSession.stat` returns `Either[String, ObjectStat]`, and the client owns the text (GCS returns `ObjectStorageRead.BadSizeMessage` itself, GcsObjectStoreClient.scala:44, 92). So `ObjectStorageRead.scala` stays unedited, as C6 requires.
  - The new text contains the spec scenario's phrase "size could not be read" (spec.md:80), so the spec holds.
  - See the D7/D10 note below.
- **P1.** The CR/LF key case (`%0D%0A`) keeps raw CR/LF out of the verbatim `Raw-Request-URI`. The spec key rule allows CR/LF (spec.md:13-14), so the case is reachable.
- **P2.** The If-Match byte-equality stub is failable on the success path.
- **P3.** The temp file is a test temp file. The leg (iii) caveat (the mutation must get past the loopback block, or it records nothing) is written down and must be visible in the red output.
- **P4.** `pekko.loglevel = DEBUG` plus a positive control (at least one Pekko DEBUG line captured) makes the absence check non-vacuous.
- **Stale "seven kinds" title.** The Planner Notes give the reason it was kept (openspec refuses a MODIFIED block that drops a scenario name). That is a sound reason.

**Other re-checks**

- **Migration.** After `git fetch`, `git ls-tree origin/main backend/src/main/resources/db/migration/` sorted by version: the highest is `V168__add_gcs_source_type.sql`. V169 is still free.
- **No `Raw-Request-URI` or `rawTarget` in the tree yet.** `git grep` over `backend/src` finds no such hits. The plan's additive `head` and raw-target support are new code.
- **SigV4 secret and correctness.**
  - The round-3 edits change only the host derivation.
  - The signer inputs are unchanged: the signed-header list, the empty-payload hash in both places, and the raw byte-exact `Authorization`.
  - P4 coverage is unchanged and now non-vacuous.
  - I found no new leak path. `GuardedObjectFetch` logs only an exception class name (GuardedObjectFetch.scala:55).

### Verdict: CONFIRM

### Non-blocking notes

1. **D7 vs D10 message (a small inconsistency left by applying the round-2 note).**
   - D7 (design.md:78) still says an absent size or a missing ETag gives `BadSizeMessage`.
   - D10 (design.md:100-101) now says an empty or unsized object gives the S3 client's own text, "The object is empty or its size could not be read".
   - Suggested reading for the executor and evaluator: D10 is the later decision. Use the S3 text for an absent, zero or malformed size, and either text for a missing ETag.
   - Both satisfy spec.md:78-80. Pin the chosen strings in the 4.5 tests so the final gate reads them as a decision.
2. **Host unit cases: assert literal expected values.** For example, `https://MinIO.Example.com` → signed `host:minio.example.com`, and `:9443` → `host:minio.example.com:9443`. A test that recomputes `Uri(url).authority` in the test body would be tautological, and the "sign the raw input host" mutation is only red if the builder test feeds the raw, unvalidated endpoint.
   - Cheap extra: one P2 case where the stub base uses a mixed-case hostname (for example `http://LocalHost:<port>`), with the `resolveHost` hook mapping it to 127.0.0.1. The verifying stub then proves signed host = sent host end to end.
3. **400 → "check the bucket's region".** On a HEAD (no body), S3 and compatible stores send 400 for other things too. A softer wording such as "the request was refused (HTTP 400); check the bucket's region and endpoint" avoids a confident misdiagnosis. This is wording only.
