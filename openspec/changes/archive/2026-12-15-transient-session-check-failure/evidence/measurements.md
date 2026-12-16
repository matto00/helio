# HEL-1577 measurements (task 4.6)

All runs: this lane's dev servers (frontend 7009, backend 9916, DB `helio_hel1577`), Chromium via Playwright, one worker,
a harness spec that is not committed (`hel1577-measure.spec.ts`). Raw outputs: `red-measure-unfixed.txt` (before) and the
lines quoted below (after).

## 1. A logged-out visitor reaches the login form as fast as before

Fresh browser context, `goto("/dashboards")` (a protected URL), time until `#email` is visible, 12 loads each.

| Build | ms per load | min | median | max |
| --- | --- | --- | --- | --- |
| before (unfixed) | 1216 1196 1119 1136 1127 1266 1328 1219 1183 1170 1139 1172 | 1119 | 1177.5 | 1328 |
| after | 1144 1111 1169 1183 1159 1184 1179 1138 1152 1157 1179 1168 | 1111 | 1163 | 1184 |

No added delay: a `401` returns from the loop with no wait (the unit test "401 signs out at once" awaits the thunk with no
timer advance, so any sleep would hang it).

## 2. A really exhausted bucket (not a stub)

A logged-in user sends 125 `GET /api/dashboards` with the session cookie: `ok=118 limited=7 retryAfter=54` (the first
requests of the page load count too). The same user then loads a protected URL in five tabs at once:

```
HEL1577-TABS shellAfterMs=56862 urls=["/dashboards" x5] meCount=10 byStatus={"200":5,"429":5}
 429 at 4636 4736 4765 4804 4813 ms; 200 at 54326 54425 55122 55267 56445 ms
```

- Unfixed build, same setup, one tab: `GET /api/auth/me` answered `429` and the page ended on `/login` (`red-measure-unfixed.txt`).
- Fixed build: every tab waited out `Retry-After` (54 s), sent ONE retry each, spread over 2.1 s (54326..56445 ms), all
  answered 200, all five tabs ended in the app, none visited `/login`.
- Request count in the window: 10 `/api/auth/me` requests for five tabs (two each), against the 120/min budget. The design
  worst case (ten tabs, every attempt used) is 50.

StrictMode double dispatch: still one check per mount (the HEL-1620 guard test in `App.test.tsx` passes unchanged, and the
dev server runs StrictMode: the browser run above shows exactly 2 `/api/auth/me` requests per tab, not 4).

## 3. `Retry-After` on a cross-origin 429 of `/api/auth/me`

Request to the backend origin (9916) with `Origin: http://localhost:7009`, the bucket exhausted:

```
HEL1577-CORS status=429 retry-after=54 expose=Retry-After allow-origin=http://localhost:7009
```

`Access-Control-Expose-Headers: Retry-After` is present, so the header is readable by the prod frontend (a different
origin). It comes from `ApiRoutesServiceWiring.corsSettings` (HEL-1990); nothing was added here.
