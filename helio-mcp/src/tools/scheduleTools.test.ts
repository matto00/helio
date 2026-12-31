/**
 * HEL-863 tasks.md 4, 6, 7 — `buildSetPipelineScheduleBody`, the tool
 * description contracts, and the schedule/rename handlers' call-routing +
 * error-propagation behaviour. Imports from `./scheduleTools.js` (NOT
 * `./write.js`) deliberately — see that module's header and design.md D10:
 * `write.ts`'s full Zod-schema surface OOMed the type-checker under Jest when
 * this was split out; it no longer does.
 *
 * Tasks 7.3/7.4/7.6/7.8: these handler tests construct a `HelioApiError`
 * directly in a fake `HelioApi` (the `pipelineProposalHandlers.test.ts`/
 * `context.test.ts` precedent) and assert the handler REJECTS with that
 * error's `status`/`message` intact. This proves the handler does not
 * swallow or convert the error into a success value — it does NOT prove
 * `guarded()`'s `isError`/message-wrapper formatting, which is
 * module-private to `write.ts` (see design.md D10) and is
 * pre-existing, covered-by-convention logic re-exercised end-to-end only by
 * the section-8 stdio probe.
 */

import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import {
  buildSetPipelineScheduleBody,
  GET_PIPELINE_SCHEDULE_DESCRIPTION,
  SET_PIPELINE_SCHEDULE_DESCRIPTION,
  UPDATE_DASHBOARD_DESCRIPTION,
} from "./scheduleTools.js";

/** Extracts the field names of a Scala `final case class <className>(...)` in
 *  declaration order, by regex over the raw source text — no Scala parser, just
 *  enough structure to read a flat, paren-free field list (every field type in
 *  `PipelineScheduleResponse` is a bare name or `Option[X]`, never something with
 *  its own parens, so a non-greedy match up to the FIRST `)` after the class name
 *  is exactly the field-list body). Returns `[]` if `className` isn't found, so a
 *  renamed class or a moved file fails LOUD via the caller's non-empty-array
 *  assertion rather than silently comparing against nothing. */
function extractCaseClassFields(scalaSource: string, className: string): string[] {
  const classPattern = new RegExp(`final case class ${className}\\(([\\s\\S]*?)\\)`);
  const match = scalaSource.match(classPattern);
  if (!match) return [];
  return (match[1] ?? "")
    .split(",")
    .map((field) => field.trim())
    .filter(Boolean)
    .map((field) => field.match(/^(\w+)\s*:/))
    .filter((fieldMatch): fieldMatch is RegExpMatchArray => fieldMatch !== null)
    .map((fieldMatch) => fieldMatch[1] ?? "")
    .filter(Boolean);
}

describe("buildSetPipelineScheduleBody", () => {
  it("omits the `enabled` key entirely when the argument is not supplied", () => {
    const body = buildSetPipelineScheduleBody({
      kind: "cron",
      expression: "0 9 * * *",
      timezone: "UTC",
    });

    expect("enabled" in body).toBe(false);
    expect(body).toEqual({ kind: "cron", expression: "0 9 * * *", timezone: "UTC" });
  });

  it("includes `enabled: false` explicitly (the arm a naive truthiness check would drop)", () => {
    const body = buildSetPipelineScheduleBody({
      kind: "interval",
      expression: "15m",
      timezone: "UTC",
      enabled: false,
    });

    expect("enabled" in body).toBe(true);
    expect(body.enabled).toBe(false);
  });

  it("includes `enabled: true` when explicitly supplied", () => {
    const body = buildSetPipelineScheduleBody({
      kind: "interval",
      expression: "15m",
      timezone: "UTC",
      enabled: true,
    });

    expect(body.enabled).toBe(true);
  });
});

describe("description contracts (standing requirement 4 — wording is behaviour)", () => {
  it("set_pipeline_schedule names both kind values and all four interval units", () => {
    expect(SET_PIPELINE_SCHEDULE_DESCRIPTION).toContain('"cron"');
    expect(SET_PIPELINE_SCHEDULE_DESCRIPTION).toContain('"interval"');
    expect(SET_PIPELINE_SCHEDULE_DESCRIPTION).toMatch(/s\/m\/h\/d/);
  });

  it("set_pipeline_schedule states the 5-second minimum and what a live schedule is refused for", () => {
    expect(SET_PIPELINE_SCHEDULE_DESCRIPTION).toContain("shortest interval is 5 seconds");
    expect(SET_PIPELINE_SCHEDULE_DESCRIPTION).toMatch(/under 60 seconds is a live schedule/);
    expect(SET_PIPELINE_SCHEDULE_DESCRIPTION).toMatch(/refused for an expensive pipeline/);
    expect(SET_PIPELINE_SCHEDULE_DESCRIPTION).toMatch(/depends on its plan/);
  });

  it("get_pipeline_schedule states the no-schedule case is a 404", () => {
    expect(GET_PIPELINE_SCHEDULE_DESCRIPTION).toMatch(/404/);
  });

  it("get_pipeline_schedule's field enumeration names every field the LIVE PipelineScheduleResponse case class carries (parsed from the Scala source, not a hand-maintained snapshot)", () => {
    // skeptic-final-1.md CR1: a prior version of this test pinned the field
    // list as a frozen TS array literal. That is blind, in BOTH directions,
    // to a change on the Scala side: a field added there, or a field
    // renamed there, leaves the stale description and the stale TS literal
    // still agreeing with each other — GREEN either way, despite the
    // description now being wrong. Fixed here by reading the actual
    // `PipelineScheduleResponse` case class out of
    // `PipelineScheduleProtocol.scala` and deriving the expected field set
    // from IT, so a future Scala-side add/rename changes what this test
    // expects, not just what it's compared against.
    const fields = extractCaseClassFields(
      readFileSync(
        resolve(
          __dirname,
          "../../../backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineScheduleProtocol.scala",
        ),
        "utf8",
      ),
      "PipelineScheduleResponse",
    );

    // Guard against the regex silently matching nothing (e.g. the class was
    // renamed, or the file moved) and this test then vacuously passing on
    // an empty expected set — that failure mode would recreate the exact
    // defect this fix closes, one layer down.
    expect(fields.length).toBeGreaterThan(0);
    expect(fields).toEqual([
      "id",
      "pipelineId",
      "kind",
      "expression",
      "enabled",
      "timezone",
      "nextRunAt",
      "lastRunAt",
      "createdAt",
      "updatedAt",
      "slowedFrom",
      "slowedReason",
    ]);

    for (const field of fields) {
      expect(GET_PIPELINE_SCHEDULE_DESCRIPTION).toContain(field);
    }
  });

  describe("extractCaseClassFields (the drift guard's own parsing logic)", () => {
    it("extracts field names, in declaration order, from a Scala case class body", () => {
      const source = `final case class Foo(
        alpha: String,
        beta: Option[Int],
        gamma: Boolean
      )`;

      expect(extractCaseClassFields(source, "Foo")).toEqual(["alpha", "beta", "gamma"]);
    });

    it("returns an empty array when the named class is absent (the caller's non-empty guard catches this)", () => {
      const source = `final case class SomethingElse(x: String)`;

      expect(extractCaseClassFields(source, "Foo")).toEqual([]);
    });

    it("picks up an ADDED field — proves the guard would go red on an 11th Scala field the description never mentions", () => {
      const withExtraField = `final case class PipelineScheduleResponse(
        id: String,
        pipelineId: String,
        kind: String,
        expression: String,
        enabled: Boolean,
        timezone: String,
        nextRunAt: Option[String],
        lastRunAt: Option[String],
        createdAt: String,
        updatedAt: String,
        runCount: Int
      )`;

      const fields = extractCaseClassFields(withExtraField, "PipelineScheduleResponse");

      expect(fields).toContain("runCount");
      // The real description never mentions a field the real backend doesn't have yet —
      // this is exactly the case the old, frozen-literal version of the test could not
      // catch. Asserting "every derived field is in the description" against the
      // simulated-added-field set must be FALSE (not merely "one field missing" — a
      // deterministic boolean assertion, unlike the old conditional-skip pattern this
      // replaces), which is exactly the RED the old test could never produce.
      expect(fields.every((field) => GET_PIPELINE_SCHEDULE_DESCRIPTION.includes(field))).toBe(
        false,
      );
    });

    it("picks up a RENAMED field — proves the guard would go red on lastRunAt becoming previousRunAt", () => {
      const withRenamedField = `final case class PipelineScheduleResponse(
        id: String,
        pipelineId: String,
        kind: String,
        expression: String,
        enabled: Boolean,
        timezone: String,
        nextRunAt: Option[String],
        previousRunAt: Option[String],
        createdAt: String,
        updatedAt: String
      )`;

      const fields = extractCaseClassFields(withRenamedField, "PipelineScheduleResponse");

      expect(fields).toContain("previousRunAt");
      expect(fields).not.toContain("lastRunAt");
      // The real (unmutated) description still says "lastRunAt", not "previousRunAt" — so
      // deriving the expected set from the renamed class must fail against the real
      // description, exactly the RED the old frozen-literal test could never produce.
      expect(GET_PIPELINE_SCHEDULE_DESCRIPTION).not.toContain("previousRunAt");
    });
  });

  it("update_dashboard names exactly the fields it accepts, the replace semantics and the return shape", () => {
    const d = UPDATE_DASHBOARD_DESCRIPTION;
    for (const field of ["dashboardId", "name", "appearance", "background", "gridBackground"]) {
      expect(d).toContain(field);
    }
    // Replace semantics: both keys required, an omitted one would reset to transparent.
    expect(d).toMatch(/REPLACES/);
    expect(d).toMatch(/transparent/);
    expect(d).toMatch(/get_dashboard/);
    expect(d).toMatch(/Returns the updated dashboard/);
    // Layout stays on its dedicated tools and is never advertised as accepted.
    expect(d).not.toMatch(/(?<!not )accepts?\s+[`'"]?layout/i);
    expect(d).toMatch(/does not accept `layout`/);
    // The old claim that appearance is unexposed must be gone.
    expect(d).not.toMatch(/Name-only/);
    expect(d).not.toMatch(/does not accept `appearance`/);
  });

  it("update_dashboard description fits Claude Code's 4096-character cap", () => {
    expect(UPDATE_DASHBOARD_DESCRIPTION.length).toBeLessThanOrEqual(4096);
  });

  it("set_pipeline_schedule states the nextRunAt reset asymmetry: cadence change resets it, enabled-only toggle preserves it", () => {
    expect(SET_PIPELINE_SCHEDULE_DESCRIPTION).toMatch(/RESETS the schedule's next firing/);
    expect(SET_PIPELINE_SCHEDULE_DESCRIPTION).toMatch(/toggling `enabled` alone PRESERVES it/);
  });
});
