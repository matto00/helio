// HEL-604: fixtures shared by the webhook source specs. The token is a made-up value of the real shape, never a real one.

import type { ReactElement } from "react";

import { renderWithStore } from "../../../test/renderWithStore";
import { sheetsOnUser } from "../../../test/sheetsOn";
import type { DataSource } from "../types/dataSource";

/** Renders with a signed-in user for whom `webhookSource` is on (or off). */
export function renderAsWebhookUser(ui: ReactElement, flagOn = true) {
  return renderWithStore(ui, {
    auth: {
      status: "authenticated",
      currentUser: sheetsOnUser({ features: { webhookSource: flagOn } }),
    },
  });
}

export const FAKE_TOKEN = "helio_whk_FAKEfakeFAKEfakeFAKEfakeFAKEfakeFAKEfake123";

export function webhookSource(overrides: Partial<{ id: string; rootSelector: string }> = {}) {
  const { id = "wh-1", rootSelector } = overrides;
  return {
    id,
    name: "Order events",
    type: "webhook",
    createdAt: "2026-12-01T00:00:00Z",
    updatedAt: "2026-12-01T00:00:00Z",
    config: rootSelector === undefined ? {} : { rootSelector },
    inferredSchema: [],
  } as DataSource;
}
