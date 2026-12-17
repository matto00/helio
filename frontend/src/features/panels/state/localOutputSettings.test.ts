// HEL-2172 design D4: the registry of Output settings saved in THIS tab. `localSettingsAt(O) = max(perOutput[O], allAt)`;
// it keeps the larger time per Output and is cleared with the session.
import { runSessionResets } from "../../../shared/session/sessionReset";
import {
  localSettingsAt,
  recordAllOutputSettingsChanged,
  recordOutputSettingsSaved,
  resetLocalOutputSettings,
} from "./localOutputSettings";

beforeEach(() => resetLocalOutputSettings());

describe("localOutputSettings", () => {
  it("knows nothing until a save is recorded", () => {
    expect(localSettingsAt("o1")).toBeNull();
  });

  it("records a per-Output save time and keeps the larger one", () => {
    recordOutputSettingsSaved("o1", 5_000);
    recordOutputSettingsSaved("o1", 3_000);
    recordOutputSettingsSaved("o1", 9_000);
    expect(localSettingsAt("o1")).toBe(9_000);
    expect(localSettingsAt("o2")).toBeNull();
  });

  it("the session-wide floor applies to every Output, and the larger of floor and per-Output time wins", () => {
    recordOutputSettingsSaved("o1", 5_000);
    recordAllOutputSettingsChanged(7_000);
    recordAllOutputSettingsChanged(4_000);
    expect(localSettingsAt("o1")).toBe(7_000);
    expect(localSettingsAt("anything")).toBe(7_000);
    recordOutputSettingsSaved("o1", 8_000);
    expect(localSettingsAt("o1")).toBe(8_000);
  });

  it("is cleared on session reset", () => {
    recordOutputSettingsSaved("o1", 5_000);
    recordAllOutputSettingsChanged(6_000);
    runSessionResets();
    expect(localSettingsAt("o1")).toBeNull();
  });
});
