// HEL-1899 D4: the client half of the form/server paging seam. The same fixture is asserted on
// `RestPagination.parse`/`toJson` in RestPaginationFormSeamSpec.scala, so the form's composer and the
// server's parser cannot disagree silently.

import fs from "node:fs";
import path from "node:path";

import {
  buildRestPagination,
  validateRestPagination,
  type RestPaginationFormState,
} from "./restPagination";

interface FixtureCase {
  name: string;
  state: RestPaginationFormState;
  expect: { wire: unknown } | { errorField: string; wireIfSent?: unknown; note?: string };
}

const fixture = JSON.parse(
  fs.readFileSync(
    path.resolve(__dirname, "../../../../../shared-test-fixtures/rest-pagination-form.json"),
    "utf8",
  ),
) as { cases: FixtureCase[] };

describe("REST pagination form seam (shared fixture)", () => {
  it("covers a meaningful number of cases", () => {
    expect(fixture.cases.length).toBeGreaterThan(50);
  });

  it.each(fixture.cases.map((c) => [c.name, c] as const))("%s", (_name, c) => {
    if ("wire" in c.expect) {
      expect(validateRestPagination(c.state)).toStrictEqual({});
      expect(buildRestPagination(c.state)).toStrictEqual(c.expect.wire ?? undefined);
    } else {
      const errors = validateRestPagination(c.state);
      expect(Object.keys(errors)).toContain(c.expect.errorField);
      expect(errors[c.expect.errorField]).toEqual(expect.any(String));
      expect(errors[c.expect.errorField]).not.toBe("");
    }
  });
});
