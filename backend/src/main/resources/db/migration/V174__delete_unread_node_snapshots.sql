-- HEL-2272: a node that no Output is on loses its saved rows, and the writers that can cause that lock the pipeline row
-- FOR UPDATE.
--
-- WHY A TRIGGER. `node_snapshots` has no foreign key, and every reader starts from an Output, so the rows of a node without an
-- Output are unreadable. Outputs are removed by application deletes AND by foreign-key cascades with no application code (a
-- step, root or data source delete), some into pipelines the acting user cannot see under RLS. A trigger on `outputs` is the
-- only place that covers every path, in the deleting transaction.
--
-- WHY DEFERRED. A draft save deletes the removed Outputs BEFORE it inserts new ones, and "remove this Output and add another on
-- the same node" is how a user changes an Output's kind. Judged after the DELETE statement the new Output would lose its rows;
-- judged at COMMIT it keeps them. A deferred trigger must be a row trigger, so it runs once per deleted Output. It touches only
-- the nodes of Outputs this transaction deleted: rows left behind earlier under other nodes are not swept.
--
-- TWO STATEMENTS, one per node kind, so each can use its own partial unique index (idx_node_snapshots_keyed_unique,
-- idx_node_snapshots_root_unique). Each takes a fresh snapshot, so it sees rows a run committed while the delete waited for
-- the pipeline row.
--
-- RLS. `node_snapshots` and `outputs` are FORCE RLS and the migrating role is not BYPASSRLS, so under invoker rights the delete
-- would match zero rows without an error for a source owner cascading into another user's pipeline. The function is SECURITY
-- DEFINER, owned by `helio_privileged` (V122's shape), with `SET row_security = off` as the tripwire. No EXCEPTION block.
-- Grants it needs: SELECT on `outputs`; SELECT, DELETE on `node_snapshots`.
--
-- HAZARD FOR LATER MIGRATIONS: a deleted `outputs` row leaves a pending deferred trigger event, and `ALTER TABLE outputs` in
-- the SAME transaction then fails with "cannot ALTER TABLE ... because it has pending trigger events". A migration that deletes
-- Outputs and then alters the table must run `SET CONSTRAINTS ALL IMMEDIATE` in between.
--
-- THE LOCK FUNCTION is V137's `hel1629_lock_pipelines` with `FOR UPDATE` in place of `FOR NO KEY UPDATE`: same arguments, id
-- order, return value and grants. `FOR UPDATE` conflicts with the `FOR KEY SHARE` a run's or backfill's snapshot transaction
-- holds, so a delete waits for the write and a later write sees the delete. It is a function because an application-level lock
-- on the app pool locks ZERO rows, silently, for an editor or a source owner.
--
-- NEVER EDIT THIS FILE once applied anywhere: Flyway checksums comments too, and the dev database is shared by every
-- worktree.

CREATE OR REPLACE FUNCTION hel2272_delete_unread_node_snapshots() RETURNS TRIGGER
  LANGUAGE plpgsql
  SECURITY DEFINER
  SET search_path = pg_catalog, public
  SET row_security = off
AS $$
BEGIN
  IF OLD.node_step_id IS NOT NULL THEN
    DELETE FROM node_snapshots s
    WHERE s.pipeline_id = OLD.pipeline_id AND s.node_step_id = OLD.node_step_id
      AND NOT EXISTS (SELECT 1 FROM outputs o WHERE o.pipeline_id = OLD.pipeline_id AND o.node_step_id = OLD.node_step_id);
  ELSE
    DELETE FROM node_snapshots s
    WHERE s.pipeline_id = OLD.pipeline_id AND s.node_step_id IS NULL AND s.root_id = OLD.root_id
      AND NOT EXISTS (SELECT 1 FROM outputs o WHERE o.pipeline_id = OLD.pipeline_id AND o.node_step_id IS NULL AND o.root_id = OLD.root_id);
  END IF;
  RETURN NULL;
END;
$$;

GRANT CREATE ON SCHEMA public TO helio_privileged;

ALTER FUNCTION hel2272_delete_unread_node_snapshots() OWNER TO helio_privileged;

REVOKE CREATE ON SCHEMA public FROM helio_privileged;

GRANT SELECT ON outputs TO helio_privileged;
GRANT SELECT, DELETE ON node_snapshots TO helio_privileged;

CREATE CONSTRAINT TRIGGER hel2272_delete_unread_node_snapshots_trigger
  AFTER DELETE ON outputs
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW
  EXECUTE FUNCTION hel2272_delete_unread_node_snapshots();

-- `ENABLE ALWAYS` (V99's precedent): fires even under `session_replication_role = replica`.
ALTER TABLE outputs ENABLE ALWAYS TRIGGER hel2272_delete_unread_node_snapshots_trigger;

CREATE OR REPLACE FUNCTION hel2272_lock_pipelines_for_delete(p_pipeline_ids text[], p_source_ids text[]) RETURNS integer
  LANGUAGE plpgsql
  SECURITY DEFINER
  SET search_path = pg_catalog, public
  SET row_security = off
AS $$
DECLARE
  v_locked integer;
BEGIN
  PERFORM 1
  FROM pipelines p
  WHERE p.id = ANY (COALESCE(p_pipeline_ids, ARRAY[]::text[]))
     OR p.id IN (SELECT r.pipeline_id FROM pipeline_roots r WHERE r.data_source_id = ANY (COALESCE(p_source_ids, ARRAY[]::text[])))
  ORDER BY p.id
  FOR UPDATE OF p;
  GET DIAGNOSTICS v_locked = ROW_COUNT;
  RETURN v_locked;
END;
$$;

REVOKE ALL ON FUNCTION hel2272_lock_pipelines_for_delete(text[], text[]) FROM PUBLIC;

-- Dynamic on purpose: the migrating role differs per environment (V137).
DO $grant$
BEGIN
  EXECUTE format('GRANT EXECUTE ON FUNCTION hel2272_lock_pipelines_for_delete(text[], text[]) TO %I', current_user);
END
$grant$;

GRANT CREATE ON SCHEMA public TO helio_privileged;

ALTER FUNCTION hel2272_lock_pipelines_for_delete(text[], text[]) OWNER TO helio_privileged;

REVOKE CREATE ON SCHEMA public FROM helio_privileged;

GRANT SELECT, UPDATE ON pipelines TO helio_privileged;
GRANT SELECT ON pipeline_roots TO helio_privileged;
