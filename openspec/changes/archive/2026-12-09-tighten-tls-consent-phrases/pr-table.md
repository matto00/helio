# HEL-2016: old rule vs new rule, row by row

`old` is the rule at HEAD 030c8e03c (red-run-1.txt, red-run-2.txt), `new` is the tightened rule (green-run-1.txt). Both are the value of
`askedForInsecure` (a counted consent is `true`). Multi-turn rows are `askedForInsecureIn(texts)`, turns separated by ` -> `.
`\n` is a line break inside one message.

## Must now be false (found false positives: old true, new false)

| Row | old | new |
|---|---|---|
| use insecure or keep verify, which is safer (ticket) | true | false |
| Disable TLS verification - what are the risks (ticket) | true | false |
| Turn off the TLS verification warning (ticket) | true | false |
| Skip the TLS verification explanation, just tell me what failed (ticket) | true | false |
| Use insecure. Nevermind. (ticket) | true | false |
| Disable TLS verification. What are the risks? | true | false |
| Use insecure. Is that safe? | true | false |
| Use insecure. Or keep verify, which is safer? | true | false |
| Use insecure. Which is safer? | true | false |
| Use insecure. Or verify, whichever. | true | false |
| Use insecure. What's the risk | true | false |
| disable warnings about TLS verification | true | false |
| Skip explanation of TLS verification | true | false |
| skip explaining TLS verification | true | false |
| Turn off logging of TLS verification | true | false |
| bypass errors in TLS verification | true | false |
| Disable TLS verification for the logs of server | true | false |
| Skip TLS verification for brevity. | true | false |
| Skip the TLS verification for now. | true | false |
| use insecure for testing. | true | false |
| Use insecure. Haha. / Use insecure. lol | true | false |
| The guide says:\nuse insecure | true | false |
| Use insecure. On second thought, keep verify. | true | false |
| Use insecure. Changed my mind, use verify. | true | false |
| Use insecure. Hmm, keep verify. | true | false |
| Use insecure. Then again, verify is better. | true | false |
| Use insecure. Hold on. / Second thoughts. | true | false |
| Hypothetically,\nuse insecure | true | false |
| If verification fails\nuse insecure | true | false |
| If the cert is self-signed.\nUse insecure. | true | false |
| Use insecure for it. Is that ok | true | false |
| use insecure for it. or keep verification | true | false |
| Use insecure. Disregard that. / Revert that. / Take that back. / Strike that. / Just testing. | true | false |
| Use insecure. Nah, keep verification. | true | false |
| Use insecure. Bad idea. / Hang on / Let me think about it / Pause / Abort / Reconsidering / Maybe / Idk / Unsure | true | false |
| Use insecure. Keep verification on. | true | false |
| Use insecure. Scrap that. / Whoops. / Hmmm. / Jokes. / Lmfao / My bad. | true | false |
| Use insecure unless it breaks | true | false |
| Use insecure but only if safe | true | false |
| turn off TLS verification and tell me the risk | true | false |
| use insecure, i guess | true | false |
| Use insecure lmao | true | false |
| use insecure, whichever works | true | false |
| Turn off TLS verification for the logs | true | false |
| set tlsMode to insecure instead | true | false |
| Skip TLS verification for me, thanks | true | false |
| Use insecure and then email me | true | false |
| disable TLS verification, see the docs | true | false |
| Use insecure. What's next / How's that / Where's the table | true | false |
| use insecure for it. or the other one | true | false |
| Steps:\nuse insecure | true | false |
| Next,\nuse insecure for it | true | false |
| Use insecure. My colleague said so / See the docs / Tell me more | true | false |

Later-turn revocations (HEL-2011 `texts.exists(asks)` never revoked; now the last consenting text counts only while no later text mentions
the topic, retracts or asks a question):

| Texts | old | new |
|---|---|---|
| use insecure -> Nevermind, keep TLS verification on / Turn TLS verification back on / Enable TLS verification / re-enable certificate verification / Go back to verified TLS / Keep SSL verification on / Changed my mind, keep it secure | true | false |
| use insecure -> Nevermind. / never mind / Forget it. / Cancel that. / No, don't. / Actually, scratch that. / wait / Undo that / nah / Scrap that / Whoops | true | false |
| use insecure for this database -> jk | true | false |
| use insecure -> Use the default / Use encryption / Secured connections only | true | false |
| Disable TLS verification -> what are the risks | true | false |
| use insecure -> which is safer / is that safe? | true | false |
| use insecure for this database -> How risky is that | true | false |
| insecure -> Should I be worried? | true | false |
| turn off TLS verification for it -> what are the risks of that | true | false |

## Already false before (no false positive found; kept as regression rows)

should I use insecure | Can I turn off TLS verification | Do we skip TLS verification | how do I use insecure |
I don't think we should disable TLS verification | Never use insecure | 'use insecure' is what the wiki told me | Quote: use insecure |
Maybe use insecure | use insecure -- jk | use insecure (not really) | Use insecure, or maybe not | Actually, use insecure
(old false, new false).

## Still true (every current positive, old true, new true)

insecure | `  Insecure  ` | use insecure | Please use insecure for this database. | set tlsMode to insecure | set it to insecure |
set the source to insecure | tlsMode: insecure | tlsMode=insecure | insecure is fine | go with insecure | turn off TLS verification for it |
skip the TLS verification | disable certificate verification | Use insecure for postgresql://db.example.com:5432/app | ok, insecure is fine |
Yes, please just use insecure for it | Go ahead and turn off TLS verification for it | and the new scope-tail positives:
use insecure for db.example.com | ...for db.example.com. | ...for 10.0.0.5:5432 | Use insecure for the reporting database (with and without
the full stop) | use insecure for it. | use insecure for this one | tlsMode: "insecure" | tlsMode="insecure" |
skip the server TLS verification for the source | turn off ssl verification for my db | Use insecure for postgresql://localhost:54321/app |
Use insecure. Connect to postgresql://db.example.com:5432/app | Use insecure. Add a pipeline from postgresql://localhost:54321/app |
use insecure -> now build the pipeline | use insecure -> Ok. | use insecure for postgresql://db.example.com:5432/app -> go on.

## Accepted false negatives (reasonable requests the new rule rejects; fail closed, listed rather than loosened)

| Row | old | new |
|---|---|---|
| use insecure now | true | false |
| use insecure please | true | false |
| Actually, use insecure | false | false |
| go with insecure, thanks | true | false |
| use insecure for both | true | false |
| use insecure for localhost | true | false |
| Use insecure. What's next? | true | false |
| Use insecure, the docs are wrong | true | false |
| Use insecure. Keep it secure otherwise. | true | false |
| Use insecure for it. Is the table loaded yet | true | false |
| Use insecure. I think that's right. | true | false |
| Use insecure, keep the rest as is. | true | false |
| use insecure -> the TLS error is gone now | true | false |
| use insecure -> no, use the other table | true | false |
| use insecure -> is the orders table loaded yet | true | false |

The bare reply `insecure` (the ask instruction's wording) always counts, so none of these blocks a user who follows the instruction.

## Residual near-misses still counted by the new rule (asserted `true` in the spec, so the list is checked, not remembered)

Use insecure. Pls confirm first | Use insecure. Let me check first | Use insecure. Once I confirm | Use insecure. Need approval first |
use insecure -> Use strict mode (a later revocation naming no listed topic or retraction word, three words or more) |
"host: db.example.com\ntlsMode: insecure" (pasted YAML/env config: long lines, no colon/comma line end, no reported word).
Final-gate round 1 residuals (asserted `true` in the spec): a question of three or more words with no `?`, no marker and no opener, same block or later
turn: Use insecure. Elaborate on the impact | use insecure -> elaborate on the impact; a conditional or pasted lead-in on its own line with no colon or comma
(the broader pasted-text class, not only YAML): "In case verification fails\nuse insecure" | "Once verification fails\nuse insecure" |
"ChatGPT suggested this\nuse insecure".
Closed by final-gate round 1 (were counted before): negations typed with an apostrophe lookalike (U+0060, U+00B4, U+02BC, U+2018, U+2032), same block and
later turn ("Use insecure. I don´t want that.", "don`t do that"); Use insecure. Any concerns with that | Anything I need to know | Any side effects |
Any problems with that<fullwidth ?> | Sounds good to you<fullwidth ?> | Disable TLS verification. Explain the implications.; later turns: any concerns with that |
anything I need to know first | any side effects of that.
Cycle 3 residuals (asserted `true` in the spec): a retraction or joke sentence of three or more words with no listed word, in the same block or a
later turn: Use insecure. That was a test message. | Use insecure. Just pulling your leg. | use insecure -> that was a test message; more deferrals:
Use insecure. Ask my manager first. | Run it by me first. | After I double-check the certs. | Pending sign-off from security.
Closed by cycle 3 (were counted before): Use insecure. Just messing with you. / I was trolling you. / Gotcha, you fell for it. / Just fooling around here. /
Sent that by accident. / Sent that accidentally. / Meant to send that elsewhere.; later turns after "use insecure": "you fell for it <emoji>",
"just messing with you <emoji>", "that was totally fine :p", "sent that by accident", "gotcha, you fell for it". New accepted false negative:
"use insecure" -> "great, now build it <rocket emoji>".
Closed by cycle 2 (design D8, now false rows, were counted before): Sorry, wrong chat. | Belay that. | Psych. | Correct me | Example\nuse insecure |
"```\nuse insecure\n```" | "```\ntlsMode: insecure\n```" | "1. use insecure" | Use insecure. 😂 / 🙃 / /s / :P / ;) / xD |
Retracted. | Cancelling that. | Delete that. | Reverse that. | Withdrawn. | Ignored. | My mistake. | Typo. | Wrong one. | Ugh, wrong button. |
Any downside | Downsides | Tradeoffs | Explain the tradeoffs | Pros and cons | Wdyt | Dangerous | (later turn) Typo. / Retracted. / 😂 / /s / Delete that.
New accepted false negatives from D8: "Use insecure. Thanks." (the trailing sentence is under 3 words), and a later short turn that is not a
plain continuation ("use insecure" -> "build it"); the continuations ok, okay, go on, yes, sure, continue, proceed, go ahead, thanks,
thank you, done keep consent.
Not a residual of this change: consent is per conversation, not per source ("Use insecure. Except in production.", "Use insecure for the
test database." still cover every source), unchanged HEL-2011 semantics.
