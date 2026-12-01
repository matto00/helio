-- HEL-1898: one in-transaction read of what a user may do to a dashboard RIGHT NOW, that does not depend on the row
-- visibility of the database context it is called from.
--
-- WHY. Dashboard PATCH, auto-layout and form submit re-check the editor's dashboard grant inside their own write
-- transaction (HEL-1889's convention). Those transactions run as ANOTHER user on the app pool: dashboard PATCH and
-- auto-layout as the dashboard's OWNER, a form submit as the FORM'S owner (HEL-1784), who may be an editor grantee.
-- `resource_permissions` is FORCE ROW LEVEL SECURITY and its SELECT policy (V36) shows a row only to the dashboard's owner
-- or to the named grantee, so a plain read under the form owner's context cannot see a SECOND editor's grant: the check
-- would answer "no access" and refuse a legitimate submit, a non-race behaviour change that only shows under real RLS
-- (dev and CI run as superuser). This function is SECURITY DEFINER, re-owned to `helio_privileged` (BYPASSRLS), with
-- `SET row_security = off` as the tripwire (re-created under the migrating role it fails loudly, 42501, instead of
-- silently matching nothing). It is V129's `hel1498_lock_panels` / V137's `hel1629_lock_pipelines` pattern.
--
-- RETURNS one of: 'owner', 'editor', 'viewer' (any other named role), 'no_access_public' (no named grant but a public
-- viewer grant), 'no_access', 'gone' (no such dashboard). The same rule as the Scala predicate
-- `DashboardWriteAccess.currentAction` (HEL-1889), which the parity spec `DashboardWriteAccessParitySpec` keeps in step.
--
-- EXECUTE. Not PUBLIC-executable (unlike `helio_can_access_dashboard`: it takes an arbitrary user id). Revoked from
-- PUBLIC and granted to the migrating role, i.e. CURRENT_USER (the production app role `helio`; the embedded test role is
-- `helio_migration_test`, so never a literal), BEFORE the re-own: afterwards the migrating role no longer owns the
-- function and could not change its ACL.
--
-- NEVER EDIT THIS FILE once applied anywhere: Flyway checksums comments too, and the dev database is shared by every
-- worktree.

-- plpgsql, not `LANGUAGE sql`: a SQL-language body is planned when the function is created, under the creating role, and
-- under FORCE ROW LEVEL SECURITY with `row_security = off` that planning itself fails (42501) for a non-superuser.
-- plpgsql plans on first call, as the owner (`helio_privileged`, BYPASSRLS). V137 is plpgsql for the same reason.
CREATE OR REPLACE FUNCTION helio_dashboard_write_access(p_dashboard_id text, p_user_id uuid) RETURNS text
  LANGUAGE plpgsql
  STABLE
  SECURITY DEFINER
  SET search_path = pg_catalog, public
  SET row_security = off
AS $$
DECLARE
  v_owner uuid;
  v_role  text;
BEGIN
  SELECT d.owner_id INTO v_owner FROM dashboards d WHERE d.id = p_dashboard_id;
  IF NOT FOUND THEN
    RETURN 'gone';
  END IF;
  IF v_owner = p_user_id THEN
    RETURN 'owner';
  END IF;
  SELECT p.role INTO v_role
  FROM resource_permissions p
  WHERE p.resource_type = 'dashboard' AND p.resource_id = p_dashboard_id AND p.grantee_id = p_user_id
  ORDER BY (p.role = 'editor') DESC
  LIMIT 1;
  IF FOUND THEN
    RETURN CASE WHEN v_role = 'editor' THEN 'editor' ELSE 'viewer' END;
  END IF;
  IF EXISTS (SELECT 1 FROM resource_permissions p
             WHERE p.resource_type = 'dashboard' AND p.resource_id = p_dashboard_id
               AND p.grantee_id IS NULL AND p.role = 'viewer') THEN
    RETURN 'no_access_public';
  END IF;
  RETURN 'no_access';
END;
$$;

REVOKE ALL ON FUNCTION helio_dashboard_write_access(text, uuid) FROM PUBLIC;

-- Dynamic on purpose: the migrating role differs per environment (see EXECUTE above).
DO $grant$
BEGIN
  EXECUTE format('GRANT EXECUTE ON FUNCTION helio_dashboard_write_access(text, uuid) TO %I', current_user);
END
$grant$;

GRANT SELECT ON dashboards, resource_permissions TO helio_privileged;

GRANT CREATE ON SCHEMA public TO helio_privileged;

ALTER FUNCTION helio_dashboard_write_access(text, uuid) OWNER TO helio_privileged;

REVOKE CREATE ON SCHEMA public FROM helio_privileged;
