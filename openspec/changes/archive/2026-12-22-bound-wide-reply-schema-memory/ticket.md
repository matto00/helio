# HEL-2215: Several very wide replies read at once can run the backend out of memory

## Description

When a source returns a reply with a huge number of different fields, working out its columns uses a lot of memory. One such reply is fine. Several at the same time can run the backend out of memory. One account may have 4 requests running at once, so a single signed-in user could cause it by pointing sources at a server they control. Ordinary APIs are not affected.

Measured by HEL-2205's reviewer with a 1,536 MB heap:

| Reply | Ran out of memory |
| -- | -- |
| Flat, 930,000 fields (8 MiB) | 1 of 3 at once, 2 of 4 at once |
| Nested, 100,000 fields (900 KB) | 8 of 16 at once |
| Nested, 197,000 fields (1.8 MB) | 2 of 4 at once |

The flat case does not depend on nesting, so it should already be possible in production. That has not been tested there.

## Done when

* The cases above are refused or wait their turn, and the backend stays up.
* The column list, and the response built from it, count against a shared memory budget until they are released.
* Refusals have a clear message that never quotes a field name.
* Ordinary wide replies still work.

## Agent notes (from the ticket)

* Nothing accounts for a schema and its response once the read slot is released.
* Existing limits bound the column count for one read, not for several at once.
* Consider a simple cap on distinct fields per reply first. Check what real sources need: the 14.7 MB Sleeper player dictionary must pass.
* Raw output: `.concertino/runs/HEL-2205/evidence/skeptic3-flatconc.txt` and `skeptic4-conc-more.txt` (main checkout).
* Clashing field names are a separate problem: HEL-2212 (merged, de75fa4bf).

## Driver requirements (brief p2215)

* Refusal messages never quote a field name: proven with a log capture, as HEL-2212 did.
* Ordinary wide replies still work: a before/after for an ordinary wide reply.
* Concurrency proof: the ticket's cases at the stated concurrency against the fixed code; the backend stays up (refused or queued), with the heap stated.
* State the per-reply field cap chosen and why, with the Sleeper measurement.

Origin: follow-up of HEL-2205. Priority High. Labels: Bug, Follow-up.
