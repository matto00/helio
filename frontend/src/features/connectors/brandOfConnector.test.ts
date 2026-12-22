// HEL-514 D2: the brand of a stored connector. Local brand objects only: the test must not depend on which brands ship.

import {
  brandForDraft,
  brandOfConnector,
  genericBrandOf,
  isGenericBrand,
} from "./brandOfConnector";
import { FALLBACK_CONNECTOR_BRANDS, type ConnectorBrand } from "./connectorBrands";
import type { Connector } from "./types/connector";

const acmeOAuth: ConnectorBrand = {
  id: "acme_sheets",
  displayName: "Acme Sheets",
  kind: "rest_api",
  transport: "http",
  authTypes: ["oauth2"],
  icon: { type: "generic", key: "sheet" },
  defaultBaseUrl: "https://sheets.example.test/v4",
  oauthProvider: "acme_provider",
};
const acmeKeyed: ConnectorBrand = { ...acmeOAuth, id: "acme_keyed", oauthProvider: undefined };
const brands: readonly ConnectorBrand[] = [...FALLBACK_CONNECTOR_BRANDS, acmeOAuth, acmeKeyed];

function connector(over: Partial<Connector> & { config: Connector["config"] }): Connector {
  return {
    id: "c1",
    ownerId: "u1",
    name: "C",
    kind: "rest_api",
    baseUrl: "https://x.example.test",
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
    dependentCount: 0,
    pending: false,
    ...over,
  };
}

describe("brandOfConnector", () => {
  it("uses the stored config.brand when it is a known brand", () => {
    const c = connector({ config: { authType: "none", brand: "acme_keyed" } });
    expect(brandOfConnector(c, brands).id).toBe("acme_keyed");
  });

  it("derives the brand from oauthProvider when no brand is stored (a pre-brand connector)", () => {
    const c = connector({ config: { authType: "oauth2", oauthProvider: "acme_provider" } });
    expect(brandOfConnector(c, brands).id).toBe("acme_sheets");
  });

  it("prefers the stored brand over the provider-derived one", () => {
    const c = connector({
      config: { authType: "oauth2", oauthProvider: "acme_provider", brand: "acme_keyed" },
    });
    expect(brandOfConnector(c, brands).id).toBe("acme_keyed");
  });

  it("ignores a stored brand it does not know and falls through to the provider, then the kind", () => {
    const viaProvider = connector({
      config: { authType: "oauth2", oauthProvider: "acme_provider", brand: "gone" },
    });
    expect(brandOfConnector(viaProvider, brands).id).toBe("acme_sheets");
    const viaKind = connector({ config: { authType: "bearer", brand: "gone" } });
    expect(brandOfConnector(viaKind, brands).id).toBe("rest_api");
  });

  it("falls back to the generic brand of the connector's kind", () => {
    expect(brandOfConnector(connector({ config: { authType: "bearer" } }), brands).id).toBe(
      "rest_api",
    );
    expect(
      brandOfConnector(connector({ kind: "sql", config: { authType: "none" } }), brands).id,
    ).toBe("sql");
  });

  it("an unknown provider is not a brand: the connector reads as generic REST", () => {
    const c = connector({ config: { authType: "oauth2", oauthProvider: "other" } });
    expect(brandOfConnector(c, brands).id).toBe("rest_api");
  });
});

describe("genericBrandOf / isGenericBrand / brandForDraft", () => {
  it("genericBrandOf picks the brand whose id is the kind, not another brand of that kind", () => {
    expect(genericBrandOf(brands, "rest_api").id).toBe("rest_api");
    expect(genericBrandOf([acmeOAuth, ...FALLBACK_CONNECTOR_BRANDS], "sql").id).toBe("sql");
  });

  it("genericBrandOf builds a plain brand for a kind the list does not know", () => {
    const made = genericBrandOf(brands, "mystery");
    expect(made).toMatchObject({ id: "mystery", kind: "mystery" });
  });

  it("isGenericBrand is true only when the id is the kind", () => {
    expect(isGenericBrand(genericBrandOf(brands, "rest_api"))).toBe(true);
    expect(isGenericBrand(acmeOAuth)).toBe(false);
  });

  it("brandForDraft returns the generic REST brand (drafts carry no brand), even with another REST brand listed first", () => {
    const draft = {
      name: "Stripe",
      baseUrl: "https://api.stripe.com",
      authType: "bearer",
      retrievalInstructions: "x",
    };
    expect(brandForDraft(draft, [acmeOAuth, ...FALLBACK_CONNECTOR_BRANDS]).id).toBe("rest_api");
    expect(brandForDraft(undefined, [acmeOAuth, ...FALLBACK_CONNECTOR_BRANDS]).id).toBe("rest_api");
  });
});
