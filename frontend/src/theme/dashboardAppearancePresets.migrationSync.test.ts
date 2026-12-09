import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import { DASHBOARD_APPEARANCE_PRESETS } from "./theme";

// The preset hexes are persisted on dashboards, so changing them needs a migration (V156 softened them). The
// migration's `preset_map` rows list `old_bg, old_grid, new_bg, new_grid` per preset in this order, with the preset
// label in a trailing comment; the frontend presets must equal the new values.
const MIGRATION = resolve(
  __dirname,
  "../../../backend/src/main/resources/db/migration/V156__soften_dashboard_appearance_presets.sql",
);

function newPairsByLabel(): Map<string, [string, string]> {
  const map = new Map<string, [string, string]>();
  const row =
    /\('(#[0-9a-f]{6})', '(#[0-9a-f]{6})', '(#[0-9a-f]{6})', '(#[0-9a-f]{6})'\),?\s*--\s*(\w+)/gi;
  for (const m of readFileSync(MIGRATION, "utf8").matchAll(row)) {
    map.set(m[5], [m[3].toLowerCase(), m[4].toLowerCase()]);
  }
  return map;
}

describe("DASHBOARD_APPEARANCE_PRESETS vs migration V156", () => {
  it("equals the migration's new values for every preset", () => {
    const fromMigration = newPairsByLabel();
    expect(fromMigration.size).toBe(DASHBOARD_APPEARANCE_PRESETS.length);
    for (const preset of DASHBOARD_APPEARANCE_PRESETS) {
      expect([preset.label, fromMigration.get(preset.label)]).toEqual([
        preset.label,
        [preset.background.toLowerCase(), preset.gridBackground.toLowerCase()],
      ]);
    }
  });
});
