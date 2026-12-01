// GUARD (HEL-1899, labelled like referenceMarks.guard.test.ts): the client's paging bounds are the
// fixture's `limits` and the JSON schema's `$defs.RestPagination`/`PaginationMaxRequests`. Any of the
// three drifting turns this red. The Scala spec pins the same `limits` to RestPagination's constants.

import fs from "node:fs";
import path from "node:path";

import { REST_PAGINATION_LIMITS } from "./restPagination";

const root = path.resolve(__dirname, "../../../../..");
const fixture = JSON.parse(
  fs.readFileSync(path.join(root, "shared-test-fixtures/rest-pagination-form.json"), "utf8"),
) as { limits: Record<string, { min: number; max: number; default?: number }> };
const schema = JSON.parse(
  fs.readFileSync(path.join(root, "schemas/sources/data-source.schema.json"), "utf8"),
) as {
  $defs: {
    PaginationMaxRequests: { minimum: number; maximum: number; description: string };
    RestPagination: {
      oneOf: Array<{ properties: Record<string, { minimum?: number; maximum?: number }> }>;
    };
  };
};

function schemaBounds(prop: string): { min: number; max: number } {
  const variant = schema.$defs.RestPagination.oneOf.find((v) => prop in v.properties);
  const p = variant?.properties[prop];
  if (!p || p.minimum === undefined || p.maximum === undefined) {
    throw new Error(`schema has no bounded ${prop}`);
  }
  return { min: p.minimum, max: p.maximum };
}

describe("GUARD: client paging bounds equal the fixture and the schema", () => {
  it("maxRequests", () => {
    expect(REST_PAGINATION_LIMITS.maxRequests).toEqual(fixture.limits.maxRequests);
    expect({
      min: schema.$defs.PaginationMaxRequests.minimum,
      max: schema.$defs.PaginationMaxRequests.maximum,
    }).toEqual({
      min: REST_PAGINATION_LIMITS.maxRequests.min,
      max: REST_PAGINATION_LIMITS.maxRequests.max,
    });
    expect(schema.$defs.PaginationMaxRequests.description).toContain(
      `default ${REST_PAGINATION_LIMITS.maxRequests.default}`,
    );
  });

  it.each(["startPage", "pageSize", "limit"] as const)("%s", (field) => {
    const client = REST_PAGINATION_LIMITS[field];
    expect(client).toEqual(fixture.limits[field]);
    expect(schemaBounds(field)).toEqual(client);
  });
});
