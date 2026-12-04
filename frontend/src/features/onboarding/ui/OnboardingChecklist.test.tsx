import { fireEvent, screen, waitFor, within } from "@testing-library/react";

import { fetchSources as fetchSourcesRequest } from "../../sources/services/dataSourceService";
import { getPipelines as getPipelinesRequest } from "../../pipelines/services/pipelineService";
import { renderWithStore } from "../../../test/renderWithStore";
import {
  LocationProbe,
  noopCreateDashboardAction,
  withSource,
} from "../test/OnboardingChecklistFixtures";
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

  // Spec: "The checklist teaches the source-to-output-to-dashboard model in
  // words and in glyphs" — exactly three steps, verbatim copy.
  it("renders exactly three steps with D8's copy verbatim for the in-progress state", () => {
    renderWithStore(
      <OnboardingChecklist
        createDashboardAction={noopCreateDashboardAction()}
        emphasisVariant="primary"
      />,
      { sources: { status: "idle" }, pipelines: { status: "idle" } },
    );

    expect(screen.getByText("Build your first dashboard")).toBeInTheDocument();
    expect(
      screen.getByText(
        "Helio turns a data source into a dashboard in three steps — each one feeds the next.",
      ),
    ).toBeInTheDocument();
    expect(screen.getByText("Connect a data source")).toBeInTheDocument();
    expect(screen.getByText("A CSV, a database, or an API.")).toBeInTheDocument();
    expect(screen.getByText("Shape it into outputs")).toBeInTheDocument();
    expect(
      screen.getByText("Turn that source into the Outputs your dashboards will show."),
    ).toBeInTheDocument();
    expect(screen.getByText("Place them on a dashboard")).toBeInTheDocument();
    expect(
      screen.getByText("Pick an Output and drop it onto a dashboard to see your data."),
    ).toBeInTheDocument();
    expect(screen.queryByText(/[Tt]ype/)).not.toBeInTheDocument();
    expect(screen.queryByText(/[Mm]etric/)).not.toBeInTheDocument();
  });

  // task 2.5/D8 — each step's glyph comes from `shared/chrome/sections.ts`,
  // matching the same icon the nav uses for that section (closes HEL-794).
  it("each step carries its section's own nav glyph", () => {
    const { container } = renderWithStore(
      <OnboardingChecklist
        createDashboardAction={noopCreateDashboardAction()}
        emphasisVariant="primary"
      />,
      withSource,
    );
    const titles = container.querySelectorAll(".onboarding-checklist__step-title");
    expect(titles[0].querySelector(".lucide-database")).toBeInTheDocument(); // /sources
    expect(titles[1].querySelector(".lucide-workflow")).toBeInTheDocument(); // /pipelines
    expect(titles[2].querySelector(".lucide-layout-dashboard")).toBeInTheDocument(); // /
  });

  describe("step completion state (D10)", () => {
    it("an indeterminate (idle/loading) collection renders a Skeleton indicator, not a check or an empty box, and keeps its action available", () => {
      const { container } = renderWithStore(
        <OnboardingChecklist
          createDashboardAction={noopCreateDashboardAction()}
          emphasisVariant="primary"
        />,
        { sources: { status: "loading" } },
      );
      const sourceStep = container.querySelectorAll(
        ".onboarding-checklist__step",
      )[0] as HTMLElement;
      expect(sourceStep.querySelector(".ui-skeleton")).toBeInTheDocument();
      expect(within(sourceStep).getByText("Go to Data Sources")).toBeEnabled();
    });

    it("a complete collection renders a check and no button", () => {
      const { container } = renderWithStore(
        <OnboardingChecklist
          createDashboardAction={noopCreateDashboardAction()}
          emphasisVariant="primary"
        />,
        { sources: { status: "succeeded", items: [{ id: "s1" } as never] } },
      );
      const sourceStep = container.querySelectorAll(
        ".onboarding-checklist__step",
      )[0] as HTMLElement;
      expect(sourceStep.querySelector(".lucide-check")).toBeInTheDocument();
      expect(within(sourceStep).queryByText("Go to Data Sources")).not.toBeInTheDocument();
    });

    // D10 — never reads as unchecked; surfaces an announced retry instead.
    it("a failed collection renders an announced error with Retry, never as unchecked/incomplete", () => {
      renderWithStore(
        <OnboardingChecklist
          createDashboardAction={noopCreateDashboardAction()}
          emphasisVariant="primary"
        />,
        { sources: { status: "failed", error: "Failed to load sources." } },
      );

      const alert = screen.getByRole("alert");
      expect(alert).toHaveTextContent("Failed to load sources.");
      expect(screen.getByRole("button", { name: "Retry" })).toBeInTheDocument();
      // Not rendered as the ordinary "Go to Data Sources" action.
      expect(screen.queryByText("Go to Data Sources")).not.toBeInTheDocument();
    });

    it("retry re-dispatches the failed collection's fetch", async () => {
      renderWithStore(
        <OnboardingChecklist
          createDashboardAction={noopCreateDashboardAction()}
          emphasisVariant="primary"
        />,
        { sources: { status: "failed", error: "Failed to load sources." } },
      );

      fireEvent.click(screen.getByRole("button", { name: "Retry" }));
      await waitFor(() => expect(fetchSourcesMock).toHaveBeenCalledTimes(1));
      // Let the default-mocked resolution settle (status -> succeeded)
      // before the test ends.
      await waitFor(() =>
        expect(screen.getByRole("button", { name: "Go to Data Sources" })).toBeInTheDocument(),
      );
    });

    // (probe-confirmed, not assumed) — `fetchSources` has no `condition`
    // guard (finding #3's named hazard: "a hand-rolled always-enabled Retry
    // double-fires GET /api/data-sources on a double-click"). Verified here:
    // the FIRST click's dispatch synchronously flips `sources.status` to
    // "loading" (React 18 batches the reducer update into the same commit as
    // the click), which swaps this step out of its `failed` branch entirely
    // — so the Retry control itself is gone before a second click could ever
    // land on it. A naive implementation that kept its own "is this failed"
    // flag independent of `status` (rather than deriving straight from it)
    // would leave the Retry button sitting there for a genuine double-fire —
    // this step's status-derived rendering rules that out structurally.
    it("a rapid second click cannot double-fire — the collection's own status flips away from 'failed' on the very first dispatch", async () => {
      renderWithStore(
        <OnboardingChecklist
          createDashboardAction={noopCreateDashboardAction()}
          emphasisVariant="primary"
        />,
        { sources: { status: "failed", error: "Failed to load sources." } },
      );

      fireEvent.click(screen.getByRole("button", { name: "Retry" }));

      expect(screen.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
      expect(fetchSourcesMock).toHaveBeenCalledTimes(1);

      // Nothing left in this slot reads as a retry control at all now — the
      // step rendered its indeterminate (Skeleton) state instead.
      expect(screen.getByRole("button", { name: "Go to Data Sources" })).toBeInTheDocument();

      // Let the default-mocked resolution settle before the test ends.
      await waitFor(() => expect(screen.getByRole("button", { name: "Go to Data Sources" })));
    });
  });

  // ADDED requirement: "An unmet precondition leaves a step unavailable" —
  // the "shape it into outputs" step names "at least one source exists" as
  // its example precondition.
  it("the pipeline step's action is unavailable with no source connected yet", () => {
    renderWithStore(
      <OnboardingChecklist
        createDashboardAction={noopCreateDashboardAction()}
        emphasisVariant="primary"
      />,
      { sources: { status: "succeeded", items: [] } },
    );
    expect(screen.getByRole("button", { name: "New pipeline" })).toBeDisabled();
  });

  it("the pipeline step's action is available once a source exists", () => {
    renderWithStore(
      <OnboardingChecklist
        createDashboardAction={noopCreateDashboardAction()}
        emphasisVariant="primary"
      />,
      withSource,
    );
    expect(screen.getByRole("button", { name: "New pipeline" })).toBeEnabled();
  });

  it("with no dashboard yet, the placement step's action creates a dashboard, not the Output picker", () => {
    renderWithStore(
      <OnboardingChecklist
        createDashboardAction={noopCreateDashboardAction()}
        emphasisVariant="primary"
      />,
      { dashboards: { items: [], selectedDashboardId: null, status: "succeeded" }, ...withSource },
    );
    expect(screen.getByRole("button", { name: "New dashboard" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Add panel" })).not.toBeInTheDocument();
  });

  it("once a dashboard exists, the placement step's action opens the Output picker (Add panel), never PanelCreationModal", () => {
    renderWithStore(
      <OnboardingChecklist
        createDashboardAction={noopCreateDashboardAction()}
        emphasisVariant="primary"
      />,
      {
        dashboards: {
          items: [{ id: "dash-1" } as never],
          selectedDashboardId: "dash-1",
          status: "succeeded",
        },
        ...withSource,
      },
    );
    expect(screen.getByRole("button", { name: "Add panel" })).toBeInTheDocument();
  });

  it("step 1 navigates to /sources rather than setting a modal flag", () => {
    renderWithStore(
      <>
        <OnboardingChecklist
          createDashboardAction={noopCreateDashboardAction()}
          emphasisVariant="primary"
        />
        <LocationProbe />
      </>,
    );
    fireEvent.click(screen.getByRole("button", { name: "Go to Data Sources" }));
    expect(screen.getByTestId("location-probe")).toHaveTextContent("/sources");
  });

  it("dismiss (X) dispatches dismissOnboarding", () => {
    const { store } = renderWithStore(
      <OnboardingChecklist
        createDashboardAction={noopCreateDashboardAction()}
        emphasisVariant="primary"
      />,
      { onboarding: { active: true, dismissed: false } },
    );
    fireEvent.click(screen.getByRole("button", { name: "Dismiss getting-started checklist" }));
    expect(store.getState().onboarding).toEqual({ active: false, dismissed: true });
  });

  // task 2.16 / finding #2 — the SAME shared instance's error renders here,
  // with the same announced treatment PanelList's own empty state uses.
  it("renders the shared createDashboardAction's error with an announced role", () => {
    renderWithStore(
      <OnboardingChecklist
        createDashboardAction={noopCreateDashboardAction({ error: "Failed to create dashboard." })}
        emphasisVariant="primary"
      />,
      { dashboards: { items: [], selectedDashboardId: null, status: "succeeded" } },
    );
    expect(screen.getByRole("alert")).toHaveTextContent("Failed to create dashboard.");
  });
});
