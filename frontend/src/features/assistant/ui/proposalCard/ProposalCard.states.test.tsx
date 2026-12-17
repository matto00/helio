import { screen } from "@testing-library/react";

import {
  dashboardExtracted,
  outcomeOf,
  patchExtracted,
  patchPreview,
  renderCard,
  stubDialog,
  DASHBOARD_TOOL_USE,
  PATCH_TOOL_USE,
} from "../../test/proposalCardHarness";

// HEL-2043 D8: the card by state, for the dashboard and patch kinds.

jest.mock("../../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../../pipelines/services/outputService"),
  listAllOutputs: jest.fn().mockResolvedValue([]),
}));
jest.mock("../../../patchSets/services/patchSetService", () => ({
  ...jest.requireActual("../../../patchSets/services/patchSetService"),
  previewPatchSet: jest.fn(),
}));
jest.mock("../../../dashboards/services/dashboardService", () => ({
  ...jest.requireActual("../../../dashboards/services/dashboardService"),
  fetchDashboards: jest.fn(),
}));
jest.mock("../../services/proposalOutcomeService", () => ({
  applyProposalOutcome: jest.fn(),
  rejectProposalOutcome: jest.fn(),
}));
jest.mock("../../services/assistantConversationsService", () => ({
  ...jest.requireActual("../../services/assistantConversationsService"),
  getConversation: jest.fn(),
}));

import { previewPatchSet } from "../../../patchSets/services/patchSetService";
import { fetchDashboards } from "../../../dashboards/services/dashboardService";
import { listAllOutputs } from "../../../pipelines/services/outputService";

beforeAll(stubDialog);
beforeEach(() => {
  // Call counts are asserted ("no request"), so they start from zero for every test.
  jest.clearAllMocks();
  jest.mocked(previewPatchSet).mockResolvedValue(patchPreview);
  jest.mocked(listAllOutputs).mockResolvedValue([]);
  jest.mocked(fetchDashboards).mockResolvedValue([]);
});

describe("ProposalCard: dashboard", () => {
  it("undecided: the summary inline with Apply, Reject and Open full size", async () => {
    renderCard(dashboardExtracted);
    expect(await screen.findByDisplayValue("Sales overview")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Apply" })).toBeEnabled();
    expect(screen.getByRole("button", { name: "Reject" })).toBeEnabled();
    expect(screen.getByRole("button", { name: "Open full size" })).toBeInTheDocument();
  });

  it("applying: Applying… with aria-busy and the actions disabled", () => {
    renderCard(dashboardExtracted, {
      outcomes: [outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "applying")],
    });
    expect(screen.getByText("Applying…")).toBeInTheDocument();
    expect(screen.getByRole("group", { name: /dashboard proposal/i })).toHaveAttribute(
      "aria-busy",
      "true",
    );
    expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument();
  });

  it("applied: Applied with a link to the dashboard and the summary behind Show details", () => {
    renderCard(dashboardExtracted, {
      outcomes: [
        outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "applied", {
          links: [{ kind: "dashboard", id: "d1", name: "Sales overview" }],
        }),
      ],
    });
    expect(screen.getByText("Applied")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Sales overview" })).toHaveAttribute(
      "href",
      "/dashboards/d1",
    );
    expect(screen.getByRole("button", { name: /show details/i })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument();
    expect(screen.queryByDisplayValue("Sales overview")).not.toBeInTheDocument();
    expect(listAllOutputs).not.toHaveBeenCalled();
  });

  it("rejected: Rejected, no actions, no request", () => {
    renderCard(dashboardExtracted, {
      outcomes: [outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "rejected")],
    });
    expect(screen.getByText("Rejected")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument();
    expect(listAllOutputs).not.toHaveBeenCalled();
  });

  it("failed and retryable: the reason in an alert with Apply (retry) and Reject", async () => {
    renderCard(dashboardExtracted, {
      outcomes: [
        outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "failed", {
          retryable: true,
          reason: "A panel is bound to an Output that does not exist.",
        }),
      ],
    });
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Didn't apply: A panel is bound to an Output that does not exist.",
    );
    expect(screen.getByRole("button", { name: "Apply" })).toBeEnabled();
    expect(screen.getByRole("button", { name: "Reject" })).toBeEnabled();
  });

  it("failed and not retryable, and interrupted: the reason, no actions", () => {
    const view = renderCard(dashboardExtracted, {
      outcomes: [
        outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "failed", {
          reason: "It may have partly applied.",
        }),
      ],
    });
    expect(screen.getByText(/It may have partly applied\./)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument();
    view.unmount();
    renderCard(dashboardExtracted, {
      outcomes: [
        outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "interrupted", {
          reason: "The apply did not finish in time.",
        }),
      ],
    });
    expect(screen.getByText(/did not finish in time/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument();
  });

  it("an output list load failure says so and keeps Apply enabled", async () => {
    jest.mocked(listAllOutputs).mockRejectedValue(new Error("boom"));
    renderCard(dashboardExtracted);
    expect(
      await screen.findByText(
        "Couldn't load your Outputs, so bound Outputs are shown without names.",
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Apply" })).toBeEnabled();
  });
});

describe("ProposalCard: replaced", () => {
  it("an older proposal reads Replaced by a later proposal with no actions, whatever its state", () => {
    renderCard(dashboardExtracted, { replaced: true });
    expect(screen.getByText("Replaced by a later proposal")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument();
    expect(listAllOutputs).not.toHaveBeenCalled();
  });

  it("an older FAILED retryable proposal also has no actions, and shows its recorded text", () => {
    renderCard(dashboardExtracted, {
      replaced: true,
      outcomes: [
        outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "failed", {
          retryable: true,
          reason: "Bad binding.",
        }),
      ],
    });
    expect(screen.getByText("Replaced by a later proposal")).toBeInTheDocument();
    expect(screen.getByText(/Bad binding\./)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Reject" })).not.toBeInTheDocument();
  });

  it("an older applied proposal keeps its Applied text and links", () => {
    renderCard(dashboardExtracted, {
      replaced: true,
      outcomes: [
        outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "applied", {
          links: [{ kind: "dashboard", id: "d1", name: "Sales overview" }],
        }),
      ],
    });
    expect(screen.getByText(/Applied/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Sales overview" })).toBeInTheDocument();
  });
});

describe("ProposalCard: patch", () => {
  it("undecided: previews once and shows the edits with Apply and Reject", async () => {
    renderCard(patchExtracted);
    expect(await screen.findByText("Update panel · New title")).toBeInTheDocument();
    expect(previewPatchSet).toHaveBeenCalledTimes(1);
    expect(screen.getByRole("button", { name: "Apply" })).toBeEnabled();
    expect(screen.getByRole("button", { name: "Reject" })).toBeEnabled();
  });

  it("applied: Applied with links and notes, no preview request and no Undo toast on reload", () => {
    const { store } = renderCard(patchExtracted, {
      outcomes: [
        outcomeOf(PATCH_TOOL_USE, "patch", "applied", {
          applicationId: "app-1",
          links: [{ kind: "dashboard", id: "d9", name: "Revenue" }],
          notes: ["Deleted pipeline Old feed"],
        }),
      ],
    });
    expect(screen.getByText("Applied")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Revenue" })).toHaveAttribute("href", "/dashboards/d9");
    expect(screen.getByText("Deleted pipeline Old feed")).toBeInTheDocument();
    expect(previewPatchSet).not.toHaveBeenCalled();
    expect(store.getState().toasts.items).toHaveLength(0);
  });

  it("links by kind: pipeline and data source routes", () => {
    renderCard(patchExtracted, {
      outcomes: [
        outcomeOf(PATCH_TOOL_USE, "patch", "applied", {
          links: [
            { kind: "pipeline", id: "p1", name: "Orders" },
            { kind: "dataSource", id: "s1", name: "Feed" },
          ],
        }),
      ],
    });
    expect(screen.getByRole("link", { name: "Orders" })).toHaveAttribute("href", "/pipelines/p1");
    expect(screen.getByRole("link", { name: "Feed" })).toHaveAttribute("href", "/sources/s1");
  });
});
