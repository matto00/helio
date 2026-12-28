# Sign browser-test users in with a cookie from the real sign-in API

## Why

About 1,380 browser tests sign in through the form, and about 1,115 of them then leave the page it lands on without using it. Step 1 measured 2.27 s saved per test on
the desktop, about 21 runner minutes per CI run for the tests that go straight to a blank page (step1-measurement.md). The
owner's limit for going on was 5 minutes.

## What Changes

- One shared helper signs a user in with `POST /api/auth/login` and leaves the cookie the server set in the page's cookie jar.
- `loginThenIsolate` and `registerAndLogin` with `isolate: true` or `waitForShell: true` use it.
- Tests that sign in and then go to a blank page on a separate line, or open another page themselves, switch to it where that is a plain swap.
- The contrast guard uses the helper instead of its own sign-in. The focus guard stays as it was: an extra audit row would change what it measures.
- Sign-in, sign-up, session and sign-out tests keep the form.

## Capabilities

None added or modified: test code only (`skip_specs: true`).

## Impact

`e2e/**` only. No product, backend or workflow change, no test removed, no assertion weakened, no rate limit changed.
