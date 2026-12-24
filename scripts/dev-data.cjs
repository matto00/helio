// HEL-2254: concertino's `devData.exists` and `devData.delete` for the local dev database. The item is named
// only by CONCERTINO_FIXTURE_KIND and CONCERTINO_FIXTURE_ID. See docs/dev-data-teardown.md.
const { runPsql } = require("./dev-data/psql.cjs");
const { databaseCountSql, rowCountSql, anyKindSql, deleteSql } = require("./dev-data/sql.cjs");
const {
  DevDataError,
  refuse,
  parseKind,
  parseId,
  ticketDatabases,
  readServer,
} = require("./dev-data/target.cjs");

/** psql's answer to a count of one row by key: anything but 0 or 1 is not an answer. */
function oneOrNone(stdout) {
  const answer = stdout.trim();
  if (answer !== "0" && answer !== "1") throw new DevDataError(1, "the query gave no count");
  return answer === "1";
}

async function databaseThere(session, name) {
  const admin = { ...session, database: "postgres", values: { DEVDATA_DB: name } };
  return oneOrNone(await runPsql(admin, databaseCountSql));
}

/** `<kind> in <database>` for every row with this id, of any kind, in any database this ticket may name. */
async function foundAs(session, ticket) {
  const found = [];
  for (const database of ticketDatabases(ticket)) {
    if (!(await databaseThere(session, database))) continue;
    const kinds = await runPsql({ ...session, database }, anyKindSql);
    for (const kind of kinds.split("\n").filter(Boolean)) found.push(`${kind} in ${database}`);
  }
  return found;
}

/**
 * `absent` only after queries on the verified server found nothing, under the named kind and database and
 * under every other this ticket may name: a wrongly recorded row would otherwise pass teardown and stay.
 */
async function exists(session, target, database, ticket) {
  if (await databaseThere(session, database)) {
    if (oneOrNone(await runPsql(session, rowCountSql(target)))) return "present";
  } else if (database === "helio") {
    // A lane's database is dropped at Delivery, with its rows. Nothing drops `helio`.
    throw new DevDataError(1, "there is no helio database on the server");
  }
  const found = await foundAs(session, ticket);
  if (found.length === 0) return "absent";
  throw new DevDataError(
    1,
    `no ${target.kind} row in ${database} has this id, but it is found as: ${found.join(", ")}; ` +
      "record it with that kind and database",
  );
}

/** `port` is for the selftest's throwaway cluster; there is no flag or variable for it. */
async function main({ argv, env, cwd, port = 5432 }) {
  try {
    const [verb] = argv;
    if (argv.length !== 1 || (verb !== "exists" && verb !== "delete")) {
      throw refuse("usage: dev-data.cjs exists|delete");
    }
    const target = parseKind(env.CONCERTINO_FIXTURE_KIND);
    const { database, uuid } = parseId(env.CONCERTINO_FIXTURE_ID, env.CONCERTINO_TICKET_ID);
    const server = readServer(env, cwd);
    const session = { env, server, port, database, values: { DEVDATA_ID: uuid } };
    if (verb === "exists") {
      const answer = await exists(session, target, database, env.CONCERTINO_TICKET_ID);
      return { code: 0, stdout: `${answer}\n`, stderr: "" };
    }
    await runPsql(session, deleteSql(target));
    return { code: 0, stdout: "", stderr: `dev-data: deleted the ${target.kind}\n` };
  } catch (e) {
    if (e instanceof DevDataError) return { code: e.code, stdout: "", stderr: `${e.message}\n` };
    return { code: 1, stdout: "", stderr: "dev-data: failed\n" };
  }
}

module.exports = { main };

if (require.main === module) {
  main({ argv: process.argv.slice(2), env: process.env, cwd: process.cwd() }).then((result) => {
    process.stdout.write(result.stdout);
    process.stderr.write(result.stderr);
    process.exitCode = result.code;
  });
}
