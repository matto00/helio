// HEL-514 D2: the brand of a stored connector, one function used by every create site and the connector picker. No brand id is
// special-cased anywhere: a brand is found by what the connector stores (`config.brand`), by its OAuth provider, or by its kind.

import type { ConnectorBrand } from "./connectorBrands";
import type { Connector } from "./types/connector";
import type { NewConnectorDraftClient } from "../proposals/utils/unresolvedConnectorRefs";

/** A generic brand is the plain one of a kind: its id is the kind. It adds nothing to the kind, so it is never stored. */
export function isGenericBrand(brand: ConnectorBrand): boolean {
  return brand.id === brand.kind;
}

/** The generic brand of `kind` in `brands`; a plain brand built on the spot for a kind the list does not know. */
export function genericBrandOf(brands: readonly ConnectorBrand[], kind: string): ConnectorBrand {
  return (
    brands.find((b) => b.id === kind && b.kind === kind) ?? {
      id: kind,
      displayName: kind,
      kind,
      transport: "http",
      authTypes: ["none"],
      icon: { type: "generic", key: "globe" },
    }
  );
}

/** `config.brand` when it names a known brand; else the brand whose `oauthProvider` is the connector's (a connector stored before
 *  brands existed); else the generic brand of the connector's kind. */
export function brandOfConnector(
  connector: Connector,
  brands: readonly ConnectorBrand[],
): ConnectorBrand {
  const stored = connector.config.brand;
  if (typeof stored === "string") {
    const known = brands.find((b) => b.id === stored);
    if (known) return known;
  }
  const provider = connector.config.oauthProvider;
  if (typeof provider === "string") {
    const byProvider = brands.find((b) => b.oauthProvider === provider);
    if (byProvider) return byProvider;
  }
  return genericBrandOf(brands, connector.kind);
}

/** Proposal drafts carry no brand and are REST only: they are created as the generic REST brand. */
export function brandForDraft(
  _draft: NewConnectorDraftClient | undefined,
  brands: readonly ConnectorBrand[],
): ConnectorBrand {
  return genericBrandOf(brands, "rest_api");
}
