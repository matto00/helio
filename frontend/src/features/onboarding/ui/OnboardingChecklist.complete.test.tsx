import { fireEvent, screen } from "@testing-library/react";
import { readFileSync } from "fs";
import { join } from "path";

import { fetchSources as fetchSourcesRequest } from "../../sources/services/dataSourceService";
import { getPipelines as getPipelinesRequest } from "../../pipelines/services/pipelineService";
import { renderWithStore } from "../../../test/renderWithStore";
import { noopCreateDashboardAction, withSource } from "../test/OnboardingChecklistFixtures";
import { OnboardingChecklist } from "./OnboardingChecklist";

jest.mock("../../sources/services/dataSourceService", () =>
  require("../test/OnboardingChecklistMockFactories").dataSourceServiceMock(),
);
jest.mock("../../pipelines/services/pipelineService", () =>
  require("../test/OnboardingChecklistMockFactories").pipelineServiceMock(),
);

const fetchSourcesMock = jest.mocked(fetchSourcesRequest);
const getPipelinesMock = jest.mocked(getPipelinesRequest);

describe("OnboardingChecklist", () => {
  beforeEach(() => {
    fetchSourcesMock.mockReset().mockResolvedValue([]);
    getPipelinesMock.mockReset().mockResolvedValue([]);
  });

  describe("all-three-complete", () => {
    const completeState = {
      dashboards: {
        items: [
          {
            id: "dash-1",
            name: "Ops",
            meta: {
              createdBy: "system",
              createdAt: "2026-01-01T00:00:00Z",
              lastUpdated: "2026-01-01T00:00:00Z",
            },
          },
        ],
        selectedDashboardId: "dash-1",
        status: "succeeded" as const,
      },
      sources: { status: "succeeded" as const, items: [{ id: "s1" } as never] },
      pipelines: {
        status: "succeeded" as const,
        items: [{ id: "p1", accessRole: "owner" } as never],
      },
      panels: {
        status: "succeeded" as const,
        loadedDashboardId: "dash-1",
        items: [{ id: "panel-1", dashboardId: "dash-1" } as never],
      },
    };

    it("keeps the chain on screen, ticked, with the completion title/lede (naming all five destinations) and a Done button", () => {
      renderWithStore(
        <OnboardingChecklist
          createDashboardAction={noopCreateDashboardAction()}
          emphasisVariant="primary"
        />,
        completeState,
      );
      expect(screen.getByText("That's the whole chain")).toBeInTheDocument();
      // Closing copy names all five nav destinations (closes the surviving
      // half of HEL-793).
      for (const destination of ["Dashboards", "Pipelines", "Sources", "Connectors", "Assistant"]) {
        expect(screen.getByText(new RegExp(destination))).toBeInTheDocument();
      }
      expect(
        screen.getAllByText(
          /^(Connect a data source|Shape it into outputs|Place them on a dashboard)$/,
        ),
      ).toHaveLength(3);
      const doneButton = screen.getByRole("button", { name: "Done" });
      expect(doneButton).toBeInTheDocument();
    });

    it("Done dismisses", () => {
      const { store } = renderWithStore(
        <OnboardingChecklist
          createDashboardAction={noopCreateDashboardAction()}
          emphasisVariant="primary"
        />,
        completeState,
      );
      fireEvent.click(screen.getByRole("button", { name: "Done" }));
      expect(store.getState().onboarding.active).toBe(false);
      expect(store.getState().onboarding.dismissed).toBe(true);
    });

    // HEL-792 — a regression test asserting COMPUTED styles, not just text
    // content/class name. `OnboardingChecklist.css` is mocked away by
    // jest's moduleNameMapper (like every `.css` import in this suite), so
    // this test loads the REAL file off disk with `fs.readFileSync` and
    // injects it into `document.head` as a real `<style>` tag — jsdom's CSS
    // engine then actually matches the selector and resolves declared
    // values (verified: a `var(...)` declaration comes back verbatim from
    // `getComputedStyle`, since jsdom doesn't evaluate custom properties,
    // but DOES apply the matching rule) onto the rendered element.
    const realCss = readFileSync(join(__dirname, "OnboardingChecklist.css"), "utf8");

    function renderWithInjectedCss(css: string) {
      const styleTag = document.createElement("style");
      styleTag.textContent = css;
      document.head.appendChild(styleTag);
      renderWithStore(
        <OnboardingChecklist
          createDashboardAction={noopCreateDashboardAction()}
          emphasisVariant="primary"
        />,
        completeState,
      );
      return () => styleTag.remove();
    }

    afterEach(() => {
      document.head.innerHTML = "";
    });

    it("the Done button's computed background/color come from the real CSS cascade (HEL-792)", () => {
      renderWithInjectedCss(realCss);
      const doneButton = screen.getByRole("button", { name: "Done" });
      const computed = getComputedStyle(doneButton);
      expect(computed.getPropertyValue("background")).toBe("var(--app-accent)");
      expect(computed.getPropertyValue("color")).toBe("var(--app-accent-ink)");
    });

    // (red-before-green, HEL-792's explicit requirement) — with the
    // governing rule's declarations stripped out of the SAME real
    // stylesheet (simulating the cascade being deliberately broken), the
    // assertion above must fail. Proves this test can actually catch a
    // regression, not just echo back whatever renders.
    it("(red-before-green) stripping the governing rule's declarations from the real stylesheet fails the computed-style assertion", () => {
      const brokenCss = realCss.replace(
        /\.onboarding-checklist__done--primary\s*\{[^}]*\}/,
        ".onboarding-checklist__done--primary { }",
      );
      // Confirm the probe actually found and blanked the rule — otherwise
      // this "red" case would trivially pass for the wrong reason.
      expect(brokenCss).not.toEqual(realCss);
      renderWithInjectedCss(brokenCss);
      const doneButton = screen.getByRole("button", { name: "Done" });
      const computed = getComputedStyle(doneButton);
      expect(computed.getPropertyValue("background")).not.toBe("var(--app-accent)");
      expect(computed.getPropertyValue("color")).not.toBe("var(--app-accent-ink)");
    });
  });

  describe("emphasis (D6)", () => {
    it("uses the Primary recipe on the first incomplete step's action in the superseding placement", () => {
      renderWithStore(
        <OnboardingChecklist
          createDashboardAction={noopCreateDashboardAction()}
          emphasisVariant="primary"
        />,
        { sources: { status: "idle" } },
      );
      expect(screen.getByRole("button", { name: "Go to Data Sources" })).toHaveClass(
        "onboarding-checklist__action--primary",
      );
    });

    it("uses the Secondary recipe above the grid instead", () => {
      renderWithStore(
        <OnboardingChecklist
          createDashboardAction={noopCreateDashboardAction()}
          emphasisVariant="secondary"
        />,
        { sources: { status: "idle" } },
      );
      expect(screen.getByRole("button", { name: "Go to Data Sources" })).toHaveClass(
        "onboarding-checklist__action--secondary",
      );
    });

    it("non-emphasized steps use Ghost regardless of placement", () => {
      renderWithStore(
        <OnboardingChecklist
          createDashboardAction={noopCreateDashboardAction()}
          emphasisVariant="primary"
        />,
        { sources: { status: "idle" }, pipelines: { status: "idle" } },
      );
      const pipelineButton = screen.getByRole("button", { name: "New pipeline" });
      expect(pipelineButton).toHaveClass("onboarding-checklist__action--ghost");
    });
  });
});

// HEL-1773 D0: the "make a dashboard" step counts the dashboards the user OWNS; one shared with them does not complete it.
describe("OnboardingChecklist and shared dashboards (HEL-1773)", () => {
  it("a list with only a shared dashboard still offers New dashboard, and never Add panel", () => {
    renderWithStore(
      <OnboardingChecklist
        createDashboardAction={noopCreateDashboardAction()}
        emphasisVariant="primary"
      />,
      {
        auth: { status: "authenticated", currentUser: { id: "me" } as never },
        dashboards: {
          items: [{ id: "shared-1", name: "Theirs", accessRole: "viewer", ownerId: "other" }],
          selectedDashboardId: "shared-1",
          status: "succeeded",
        },
        ...withSource,
      },
    );
    expect(screen.getByRole("button", { name: "New dashboard" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Add panel" })).not.toBeInTheDocument();
  });
});

// HEL-2077: the "make a pipeline" step counts the pipelines the user OWNS; one shared with them does not complete it.
describe("OnboardingChecklist and shared pipelines (HEL-2077)", () => {
  const withPipelines = (items: unknown[]) => ({
    auth: { status: "authenticated" as const, currentUser: { id: "me" } as never },
    ...withSource,
    pipelines: { status: "succeeded" as const, items: items as never },
  });

  it("a list with only a shared pipeline still offers New pipeline", () => {
    renderWithStore(
      <OnboardingChecklist
        createDashboardAction={noopCreateDashboardAction()}
        emphasisVariant="primary"
      />,
      withPipelines([{ id: "p9", name: "Theirs", accessRole: "viewer", ownerId: "other" }]),
    );
    expect(screen.getByRole("button", { name: "New pipeline" })).toBeInTheDocument();
  });

  it("an owned pipeline completes the step", () => {
    renderWithStore(
      <OnboardingChecklist
        createDashboardAction={noopCreateDashboardAction()}
        emphasisVariant="primary"
      />,
      withPipelines([{ id: "p1", name: "Mine", accessRole: "owner", ownerId: "me" }]),
    );
    expect(screen.queryByRole("button", { name: "New pipeline" })).not.toBeInTheDocument();
  });
});
