// The SQL. Every value from outside arrives as a psql variable and is bound as a query parameter; table and
// column names come from the fixed kind map or from the catalog (quoted with %I, qualified with public).
const {
  SYSTEM_USER_ID,
  OWNER_EMAIL,
  E2E_EMAIL_DOMAINS,
} = require("../../e2e/support/userCleanupCore.cjs");
const { KINDS } = require("./target.cjs");

// Every session starts with this: a tunnel or cloud-sql-proxy also listens on loopback. A superuser session
// also means row-level security cannot hide a row and turn it into a false `absent`.
const SERVER_GUARD = `DO $guard$
BEGIN
  IF NOT coalesce((SELECT rolsuper FROM pg_catalog.pg_roles WHERE rolname = current_user), false) THEN
    RAISE EXCEPTION 'dev-data: refusing: the session is not a superuser, so this is not a local dev server';
  END IF;
  IF NOT coalesce(pg_catalog.inet_server_addr() <<= inet '127.0.0.0/8'
                  OR pg_catalog.inet_server_addr() = inet '::1', false) THEN
    RAISE EXCEPTION 'dev-data: refusing: the server address is not loopback';
  END IF;
  IF EXISTS (SELECT 1 FROM pg_catalog.pg_database WHERE datname = 'cloudsqladmin')
     OR EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'cloudsqlsuperuser') THEN
    RAISE EXCEPTION 'dev-data: refusing: the server has a Cloud SQL marker';
  END IF;
END
$guard$;`;

const databaseCountSql = `\\getenv dd_db DEVDATA_DB
${SERVER_GUARD}
SELECT pg_catalog.count(*) FROM pg_catalog.pg_database WHERE datname = $1 \\bind :dd_db \\g
`;

const rowCountSql = ({ table, cast }) => `\\getenv dd_id DEVDATA_ID
${SERVER_GUARD}
SELECT pg_catalog.count(*) FROM public.${table} WHERE id = $1::${cast} \\bind :dd_id \\g
`;

/** One line for each kind that has a row with this id. */
const anyKindSql = `\\getenv dd_id DEVDATA_ID
${SERVER_GUARD}
${Object.entries(KINDS)
  .map(
    ([kind, { table, cast }]) =>
      `SELECT '${kind}' FROM public.${table} WHERE id = $1::text::${cast}`,
  )
  .join("\nUNION ALL ")} \\bind :dd_id \\g
`;

const domains = E2E_EMAIL_DOMAINS.map((d) => d.replaceAll(".", "\\.")).join("|");

/** Locks the row and settles whose rows a delete may remove. */
const lockRoot = ({ kind, table }) =>
  kind === "user"
    ? `  SELECT email INTO v_email FROM public.users WHERE id = v_id::uuid FOR UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'dev-data: no users row has this id; nothing deleted';
  END IF;
  IF v_id = '${SYSTEM_USER_ID}' THEN
    RAISE EXCEPTION 'dev-data: refusing: the system user';
  END IF;
  IF pg_catalog.lower(v_email) = '${OWNER_EMAIL}' THEN
    RAISE EXCEPTION 'dev-data: refusing: the owner account';
  END IF;
  IF v_email !~ '^[^@]+@(${domains})$' THEN
    RAISE EXCEPTION 'dev-data: refusing: the user''s address is outside the throwaway domains';
  END IF;
  v_owner := v_id::uuid;`
    : `  SELECT owner_id INTO v_owner FROM public.${table} WHERE id = v_id FOR UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'dev-data: no ${table} row has this id; nothing deleted';
  END IF;
  IF v_owner IS NULL THEN
    RAISE EXCEPTION 'dev-data: refusing: the row has no owner';
  END IF;`;

// The foreign keys of the live schema, so a new table needs no change here.
const FOREIGN_KEYS = `  CREATE TEMP TABLE dd_fk ON COMMIT DROP AS
    SELECT c.conrelid AS child, ch.relname AS child_name, c.confrelid AS parent, pa.relname AS parent_name,
           c.confdeltype::text AS on_delete, k.first_column, k.join_on, k.set_columns
      FROM pg_catalog.pg_constraint c
      JOIN pg_catalog.pg_class ch ON ch.oid = c.conrelid
      JOIN pg_catalog.pg_class pa ON pa.oid = c.confrelid
     CROSS JOIN LATERAL (
       SELECT (pg_catalog.array_agg(a.attname ORDER BY u.n))[1] AS first_column,
              pg_catalog.string_agg(pg_catalog.format('ch.%I = pa.%I', a.attname, b.attname), ' AND ') AS join_on,
              pg_catalog.string_agg(pg_catalog.format('ch.%I IS NOT NULL', a.attname), ' AND ') AS set_columns
         FROM ROWS FROM (pg_catalog.unnest(c.conkey), pg_catalog.unnest(c.confkey))
              WITH ORDINALITY AS u(child_att, parent_att, n)
         JOIN pg_catalog.pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = u.child_att
         JOIN pg_catalog.pg_attribute b ON b.attrelid = c.confrelid AND b.attnum = u.parent_att
     ) k
     WHERE c.contype = 'f' AND c.conparentid = 0
       AND ch.relnamespace = 'public'::regnamespace AND pa.relnamespace = 'public'::regnamespace;`;

// Every row the delete would reach: the root, for a user every row that names it as owner, then all
// cascade children until nothing is added.
const REACH = ({
  kind,
  table,
}) => `  CREATE TEMP TABLE dd_reached (tbl oid, part oid, rid tid, PRIMARY KEY (tbl, part, rid)) ON COMMIT DROP;
  INSERT INTO pg_temp.dd_reached
    SELECT v_root, ch.tableoid, ch.ctid FROM public.${table} ch WHERE ch.id = v_id::${kind === "user" ? "uuid" : "text"};
  IF v_root = v_users THEN
    FOR f IN SELECT * FROM pg_temp.dd_fk WHERE parent = v_users AND on_delete NOT IN ('n', 'd') LOOP
      EXECUTE pg_catalog.format(
        'INSERT INTO pg_temp.dd_reached SELECT %s, ch.tableoid, ch.ctid FROM public.%I ch WHERE ch.%I = $1'
        ' ON CONFLICT DO NOTHING', f.child, f.child_name, f.first_column) USING v_owner;
    END LOOP;
  END IF;
  LOOP
    v_added := 0;
    FOR f IN SELECT * FROM pg_temp.dd_fk k WHERE k.on_delete = 'c' AND k.parent <> v_users
                AND EXISTS (SELECT 1 FROM pg_temp.dd_reached r WHERE r.tbl = k.parent) LOOP
      EXECUTE pg_catalog.format(
        'INSERT INTO pg_temp.dd_reached SELECT %s, ch.tableoid, ch.ctid FROM public.%I ch'
        ' JOIN public.%I pa ON %s'
        ' JOIN pg_temp.dd_reached r ON r.tbl = %s AND r.part = pa.tableoid AND r.rid = pa.ctid'
        ' ON CONFLICT DO NOTHING', f.child, f.child_name, f.parent_name, f.join_on, f.parent);
      GET DIAGNOSTICS v_new = ROW_COUNT;
      v_added := v_added + v_new;
    END LOOP;
    EXIT WHEN v_added = 0;
  END LOOP;`;

const TABLE_LIST = ({ kind, reach }) =>
  reach === null
    ? ""
    : `  SELECT pg_catalog.string_agg(c.relname || ' ' || r.n, ', ' ORDER BY c.relname) INTO v_outside
    FROM (SELECT tbl, pg_catalog.count(*) AS n FROM pg_temp.dd_reached WHERE tbl <> v_root GROUP BY tbl) r
    JOIN pg_catalog.pg_class c ON c.oid = r.tbl
   WHERE c.relname <> ALL (ARRAY[${reach.map((t) => `'${t}'`).join(", ")}]::name[]);
  IF v_outside IS NOT NULL THEN
    RAISE EXCEPTION 'dev-data: refusing: the delete would reach tables outside the ${kind} list (%)', v_outside;
  END IF;`;

// A reached row with an owner column must name this owner. A reached row without one belongs to what it
// hangs from, so every such parent must be reached too; a pipeline root belongs to its pipeline, not to
// the data source it reads.
const OWNERSHIP = `  FOR t IN SELECT DISTINCT r.tbl, c.relname AS name FROM pg_temp.dd_reached r
             JOIN pg_catalog.pg_class c ON c.oid = r.tbl WHERE r.tbl <> v_users ORDER BY c.relname LOOP
    SELECT pg_catalog.string_agg(pg_catalog.format('ch.%I IS DISTINCT FROM $1', k.first_column), ' OR ')
      INTO v_where FROM pg_temp.dd_fk k
     WHERE k.child = t.tbl AND k.parent = v_users AND k.on_delete NOT IN ('n', 'd');
    v_owned := v_where IS NOT NULL;
    IF NOT v_owned THEN
      SELECT pg_catalog.string_agg(pg_catalog.format(
               '(%s AND NOT EXISTS (SELECT 1 FROM public.%I pa JOIN pg_temp.dd_reached p'
               ' ON p.tbl = %s AND p.part = pa.tableoid AND p.rid = pa.ctid WHERE %s))',
               k.set_columns, k.parent_name, k.parent, k.join_on), ' OR ')
        INTO v_where FROM pg_temp.dd_fk k
       WHERE k.child = t.tbl AND k.parent <> v_users AND k.on_delete NOT IN ('n', 'd')
         AND NOT (k.child_name = 'pipeline_roots' AND k.first_column = 'data_source_id');
    END IF;
    CONTINUE WHEN v_where IS NULL;
    EXECUTE pg_catalog.format(
      'SELECT pg_catalog.count(*) FROM public.%I ch'
      ' JOIN pg_temp.dd_reached r ON r.tbl = %s AND r.part = ch.tableoid AND r.rid = ch.ctid WHERE %s',
      t.name, t.tbl, v_where) INTO v_new USING v_owner;
    CONTINUE WHEN v_new = 0;
    IF v_owned THEN
      v_owners := pg_catalog.concat_ws(', ', v_owners, t.name || ' ' || v_new);
    ELSE
      v_records := pg_catalog.concat_ws(', ', v_records, t.name || ' ' || v_new);
    END IF;
  END LOOP;
  IF v_owners IS NOT NULL OR v_records IS NOT NULL THEN
    RAISE EXCEPTION 'dev-data: refusing: the delete would remove rows %; nothing deleted', pg_catalog.concat_ws(
      ' and ', 'of another owner (' || v_owners || ')', 'of another record (' || v_records || ')');
  END IF;`;

// node_snapshots (a pipeline's saved rows) has no foreign key, so no catalog walk finds it: the rows of every reached
// pipeline go here, before the pipelines. This transaction is REPEATABLE READ, so rows a run commits after it began
// are not seen and stay.
const SAVED_ROWS = `  DELETE FROM public.node_snapshots s USING public.pipelines p, pg_temp.dd_reached r
   WHERE r.tbl = 'public.pipelines'::regclass AND r.part = p.tableoid AND r.rid = p.ctid AND s.pipeline_id = p.id;`;

// NO ACTION and RESTRICT keys and the zero-root trigger constrain the order, so a user's rows go in passes.
const OWNED_ROWS = `  LOOP
    v_failed := NULL;
    v_added := 0;
    FOR f IN SELECT * FROM pg_temp.dd_fk WHERE parent = v_users AND on_delete NOT IN ('n', 'd')
              ORDER BY child_name LOOP
      BEGIN
        EXECUTE pg_catalog.format('DELETE FROM public.%I WHERE %I = $1', f.child_name, f.first_column)
          USING v_owner;
        GET DIAGNOSTICS v_new = ROW_COUNT;
        v_added := v_added + v_new;
      EXCEPTION WHEN foreign_key_violation OR restrict_violation OR raise_exception THEN
        v_failed := f.child_name;
      END;
    END LOOP;
    EXIT WHEN v_failed IS NULL;
    IF v_added = 0 THEN
      RAISE EXCEPTION 'dev-data: the rows of % could not be deleted in any order; nothing deleted', v_failed;
    END IF;
  END LOOP;`;

/** One REPEATABLE READ transaction; any error rolls everything back. */
function deleteSql(target) {
  const { kind, table, cast } = target;
  return `\\getenv dd_id DEVDATA_ID
BEGIN ISOLATION LEVEL REPEATABLE READ;
SET LOCAL lock_timeout = '10s';
SELECT pg_catalog.set_config('dev_data.id', $1, true) \\bind :dd_id \\g
${SERVER_GUARD}
DO $work$
DECLARE
  v_id constant text := pg_catalog.current_setting('dev_data.id');
  v_users constant oid := 'public.users'::regclass;
  v_root constant oid := 'public.${table}'::regclass;
  v_owner uuid;
  v_email text;
  v_added bigint;
  v_new bigint;
  v_where text;
  v_owned boolean;
  v_outside text;
  v_owners text;
  v_records text;
  v_failed text;
  f record;
  t record;
BEGIN
${lockRoot(target)}
${FOREIGN_KEYS}
${REACH(target)}
${TABLE_LIST(target)}
${OWNERSHIP}
${SAVED_ROWS}
${kind === "user" ? OWNED_ROWS : ""}
  DELETE FROM public.${table} WHERE id = v_id::${cast};
  GET DIAGNOSTICS v_new = ROW_COUNT;
  IF v_new <> 1 THEN
    RAISE EXCEPTION 'dev-data: the row was not deleted; nothing deleted';
  END IF;
END
$work$;
COMMIT;
`;
}

module.exports = { databaseCountSql, rowCountSql, anyKindSql, deleteSql };
