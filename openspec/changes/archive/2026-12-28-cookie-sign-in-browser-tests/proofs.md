# One-off proofs (design D1, D2, D9)

Run on 2026-12-28 at commit ab81d1b58, in the scratch checkout `probe/`, against the lane servers and database.
The spec is `proofs-spec.txt` (scratch only, never part of `e2e/`); the runner's whole output is `proofs-run.txt`.
The command exits 1 because five of the seven tests are meant to fail.

## (a) A page opened after the helper is signed in as that user

Two users, two browser contexts. The page's own `fetch("/api/auth/me")` answers with the user asked for. Each user
then has one "Signed in" and one "Registered account" audit row, as after a form sign-in (D9).

```
PROOF-A asked=hel2300p-one-1798472585673-31670@example.test page answers=200 hel2300p-one-1798472585673-31670@example.test
PROOF-A audit rows: {"signedIn":1,"registered":1}
PROOF-A asked=hel2300p-two-1798472586010-99210@example.test page answers=200 hel2300p-two-1798472586010-99210@example.test
PROOF-A audit rows: {"signedIn":1,"registered":1}
  ✓  1 [dev] › e2e/zz-proofs.spec.ts:32:5 › a: two pages, two users, each page is signed in as its own (4.2s)
```

## (b) The helper fails loudly

b1 and b1b use the real backend. b2 to b4 use a fake sign-in server on a free loopback port.

```
  ✘  2 [dev] › e2e/zz-proofs.spec.ts:52:5 › b1: RED wrong password (expected to fail with the helper's message) (425ms)
  ✘  3 [dev] › e2e/zz-proofs.spec.ts:60:5 › b1b: RED an email nobody registered (557ms)
  ✘  4 [dev] › e2e/zz-proofs.spec.ts:86:7 › b2: RED a 200 answer with no cookie (332ms)
  ✘  5 [dev] › e2e/zz-proofs.spec.ts:86:7 › b3: RED a cookie the page's jar does not take (342ms)
  ✘  6 [dev] › e2e/zz-proofs.spec.ts:86:7 › b4: RED a 200 for a different user (350ms)
```

Their errors, in order:

```
    Error: signInWithCookie: POST /api/auth/login answered 401, not 200
    Error: signInWithCookie: POST /api/auth/login answered 401, not 200
    Error: signInWithCookie: the 200 answer set no helio_session cookie
    Error: signInWithCookie: the page's cookie jar did not take the helio_session cookie
    Error: signInWithCookie: the sign-in answered for a different user than the one asked
```

## (c) Same cookie attributes as the form

The value is reduced to "present" before printing.

```
PROOF-C form   [{"name":"helio_session","domain":"localhost","path":"/","httpOnly":true,"secure":false,"sameSite":"Lax","valuePresent":true,"lifetimeDays":30}]
PROOF-C helper [{"name":"helio_session","domain":"localhost","path":"/","httpOnly":true,"secure":false,"sameSite":"Lax","valuePresent":true,"lifetimeDays":30}]
  ✓  7 [dev] › e2e/zz-proofs.spec.ts:100:5 › c: the cookie has the same attributes as the form's (2.4s)
```

The users were removed by the run's own teardown: `[HEL-1301 e2e] deleted 4 recorded throwaway user(s)`.
