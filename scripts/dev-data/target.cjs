// HEL-2254: which item is meant (kind and id) and which server the runs use. Nothing here connects to
// anything, and no message carries any part of a setting's value.
const { readFileSync } = require("node:fs");
const { join } = require("node:path");

class DevDataError extends Error {
  /** `code` is the exit status: 2 for a refusal, 1 for a failure. */
  constructor(code, message) {
    super(`dev-data: ${message}`);
    this.code = code;
  }
}
const refuse = (message) => new DevDataError(2, `refusing: ${message}`);

/** kind -> table, the id column's type, and for the non-user kinds the only tables a delete may reach. */
const KINDS = {
  user: { table: "users", cast: "uuid", reach: null },
  dashboard: {
    table: "dashboards",
    cast: "text",
    reach: ["panels", "user_dashboard_zoom", "share_tokens", "dashboard_folder_assignments"],
  },
  pipeline: {
    table: "pipelines",
    cast: "text",
    reach: [
      "pipeline_roots",
      "pipeline_steps",
      "pipeline_runs",
      "pipeline_run_assertions",
      "pipeline_schedules",
      "pipeline_auto_run_debounce",
      "binary_refs",
      "node_payload_history",
      "node_snapshot_versions",
      "outputs",
      "output_snapshot_history",
      "output_insights",
      "resource_folder_assignments",
      "alert_rules",
      "alert_events",
      "alert_inbox_entries",
    ],
  },
  "data-source": {
    table: "data_sources",
    cast: "text",
    reach: ["dataset_rows", "resource_folder_assignments"],
  },
};

function parseKind(kind) {
  if (!Object.hasOwn(KINDS, kind ?? "")) {
    throw refuse(
      `unknown kind; the kinds are ${Object.keys(KINDS).join(", ")}. ` +
        "For any other row, create it under a throwaway user and record that user",
    );
  }
  return { kind, ...KINDS[kind] };
}

const ID = /^([^/]*)\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/;

/** The databases an id of this ticket may name: `helio`, and the private database of its lane. */
function ticketDatabases(ticket) {
  const number = /^HEL-([0-9]+)$/.exec(ticket ?? "")?.[1];
  return number ? ["helio", `helio_hel${number}`] : ["helio"];
}

/** `<database>/<uuid>` */
function parseId(value, ticket) {
  const found = ID.exec(value ?? "");
  if (!found) throw refuse("the id must be <database>/<uuid>, for example helio_hel12/<uuid>");
  const [, database, uuid] = found;
  if (!ticketDatabases(ticket).includes(database)) {
    throw refuse(
      "the id's database is not allowed for this ticket: helio or helio_hel<ticket number>",
    );
  }
  return { database, uuid };
}

/** backend/.env as the backend's build reads it (backend/project/DevEnv.scala): no quote stripping. */
function readDotEnv(cwd) {
  let text;
  try {
    text = readFileSync(join(cwd, "backend/.env"), "utf8");
  } catch (e) {
    if (e.code === "ENOENT") return {};
    throw refuse("backend/.env could not be read");
  }
  const out = {};
  for (const line of text.split("\n").map((l) => l.trim())) {
    const at = line.indexOf("=");
    if (line.startsWith("#") || at < 0) continue;
    out[line.slice(0, at).trim()] = line.slice(at + 1).trim();
  }
  return out;
}

// The only accepted form, matched on the raw string so that nothing is normalised first. Another parameter
// (`host`, `service`, `options` ...) or a user part could send the client somewhere else; these three cannot.
const PARAMETER = String.raw`(?:(?:user|sslmode)=[A-Za-z0-9_.-]+|password=[^&#]*)`;
const SETTING = new RegExp(
  String.raw`^(?:jdbc:)?postgresql://(localhost|127\.0\.0\.1|\[::1\])(?::5432)?` +
    String.raw`/helio(?:_hel[0-9]+(?:_[A-Za-z0-9_]+)?)?(?:\?(${PARAMETER}(?:&${PARAMETER})*))?$`,
);
const ACCEPTED = ["user", "password", "sslmode"];

/** The libpq and pgjdbc parameter names a message may show. Any other name could be part of a password. */
const KNOWN_NAMES = new Set(
  `user password sslmode host hostaddr port dbname passfile channel_binding connect_timeout client_encoding
  options application_name fallback_application_name keepalives keepalives_idle keepalives_interval
  keepalives_count tcp_user_timeout replication gssencmode gsslib gssdelegation krbsrvname service
  target_session_attrs load_balance_hosts require_auth requirepeer requiressl sslnegotiation sslcompression
  sslcert sslkey sslpassword sslcertmode sslrootcert sslcrl sslcrldir sslsni ssl_min_protocol_version
  ssl_max_protocol_version PGHOST PGPORT PGDBNAME ssl sslfactory sslfactoryarg sslhostnameverifier
  sslpasswordcallback sslResponseTimeout socketFactory socketFactoryArg socketTimeout loginTimeout
  connectTimeout cancelSignalTimeout gssResponseTimeout protocolVersion loggerLevel loggerFile currentSchema
  readOnly readOnlyMode ApplicationName reWriteBatchedInserts prepareThreshold preparedStatementCacheQueries
  preparedStatementCacheSizeMiB databaseMetadataCacheFields databaseMetadataCacheFieldsMiB tcpKeepAlive
  tcpNoDelay targetServerType hostRecheckSeconds loadBalanceHosts stringtype binaryTransfer
  binaryTransferEnable binaryTransferDisable defaultRowFetchSize assumeMinServerVersion sendBufferSize
  receiveBufferSize maxSendBufferSize autosave cleanupSavepoints logUnclosedConnections unknownLength
  allowEncodingChanges jaasLogin jaasApplicationName kerberosServerName gssUseDefaultCreds sspiServiceClass
  useSpnego authenticationPluginClassName localSocketAddress escapeSyntaxCallMode adaptiveFetch
  adaptiveFetchMaximum adaptiveFetchMinimum quoteReturningIdentifiers groupStartupParameters xmlFactoryFactory
  disableColumnSanitiser hideUnprivilegedObjects logServerErrorDetail preferQueryMode maxResultBuffer`.split(
    /\s+/,
  ),
);
const shown = (name) => (KNOWN_NAMES.has(name) ? name : "unknown");

/** What is wrong with the first bad `name=value` of a query, or undefined. */
function parameterReason(query) {
  for (const pair of query.split("&")) {
    const at = pair.indexOf("=");
    const name = at < 0 ? pair : pair.slice(0, at);
    const value = pair.slice(at + 1);
    if (name.includes("%")) return "is percent-encoded outside the password";
    if (pair && at < 0) return `has a parameter without a value: ${shown(name)}`;
    if (!ACCEPTED.includes(name)) return `has a parameter that is not accepted: ${shown(name)}`;
    if (name === "password") {
      if (value.includes("#")) return "has a '#' in its password, which must be percent-encoded";
    } else if (value.includes("%")) {
      return "is percent-encoded outside the password";
    } else if (!/^[A-Za-z0-9_.-]+$/.test(value)) {
      return `has an invalid value for the parameter ${name}`;
    }
  }
  return undefined;
}

/** Why a setting that SETTING did not match is refused. It only words the message; it never accepts. */
function reason(value) {
  if (value === "") return "is empty";
  const scheme = /^(?:jdbc:)?postgresql:\/\//.exec(value);
  if (!scheme) return "is not a postgresql URL";
  const rest = value.slice(scheme[0].length);
  const mark = rest.indexOf("?");
  const base = mark < 0 ? rest : rest.slice(0, mark);
  if (base.includes("%")) return "is percent-encoded outside the password";
  const slash = base.indexOf("/");
  const authority = slash < 0 ? base : base.slice(0, slash);
  if (authority.includes("@")) return "has a user part";
  const host = /^(?:localhost|127\.0\.0\.1|\[::1\])(?::(.*))?$/.exec(authority);
  if (!host || authority.includes(",")) return "does not name a single literal loopback host";
  if (host[1] !== undefined && host[1] !== "5432") return "has a port other than 5432";
  if (!/^helio(?:_hel[0-9]+(?:_[A-Za-z0-9_]+)?)?$/.test(base.slice(slash + 1))) {
    return "does not name a helio database";
  }
  return (
    (mark < 0 ? undefined : parameterReason(rest.slice(mark + 1))) ?? "is not an accepted setting"
  );
}

/** The accepted query's parameters, each at most once. */
function parameters(query) {
  const found = new Map();
  for (const pair of query ? query.split("&") : []) {
    const at = pair.indexOf("=");
    const name = pair.slice(0, at);
    if (found.has(name)) throw refuse(`DATABASE_URL repeats the parameter ${name}`);
    found.set(name, pair.slice(at + 1));
  }
  return found;
}

/** A password as the driver reads it: percent-decoded, with `+` as a space. */
function decodePassword(value) {
  try {
    return decodeURIComponent(value.replaceAll("+", " "));
  } catch {
    throw refuse("DATABASE_URL has a malformed percent-encoding in its password");
  }
}

/** The process environment wins, even when empty; else backend/.env under `cwd`. */
function readServer(env, cwd) {
  const file = readDotEnv(cwd);
  const setting = (key) => (Object.hasOwn(env, key) ? env[key] : file[key]);
  const url = setting("DATABASE_URL");
  if (url === undefined) throw refuse("DATABASE_URL is not set");
  const found = SETTING.exec(url);
  if (!found) throw refuse(`DATABASE_URL ${reason(url)}`);
  const query = parameters(found[2]);
  // The URL's credentials win over DB_USER and DB_PASSWORD, each on its own, as the backend's driver has it.
  return {
    host: found[1] === "[::1]" ? "::1" : "127.0.0.1",
    user: query.get("user") || setting("DB_USER") || undefined,
    password: query.has("password")
      ? decodePassword(query.get("password"))
      : setting("DB_PASSWORD") || undefined,
  };
}

module.exports = { DevDataError, KINDS, refuse, parseKind, parseId, ticketDatabases, readServer };
