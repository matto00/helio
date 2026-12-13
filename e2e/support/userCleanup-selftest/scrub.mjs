import { db, record } from "./harness.mjs";

// --- a failed DB call never leaks the connection URL, user or password ---------------------------
const SENTINEL_USER = "hel1301sentineluser";
const SENTINEL_PASSWORD = "hel1301sentinelpassword";
const SENTINEL_URL = `postgresql://${SENTINEL_USER}:${SENTINEL_PASSWORD}@127.0.0.1:1/hel1301sentineldb`;
const scrubbed = db.scrubSecrets(
  `could not connect to ${SENTINEL_URL} as ${SENTINEL_USER} with ${SENTINEL_PASSWORD}`,
  [SENTINEL_URL, SENTINEL_USER, SENTINEL_PASSWORD],
);
record(
  "scrubSecrets removes the URL, user and password",
  ![SENTINEL_URL, SENTINEL_USER, SENTINEL_PASSWORD].some((x) => scrubbed.includes(x)),
  scrubbed,
);
let thrown = "";
try {
  db.psql("SELECT 1;", {
    label: "selftest",
    unanchored: "selftest",
    connection: {
      url: SENTINEL_URL,
      env: {
        ...process.env,
        PGUSER: SENTINEL_USER,
        PGPASSWORD: SENTINEL_PASSWORD,
        PGCONNECT_TIMEOUT: "3",
      },
      secrets: [SENTINEL_URL, SENTINEL_USER, SENTINEL_PASSWORD],
    },
  });
} catch (e) {
  thrown = String(e && e.message);
}
record("a forced psql failure throws", thrown.startsWith("selftest: psql failed"), thrown);
record(
  "the thrown message carries no URL, user or password",
  ![SENTINEL_URL, SENTINEL_USER, SENTINEL_PASSWORD, "sentineldb"].some((x) => thrown.includes(x)),
  thrown,
);
