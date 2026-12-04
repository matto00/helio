/**
 * Registry-wide cap on tool descriptions (HEL-1959).
 *
 * Claude Code cuts an MCP tool description at 4096 characters (`description.length`, UTF-16 code
 * units, measured in HEL-1766). This test enumerates the tools from the live registry (the list an
 * MCP client receives), so a tool added later is covered without editing it. UTF-8 bytes are bounded
 * too, as a stricter hedge for clients that count bytes.
 */

import { listRegisteredTools } from "./testing/serverSurface.js";

const CAP = 4096;
/** The registry held 81 tools when this guard was written; fewer means a module stopped registering. */
const MIN_TOOLS = 81;

describe("every registered tool description fits the client description limit (HEL-1959)", () => {
  it("enumerates the whole registry, across modules, with non-empty descriptions", async () => {
    const tools = await listRegisteredTools();
    const names = tools.map((t) => t.name);

    expect(tools.length).toBeGreaterThanOrEqual(MIN_TOOLS);
    expect(names).toEqual(
      expect.arrayContaining(["describe_step_type", "add_output", "move_panels"]),
    );
    const empty = tools
      .filter((t) => !t.description || t.description.trim() === "")
      .map((t) => t.name);
    expect(empty).toEqual([]);
  });

  it(`no description exceeds ${CAP} UTF-16 code units or ${CAP} UTF-8 bytes`, async () => {
    const tools = await listRegisteredTools();
    const offenders = tools
      .map((t) => {
        const description = t.description ?? "";
        return {
          name: t.name,
          chars: description.length,
          bytes: Buffer.byteLength(description, "utf8"),
        };
      })
      .filter((r) => r.chars > CAP || r.bytes > CAP)
      .sort((a, b) => a.name.localeCompare(b.name))
      .map((r) => `${r.name}: ${r.chars} characters, ${r.bytes} bytes`);

    // One message names every offender, so a single run shows the whole picture.
    expect(offenders.join("\n")).toBe("");
  });
});
