// HEL-2047 design.md D2/D6: the client's sort constants and label maps are pinned to the same fixtures the backend's
// `AuditEventSortSeamSpec` reads, so a value added on one side only turns a test red.
import { readFileSync } from "fs";
import { resolve } from "path";

import { AUDIT_SORT_DIRECTIONS, AUDIT_SORT_KEYS, DEFAULT_AUDIT_SORT } from "./types/auditSort";
import { ACTION_LABELS } from "./ui/actionLabels";
import { actorLabel } from "./ui/actorLabel";
import type { AuditSource } from "./types/auditEvent";

function fixture<T>(name: string): T {
  return JSON.parse(
    readFileSync(resolve(__dirname, "../../../../shared-test-fixtures/audit-sort", name), "utf8"),
  ) as T;
}

describe("audit sort seam (shared-test-fixtures/audit-sort)", () => {
  const options = fixture<{
    sorts: string[];
    directions: string[];
    default: { sort: string; direction: string };
  }>("sort-options.json");
  const labels = fixture<{ actions: Record<string, string>; actors: Record<string, string> }>(
    "labels.json",
  );

  it("client sort keys, directions and default equal the fixture", () => {
    expect([...AUDIT_SORT_KEYS]).toEqual(options.sorts);
    expect([...AUDIT_SORT_DIRECTIONS]).toEqual(options.directions);
    expect(DEFAULT_AUDIT_SORT).toEqual({
      key: options.default.sort,
      direction: options.default.direction,
    });
  });

  it("ACTION_LABELS equals the fixture's action labels", () => {
    expect(ACTION_LABELS).toEqual(labels.actions);
  });

  it("actorLabel() equals the fixture for every source", () => {
    expect(Object.keys(labels.actors).sort()).toEqual(["mcp", "pat", "system", "ui"]);
    for (const [source, label] of Object.entries(labels.actors)) {
      expect(actorLabel(source as AuditSource)).toBe(label);
    }
  });
});
