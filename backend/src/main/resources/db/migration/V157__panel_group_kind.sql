-- HEL-2028: registers the `group` panel kind and adds its config storage column (`group_config`:
-- {members:[{panelId, role?}], arrangement}). Same shape as V108: a CHECK cannot be widened in place, so it is
-- dropped and re-added with the seven-value predicate, and the column is added in the same statement group.
-- The NO FORCE / FORCE bracket follows V108 (pure DDL; every `panels` policy reads no config column).
ALTER TABLE panels NO FORCE ROW LEVEL SECURITY;

ALTER TABLE panels
  DROP CONSTRAINT panels_kind_check,
  ADD CONSTRAINT panels_kind_check
    CHECK (kind IN ('output', 'text', 'markdown', 'image', 'divider', 'form', 'group'));

ALTER TABLE panels ADD COLUMN group_config JSONB NULL;

ALTER TABLE panels FORCE ROW LEVEL SECURITY;
