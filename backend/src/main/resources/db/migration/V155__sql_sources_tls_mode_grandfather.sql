-- HEL-1864 (owner ruling 2026-12-07, grandfather-flagged): every SQL source that exists today is written with an explicit
-- "tlsMode": "insecure", so it keeps connecting exactly as it did (encrypt when the server offers TLS, never verified) and shows the
-- insecure warning; its owner can switch it to "verify". A new source defaults to "verify" in code (SqlTlsMode), not here.
--
-- data_sources is FORCE ROW LEVEL SECURITY and Flyway runs as the non-BYPASSRLS table owner with no app.current_user_id, so under FORCE this
-- UPDATE would silently touch zero rows. The NO FORCE / FORCE bracket follows V96/V119; a missing bracket is invisible to a superuser run.
ALTER TABLE data_sources NO FORCE ROW LEVEL SECURITY;

UPDATE data_sources
   SET config = jsonb_set(config, '{tlsMode}', '"insecure"'::jsonb)
 WHERE source_type = 'sql'
   AND jsonb_typeof(config) = 'object'
   AND NOT (config ? 'tlsMode');

ALTER TABLE data_sources FORCE ROW LEVEL SECURITY;
