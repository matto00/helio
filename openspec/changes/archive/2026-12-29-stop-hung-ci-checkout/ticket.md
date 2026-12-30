# HEL-2319: CI: a hung git checkout uses up the whole job; stop it early and try again

## Description

Three times in two days, `actions/checkout` hung while fetching the code until the job reached its time limit. No test had started. Each time the run went red, and a person or an agent had to rerun it.

* PR matto00/helio#1608, `e2e-prod-build`, 2026-12-27
* main run 52350585438, `frontend-jest (3)`, 10 minutes lost, 2026-12-28
* main run 52413974084, `security`, 5 minutes lost, 2026-12-28

**Done when**

* A checkout that hangs is stopped after a short, stated time and tried again once or twice, in every job of `ci.yml` and `e2e-slow.yml`.
* A checkout that really fails still fails the job, with a clear message.
* No workflow gets wider permissions, and the credentials are handled as `actions/checkout` does today.
* It is one shared step, not a copy per job, and the time it normally adds is written down.

First look for a setting of the action itself, or a known upstream fault, before building a wrapper.

origin_kind: followup
origin_ticket: HEL-2312

## Comment by the driver, 2026-12-29 (on Linear; driver rulings, not the owner's)

`actions/checkout` v7 already tries its fetch three times, but it never gives up on a silent server, because git has no time limit by default. Two workflow-level settings make git stop after 20 seconds below 1,000 bytes per second, and the action then tries again.

1. "One shared step, not a copy per job" is met by one shared setting in each of the two workflow files.
2. "Stopped after a short time" holds once the connection is up. A hang while still connecting is ended by curl's fixed limit of 300 seconds, and git has no setting for it. At least two of the three real hangs were not of that kind. Accepted and written down.
3. "Tried again" does not cover the second download of the nightly `tickets` job, which fetches only some files. A hang there is stopped after 20 seconds and fails with a clear message, but isn't retried. Accepted and written down.
4. That GitHub's machines behave like the local proof can only be seen after the push.
