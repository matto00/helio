# Replays (HEL-2305, task 3.2)

`node scripts/check-test-rules.mjs --base <base> --head <head>`, read through git objects. Raw output of the final code:
`replay-*.txt` here. Branch base = merge base with `origin/main`; on main, each commit against its first parent
(`replay-main.sh.txt`).

**Right** = the finding follows the rules as written. **False** = nothing was really added or removed: the same test,
retitled and edited, read as removed. Each is answered by one `removed-tests.json` entry.

## Defects the replays found

1. HEL-2298 registers tests as `"title".startedWith(group)(...)` (`TogetherCases.scala`). The first replay reported 27
   of that branch's tests as removed, and a survivor in that form could not have been named. The Scala reader now reads
   the form (`red-startedwith.txt`).
2. A test retitled and edited in place read as removed: 25 false removals in the last 60 commits, on 14 of them (the
   driver note: a moved or renamed test must not raise a false alarm). Fixed by the last matching round
   (`red-edited.txt`, `fault-edited-pairing.txt`, `fault-edited-closest.txt`).

3. A Scala body stopped at the first bracket, so `in withServer(x) { ... }` was read as `withServer(x)` and two unrelated
   tests could pair (evaluation 1). Fixed; the main replay counts did not move.
4. The new rule for a spec that only calls a shared suite (evaluation 1) flagged 178e3862a, which moved one modal case
   into a new group file: a split. It is now left alone (`red-suite-split.txt`, `fault-split-list.txt`).

## The last round's thresholds

Same file only. Pair when `lines >= 0.85`, or `lines >= 0.5` and `title >= 0.8`; a body of three lines or fewer only the
second way. `lines` = share of body lines in common (lines with a letter or digit, no comments), `title` = share of title
words. Closest first. Read from the 38 main removals before the round:

- retitles: lines 0.50 to 0.93, title 0.82 or more (`ConnectorRoutesSpec` counts sit at 0.60 / 0.90);
- replaced checks in that line range: title 0.52 to 0.72, so they stay apart.

The numbers are fitted to this sample.

## Counts

| Replay | Head | Findings | Right | False | Pair notes |
| --- | --- | --- | --- | --- | --- |
| HEL-2299 | fdb859800 | 2 loop | 2 | 0 | 0 |
| HEL-2288 | c110d5049 | 6: 3 label, 2 name, 1 loop | 6 | 0 | 0 |
| HEL-542 (holds HEL-2298) | b4d9fc455 | 69: 4 label, 3 name, 1 loop, 61 removal | 69 | 0 | 4 |
| HEL-2298 | 81747a7f8 | 61 removal | 61 | 0 | 1 |
| last 60 commits of main | 6c2a8d73f | 142: 55 label, 49 loop, 23 name, 15 removal | 138 | 4 | 23 |

The lanes moved between runs. HEL-542's old head (4a4da135b) gave 75 findings before the pairing round and 71 after.
HEL-2299 had only its plan commit at first (0 findings). Its two findings now are in `modalScrollExtent/suite.ts`: a
loop header replaced by a two-pair list (smaller than before, but still two themes and two sizes) and a two-size list
widened to all sizes. Each takes one `// sweep:` line.

## What changed, in both directions

**False alarms gone (main: 21 removals).** Counts moved by one in a title: `ConnectorRoutesSpec`,
`ConnectorBrandRegistrySpec` (9a5696e64, ca0b53247, 649078483, cb5ad3115) and the fallback tile tests (240cfaa84,
8969f98fe, 44cef5165): 14. Reworded and edited: ad2f6335d (2), c150c80cd (instrument), 4d3988e12, 2b4ea63ee (heap
bound), 8ba658017 (split per theme), 79437e2f6: 7. HEL-542 and HEL-2298: the four listed retitles.

On 8ba658017 the pairing also dropped 1 label and 2 loop findings: the test was an old unlabelled one and its theme and
width loops already applied to it (the theme loop moved from inside the test to around it).

**Right removals now hidden (2, both pairs printed as notes):**

- 178e3862a `TwitchMessageSurfaceSpec` "refuse create, connect and status with 403 and send Twitch nothing" paired with
  "refuse create and connect with 403 and send Twitch nothing" (96% of the lines): the status assertion was dropped.
- c150c80cd `SchemaUnitSpec` "refuse a second Sleeper-sized build ... (the two-wide-roots busy cost), without building"
  paired with "... as too wide, without building" (88%): the expected refusal changed.

**False alarms left (4):** 33b8fb18a `ValueKeyedDifferentialSpec` (body wrapped and grown from 3 to 18 lines),
8969f98fe `connectorBrands.test.ts` (one-line body, the line changed), c150c80cd `StoredSchemaProjectedReadSpec` "wider
than its precount" (short, no line kept) and "schema-free owned read ..." (renamed with its method).

**Right removals still reported (main: 11):** 178e3862a (flag off), 3e0b46921, d398d6561, 6f3ac786c, c150c80cd (3),
8af1ba481, 649078483 (GCS permit), 2b4ea63ee (large cell), 12e626cd4 (the GUARD was inverted). HEL-2298's 61 removals
(migration specs deleted, one webhook case folded into a larger test, one timeout test replaced) are all still reported.

## Other findings

- **label:** browser tests without a tag, as expected before the rule existed.
- **name:** added files under `e2e/` with a ticket number.
- **loop:** all read; each runs over themes or sizes and newly applies to a test. No list of other numbers (status codes
  and the like) was flagged. One `// sweep:` line answers each.

## How often a lane would meet the check

Of the last 60 commits of main, 27 have at least one finding: label in 20, name in 19, loop in 15, removal in 11. A false
finding is left in 3 of the 60 (33b8fb18a, 8969f98fe, c150c80cd).

## After the `kept` condition (design D4, extended tests)

`replay-extended-after.txt` is from the condition without its `lines >= 0.5` limit. The replay was run again with the
limit: the output is byte for byte the same.

The same 60 commits (head 6c2a8d73f), then cc598434d and 0ad269da6, each against its parent: the check before and after
(`replay-extended-before.txt`, `replay-extended-after.txt`). Findings on the 60 go from 142 to 141; cc598434d is clean
both times; 0ad269da6 goes from 3 to 1. Nothing else changed, and two pairs were added.

- 0ad269da6 `hel2288-billed-samples-on-request.spec.ts`, "at 390: the offer fits, and one press shows the rows" extended
  and retitled (100% of the old lines kept, 76% alike). Gone: one removal and one label finding. An extension. The
  finding left is the jest test HEL-2308 really removed.
- c150c80cd `FirstRunStoredRootReadsSpec`, "build the dashboard on a pool with room, reading the stored list once
  projected under its claim" now pairs with "build the dashboard on a pool without room, ... taking no claim for it"
  (100% of the old lines kept, 62% alike). Gone: one removal. **A judgement call.** The new test keeps every line and
  assertion of the old one and runs them with the pool held full, so a fault in the success path or the projected read
  still fails it. But the old scenario (a pool with room) no longer runs, and the first replay counted it as a right
  removal. The other removed test of that file (the busy refusal) is still reported.
