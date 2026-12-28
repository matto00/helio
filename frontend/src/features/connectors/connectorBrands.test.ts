import brandsOff from "../../../../shared-test-fixtures/feature-flags/brands-off.json";
import fixture from "../../../../shared-test-fixtures/connector-brands/brands.json";
import { isKnownBrandIconKey } from "./brandIcons";
import { FALLBACK_CONNECTOR_BRANDS } from "./connectorBrands";

describe("connector brands (HEL-2181)", () => {
  // HEL-2216 D7/D8: the fallback is what renders before the list loads, so it must be the list a user with every flag off gets:
  // no brand that a feature flag can hide. The full fixture below stays "every brand" (the all-on case).
  it("pins the production fallback list to the all-off fixture the backend route test pins", () => {
    expect(FALLBACK_CONNECTOR_BRANDS).toEqual(brandsOff);
  });

  it("keeps the full fixture as the all-off list plus the brands a flag hides", () => {
    expect(fixture.slice(0, brandsOff.length)).toEqual(brandsOff);
    expect(fixture.slice(brandsOff.length).map((b) => b.id)).toEqual([
      "bigquery",
      "gcs",
      "s3",
      "webhook",
      "twitch",
      "snowflake",
      "google_sheets",
    ]);
  });

  it("resolves every fixture icon key to a known icon, so no shipped tile uses the fallback", () => {
    for (const brand of fixture) {
      expect(isKnownBrandIconKey(brand.icon.key)).toBe(true);
    }
  });

  it("treats an unrecognised key as unknown", () => {
    expect(isKnownBrandIconKey("no-such-icon")).toBe(false);
  });
});
