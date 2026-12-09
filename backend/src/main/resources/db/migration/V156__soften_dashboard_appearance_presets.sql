-- Owner ruling 2026-12-08: soften the dashboard appearance presets (saturation cut, hue and lightness kept).
-- A dashboard stores the picked hexes in dashboards.appearance (jsonb, keys "background" / "gridBackground"), not a preset key, so
-- the stored colours are rewritten here -- but ONLY where the stored PAIR exactly equals an old preset's pair (hex compared
-- case-insensitively). A hand-picked colour, a mixed pair (one old preset hex plus anything else), "transparent" and a missing key
-- are left alone ("unless the user picked them"). Other keys in appearance are kept; last_updated and every other column are not
-- written (the only dashboards trigger acts on layout changes).
--
-- This table is the one place the old -> new values live; frontend theme.ts DASHBOARD_APPEARANCE_PRESETS must equal the new_*
-- columns (pinned by dashboardAppearancePresets.migrationSync.test.ts). No other table persists a preset hex: panels.appearance has
-- its own keys and no preset, the persona templates and the dashboard export/import carry whatever the dashboard stored.
--
-- dashboards is FORCE ROW LEVEL SECURITY and Flyway runs as the non-BYPASSRLS table owner with no app.current_user_id, so under FORCE
-- this UPDATE would silently touch zero rows. The NO FORCE / FORCE bracket follows V155 / V96 / V119.
ALTER TABLE dashboards NO FORCE ROW LEVEL SECURITY;

WITH preset_map (old_bg, old_grid, new_bg, new_grid) AS (
  VALUES
    ('#1a2035', '#1c2e4a', '#20232f', '#263040'), -- Twilight
    ('#0d2115', '#132a1e', '#121c16', '#18251e'), -- Forest
    ('#1e1035', '#261540', '#20182d', '#281f36'), -- Plum
    ('#2a1005', '#331508', '#22130d', '#291912'), -- Ember
    ('#141824', '#1a2030', '#181a20', '#1f222b'), -- Storm
    ('#061e20', '#0a2a2e', '#0c191a', '#122426'), -- Teal
    ('#250e15', '#301220', '#201317', '#291920'), -- Rose
    ('#1e1804', '#2a2208', '#18150a', '#221e10'), -- Gold
    ('#ece4d3', '#f6efe1', '#e7e2d8', '#f2eee5'), -- Paper
    ('#e0e6ef', '#eef2f8', '#e3e7ec', '#f0f2f6'), -- Mist
    ('#e2eadd', '#eef3ea', '#e3e7e0', '#eef1ec'), -- Sage
    ('#f0e2e5', '#f9edef', '#ede5e7', '#f7eff1')  -- Blush
)
UPDATE dashboards d
   SET appearance = d.appearance || jsonb_build_object('background', m.new_bg, 'gridBackground', m.new_grid)
  FROM preset_map m
 WHERE jsonb_typeof(d.appearance) = 'object'
   AND lower(d.appearance ->> 'background')     = m.old_bg
   AND lower(d.appearance ->> 'gridBackground') = m.old_grid;

ALTER TABLE dashboards FORCE ROW LEVEL SECURITY;
