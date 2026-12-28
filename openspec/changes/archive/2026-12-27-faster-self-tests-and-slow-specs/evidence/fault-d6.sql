-- The temporary migrations of the D6 red runs, as applied (V9001__hel2298_temporary_red.sql; deleted, never committed).

-- Run A
CREATE POLICY zz_red_insert ON pipeline_roots FOR INSERT WITH CHECK (true);
CREATE POLICY zz_red_update ON pipeline_roots FOR UPDATE USING (true);
CREATE POLICY zz_red_delete ON pipeline_roots FOR DELETE USING (true);
ALTER TABLE pipeline_steps DROP CONSTRAINT pipeline_steps_root_id_matches_parentless;
ALTER TABLE outputs DROP CONSTRAINT outputs_root_id_matches_node_step_id;
ALTER TABLE node_snapshots DROP CONSTRAINT node_snapshots_root_id_matches_node_step_id;
ALTER TABLE binary_refs DROP CONSTRAINT binary_refs_root_id_matches_node_step_id;
DROP INDEX users_email_lower_key;
CREATE UNIQUE INDEX users_email_lower_key ON users (email);
ALTER POLICY hel1387_dropped_output_config_keys_deny_all ON hel1387_dropped_output_config_keys USING (true);
ALTER POLICY hel1410_migrated_output_formats_deny_all ON hel1410_migrated_output_formats USING (true);
REVOKE SELECT ON hel1387_dropped_output_config_keys FROM helio_privileged;
REVOKE SELECT ON hel1410_migrated_output_formats FROM helio_privileged;
ALTER TABLE panels ALTER COLUMN kind DROP NOT NULL;

-- Run B
DROP POLICY pipeline_roots_select ON pipeline_roots;
