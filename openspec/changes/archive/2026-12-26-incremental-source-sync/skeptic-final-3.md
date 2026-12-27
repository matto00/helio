## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed `403a648da6bf2ce0e6295ff1a316ea3f619eadb1` against live base `eafddcf19` (origin/main, fetched again at the end: no newer commits). Ports
6038 / 8945, database `helio_hel606`, `webhookSource=owner`.

### What I verified (with evidence)

- **Code.** I read the whole backend and frontend diff. The write is one transaction under the source lock and checks the mode and paths again there.
  The read is one statement. A rename no longer writes a webhook source's config.
- **AC 1, 2, 4, 6: my own random test through the real routes.** 15 sources, 240 deliveries (0 to 9 rows, with nested, null, dotted-key and
  type-changing values), 51 mode switches sent with a rename, and a dry run, preview and sample after every delivery. **0 failures, 0 refusals.** It checks:
  - the rows held are exactly the expected ones, in order;
  - every value sent is found in the row that is read;
  - a stored row reads the same after every later delivery and switch;
  - every column read is in the advertised list, and its values fit an integer, float or boolean type.
- **AC 3 and auto-run.** 10,000 rows, then 1,234 more. The pipeline ran by itself and wrote 10,000 rows. The source page shows 1,234 dropped rows and
  when; the pipeline page shows the same notice and the Partial mark. Its source card reads "first 1,000 of 10,000 rows", so round 1's defect is still fixed.
- **AC 5.** The race, switch race, redo and trim specs pass on this head.
- **AC 7.** The repeat note is in the form and on the source page.
- **AC 8.** `measurements.md` supports 10,000, and a spec ties the cap to the auto-run limit. Rounds 1 and 2 checked its figures against the raw output;
  I did not check them again or repeat the measurement. The owner's approval of 10,000 reached me through the driver; I have no record of my own.
- **AC 9.** V172 adds only what this change uses. `origin/main` ends at V171, and the lane database applied V170, V171, V172 in order.
- **The merges from main.** Stored rows, shape and config are parsed by HEL-2270's rules (`parseStored`, `StoredJson.parse`). A switch refuses a name
  that cannot be read back, with its own message. I found no conflict in behaviour with HEL-2257, HEL-2268, HEL-2274 or HEL-595.
- **UI.** Source page, confirmation, form and pipeline page, light and dark, at 1280 and 390 px. They use the shared components, match the sections beside
  them and do not scroll sideways. In `/home/matt/Development/helio/.concertino/runs/HEL-606/evidence/e2e-evidence/HEL-606/`:
  `skeptic3-confirm-dark-1280.png`, `skeptic3-confirm-light-1280.png`, `skeptic3-form-light-390.png`, `skeptic3-pipe-dark-390.png`.

**Gates I ran on this head**

| Gate | Result |
| --- | --- |
| Backend: webhook, stored JSON, price, V172, RLS guard, config edit, flattener | 34 suites, 379 passed, 0 failed |
| Frontend Jest: webhook, run history and spine files | 46 suites, 334 passed |
| `hel606-incremental-sync`, `hel604-webhook-source` | 6 of 6 passed |
| `check:openspec`, `check:schemas`, `check:migration-versions` | pass |

I did not repeat the full suites. The executor's ten backend shards record this head, each exits 0 and each log shows 0 failed. For the full Jest run, lint,
typecheck and build I rely on evaluation-6. I did not repeat the mutations.

### Verdict: CONFIRM

### Non-blocking notes

- MINOR: the API contract file gives one reason for the switch's `422`; a field name that cannot be stored is a second one (also in evaluation-6).
- MINOR (read in the code, not run): after an empty delivery in `replace` mode the old columns stay, as before this change. After a switch to `incremental`, new
  rows then merge with those old columns although no rows are held. Nothing becomes unreadable; an old text column can keep a number column typed as text.
- The only console errors were the `404` of a pipeline without a schedule and one `429` caused by my own test traffic.

Servers stopped with `stop-servers.sh`. My users were deleted by exact id; no source, delivery, state row or pipeline is left in the lane database.
