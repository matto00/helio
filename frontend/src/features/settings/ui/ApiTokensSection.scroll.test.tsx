// HEL-1858: the Expires column widens the tokens table past a phone-width card (375 px viewport: table 449 px in a
// 293 px scroller). The table scrolls inside its own card (`useScrollEdges`, like Connectors), shows the shared
// scroll-edge cue while there is more to the right, and keeps Revoke reachable in a sticky Actions column
// (DESIGN.md's sticky Actions recipe). jsdom does no layout, so the geometry is faked for the class toggling and
// the real measurement is recorded as evidence from the running app.

import { readFileSync } from "node:fs";
import { join } from "node:path";

import { configureStore } from "@reduxjs/toolkit";
import { render, screen } from "@testing-library/react";
import { Provider } from "react-redux";

import { toastsReducer } from "../../toasts/state/toastsSlice";
import { settingsReducer } from "../state/settingsSlice";
import { ApiTokensSection } from "./ApiTokensSection";

jest.mock("../services/apiTokenService", () => ({
  createApiToken: jest.fn(),
  revokeApiToken: jest.fn(),
}));

const SCROLLER = "api-tokens-section__table-scroll";
const css = readFileSync(join(__dirname, "ApiTokensSection.css"), "utf8");

function ruleBody(selector: string): string {
  const escaped = selector.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  const match = new RegExp(`(?:^|\\n)${escaped}\\s*\\{([^}]*)\\}`).exec(css);
  expect(match).not.toBeNull();
  return match?.[1] ?? "";
}

function renderWithToken() {
  const store = configureStore({ reducer: { settings: settingsReducer, toasts: toastsReducer } });
  render(
    <Provider store={store}>
      <ApiTokensSection
        tokens={[
          {
            id: "tok-1",
            name: "helio-mcp",
            createdAt: "2026-08-01T00:00:00Z",
            lastUsedAt: null,
            expiresAt: "2099-01-01T00:00:00Z",
          },
        ]}
      />
    </Provider>,
  );
}

describe("ApiTokensSection — narrow-viewport table containment", () => {
  it("wraps the tokens table in its own horizontal scroller", () => {
    renderWithToken();

    expect(screen.getByRole("table").parentElement).toHaveClass(SCROLLER);
  });

  it("styles that scroller as a positioned overflow-x: auto box", () => {
    const body = ruleBody(`.${SCROLLER}`);

    expect(body).toMatch(/overflow-x:\s*auto/);
    // Without a positioned scroller the `.sr-only` Actions label escapes it and widens `.app-content`.
    expect(body).toMatch(/position:\s*relative/);
  });

  it("paints the shared scroll-edge cue on the scroller", () => {
    expect(ruleBody(`.${SCROLLER}--left`)).toMatch(/box-shadow:/);
    expect(ruleBody(`.${SCROLLER}--right`)).toMatch(/box-shadow:/);
  });

  it("pins the Revoke column with the sticky Actions recipe", () => {
    const sticky = ruleBody(".api-tokens-list-table__td--actions");
    expect(sticky).toMatch(/position:\s*sticky/);
    expect(sticky).toMatch(/right:\s*0/);
    expect(sticky).toMatch(/z-index:\s*1/);
    // Fill and edge cue only while overflowing, gated on the scroller's own edge classes.
    expect(css).toMatch(
      new RegExp(
        `\\.${SCROLLER}--right \\.api-tokens-list-table__td--actions[^{]*\\{[^}]*box-shadow`,
      ),
    );
    expect(css).toMatch(
      new RegExp(
        `\\.${SCROLLER}--left \\.api-tokens-list-table__td--actions[^{]*\\{[^}]*background`,
      ),
    );
  });
});

describe("ApiTokensSection — scroll-edge state while overflowing", () => {
  const widths = { scrollWidth: 449, clientWidth: 293 };
  let scrollWidth: jest.SpyInstance;
  let clientWidth: jest.SpyInstance;

  beforeEach(() => {
    scrollWidth = jest
      .spyOn(HTMLElement.prototype, "scrollWidth", "get")
      .mockReturnValue(widths.scrollWidth);
    clientWidth = jest
      .spyOn(HTMLElement.prototype, "clientWidth", "get")
      .mockReturnValue(widths.clientWidth);
  });

  afterEach(() => {
    scrollWidth.mockRestore();
    clientWidth.mockRestore();
  });

  it("marks the scroller with the --right cue and makes it a labelled keyboard region", () => {
    renderWithToken();

    const scroller = screen.getByRole("region", { name: "API tokens table" });
    expect(scroller).toHaveClass(SCROLLER, `${SCROLLER}--right`);
    expect(scroller).toHaveAttribute("tabindex", "0");
    expect(scroller).toContainElement(screen.getByRole("table"));
  });
});
