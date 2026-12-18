import fixture from "../../../../shared-test-fixtures/connector-brands/brands.json";
import { isKnownBrandIconKey } from "./brandIcons";
import { FALLBACK_CONNECTOR_BRANDS } from "./connectorBrands";

describe("connector brands (HEL-2181)", () => {
  it("pins the production fallback list to the fixture the backend route test pins", () => {
    expect(FALLBACK_CONNECTOR_BRANDS).toEqual(fixture);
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
