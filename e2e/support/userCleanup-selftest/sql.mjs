import {
  record,
  A,
  B,
  buildUserDeleteSql,
  SYSTEM_USER_ID,
  BLOCKING_OWNED_TABLES,
} from "./harness.mjs";

// --- the SQL contains only the recorded literals, and no pattern predicate -------------------
const sql = buildUserDeleteSql([A, B]);
record("SQL carries both recorded ids", sql.includes(A.id) && sql.includes(B.id));
record("SQL carries both recorded emails", sql.includes(A.email) && sql.includes(B.email));
const uuidsInSql = sql.match(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/g) ?? [];
const allowedUuids = new Set([A.id, B.id, SYSTEM_USER_ID]);
record(
  "SQL has no UUID other than the recorded ids and the system-user exclusion",
  uuidsInSql.every((u) => allowedUuids.has(u)),
  uuidsInSql.join(","),
);
const noQuotedEmails = (sql.match(/'[^'\s]+@[^']*'/g) ?? []).filter(
  (s) => ![`'${A.email}'`, `'${B.email}'`, "'matt@helio.dev'"].includes(s),
);
record(
  "SQL has no email literal other than the recorded ones and the owner exclusion",
  noQuotedEmails.length === 0,
  noQuotedEmails.join(","),
);
for (const banned of [
  /\bLIKE\b/i,
  /\bILIKE\b/i,
  /\bSIMILAR\b/i,
  /~/,
  /\bnow\s*\(/i,
  /\binterval\b/i,
  /\bcurrent_(date|timestamp)\b/i,
]) {
  record(`SQL has no ${banned} predicate`, !banned.test(sql));
}
record(
  "SQL repeats the e2e-domain refusal",
  /split_part\(u\.email, '@', 2\) IN \('example\.test', 'example\.com'\)/.test(sql),
);
record("SQL repeats the owner-account exclusion", sql.includes("u.email <> 'matt@helio.dev'"));
record("SQL repeats the system-user exclusion", sql.includes(`u.id <> '${SYSTEM_USER_ID}'`));
record(
  "guard matches on exact id AND exact email",
  /JOIN hel1301_doomed d ON u\.id = d\.id AND u\.email = d\.email/.test(sql),
);
record("SQL asserts the matched count equals the recorded count", /IF matched <> 2 THEN/.test(sql));
record("SQL asserts the deleted count equals the recorded count", /IF removed <> 2 THEN/.test(sql));
record("SQL locks the doomed rows FOR UPDATE", /FOR UPDATE;/.test(sql));
record("SQL sets a lock_timeout", /SET LOCAL lock_timeout/.test(sql));
record("SQL is one transaction", sql.startsWith("BEGIN;") && sql.trimEnd().endsWith("COMMIT;"));
record(
  "user delete selects by id only",
  /DELETE FROM users WHERE id IN \(SELECT id FROM hel1301_doomed\);/.test(sql),
);
// node_snapshots has no foreign key to pipelines: its rows must be deleted by name, while the pipelines still exist.
const lockAt = sql.search(
  /PERFORM id FROM pipelines WHERE owner_id IN \(SELECT id FROM hel1301_doomed\) ORDER BY id FOR UPDATE;/,
);
const snapshotsAt = sql.indexOf(
  "DELETE FROM node_snapshots WHERE pipeline_id IN (SELECT id FROM pipelines WHERE owner_id IN (SELECT id FROM hel1301_doomed));",
);
const pipelinesAt = sql.indexOf("DELETE FROM pipelines WHERE");
record("SQL deletes the doomed users' pipelines' saved rows", snapshotsAt > -1);
record(
  "the pipelines are locked before their saved rows go, and those before the pipelines",
  lockAt > -1 && lockAt < snapshotsAt && snapshotsAt < pipelinesAt,
  `lock ${lockAt}, saved rows ${snapshotsAt}, pipelines ${pipelinesAt}`,
);
record(
  "the pipeline lock comes after the dashboard delete (the app's panels, dashboards, pipelines order)",
  lockAt > sql.indexOf("DELETE FROM dashboards WHERE"),
);
const everyDelete = sql.match(/DELETE FROM \w+ WHERE [^;]*;/g) ?? [];
record(
  "every DELETE is scoped to the doomed set",
  everyDelete.length === BLOCKING_OWNED_TABLES.length + 2 &&
    everyDelete.every((d) => d.includes("IN (SELECT id FROM hel1301_doomed)")),
  everyDelete.join(" | "),
);
