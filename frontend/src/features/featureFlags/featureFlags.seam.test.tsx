// HEL-2216 D10, the web half of the feature-flag wire seam. The /me and /connector-brands bodies the real backend routes write are
// committed under `shared-test-fixtures/feature-flags` (FeatureFlagSeamSpec asserts the server writes exactly these). Here the same
// files travel the REAL read path: an axios-layer stub (the httpClient is axios) -> httpClient -> authService -> the auth thunk and slice
// -> `useFeature`, and the real brand fetch -> useConnectorBrands -> the Add source picker. No user object is ever written to the store.

import { screen, waitFor } from "@testing-library/react";
import type { AxiosResponse, InternalAxiosRequestConfig } from "axios";

import brandsOff from "../../../../shared-test-fixtures/feature-flags/brands-off.json";
import brandsOn from "../../../../shared-test-fixtures/connector-brands/brands.json";
import meAllFree from "../../../../shared-test-fixtures/feature-flags/me-all-free.json";
import meAllOwner from "../../../../shared-test-fixtures/feature-flags/me-all-owner.json";
import meOffFree from "../../../../shared-test-fixtures/feature-flags/me-off-free.json";
import meOffOwner from "../../../../shared-test-fixtures/feature-flags/me-off-owner.json";
import meOwnerOnlyFree from "../../../../shared-test-fixtures/feature-flags/me-ownerOnly-free.json";
import meOwnerOnlyOwner from "../../../../shared-test-fixtures/feature-flags/me-ownerOnly-owner.json";
import { httpClient } from "../../services/httpClient";
import { renderWithStore } from "../../test/renderWithStore";
import { rehydrateAuth } from "../auth/state/authSlice";
import { AddSourceModal } from "../sources/ui/AddSourceModal";
import { useFeature } from "./useFeature";

const originalAdapter = httpClient.defaults.adapter;
let brandFetches = 0;

function serve(me: unknown, brands: unknown) {
  brandFetches = 0;
  httpClient.defaults.adapter = (config: InternalAxiosRequestConfig) => {
    const url = config.url ?? "";
    let data: unknown = [];
    if (url === "/api/auth/me") data = me;
    else if (url === "/api/connectors") data = { items: [] };
    else if (url === "/api/connector-brands") {
      brandFetches += 1;
      data = brands;
    }
    const response: AxiosResponse = { data, status: 200, statusText: "OK", headers: {}, config };
    return Promise.resolve(response);
  };
}

afterEach(() => {
  httpClient.defaults.adapter = originalAdapter;
});

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
    this.dispatchEvent(new Event("close"));
  });
});

function Probe() {
  return <p>{useFeature("googleSheets") ? "sheets:on" : "sheets:off"}</p>;
}

const cases = [
  { label: "Sheets off, free user", me: meOffFree, brands: brandsOff, on: false },
  { label: "Sheets off, owner user", me: meOffOwner, brands: brandsOff, on: false },
  { label: "Sheets on for all, free user", me: meAllFree, brands: brandsOn, on: true },
  { label: "Sheets on for all, owner user", me: meAllOwner, brands: brandsOn, on: true },
  {
    label: "Sheets on for owner only, free user",
    me: meOwnerOnlyFree,
    brands: brandsOff,
    on: false,
  },
  {
    label: "Sheets on for owner only, owner user",
    me: meOwnerOnlyOwner,
    brands: brandsOn,
    on: true,
  },
];

describe("feature flags: the committed /me and /connector-brands bodies through the real read path", () => {
  it.each(cases)("$label", async ({ me, brands, on }) => {
    serve(me, brands);
    const { store } = renderWithStore(
      <>
        <Probe />
        <AddSourceModal onClose={jest.fn()} />
      </>,
    );

    // Before the brand list loads, the picker renders the fallback list: it never shows a Sheets tile, whatever the flag says.
    expect(screen.queryByRole("radio", { name: "Google Sheets" })).not.toBeInTheDocument();

    await store.dispatch(rehydrateAuth());
    await screen.findByText(on ? "sheets:on" : "sheets:off");

    await waitFor(() => expect(brandFetches).toBe(1));
    // The brand list swaps in; wait for a tile only the server list changes the identity of, then judge the Sheets tile.
    await screen.findByRole("radio", { name: "CSV File" });
    await waitFor(() => {
      const tile = screen.queryByRole("radio", { name: "Google Sheets" });
      if (on) expect(tile).toBeInTheDocument();
      else expect(tile).not.toBeInTheDocument();
    });
    // And stays settled (no late flash of the tile for a user with the flag off).
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(Boolean(screen.queryByRole("radio", { name: "Google Sheets" }))).toBe(on);
  });
});
