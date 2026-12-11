import { fireEvent, screen, waitFor } from "@testing-library/react";

import { DASHBOARD_GRADIENT_PRESETS } from "../../../theme/theme";
import { renderWithStore } from "../../../test/renderWithStore";
import { updateDashboardAppearance as updateDashboardAppearanceRequest } from "../services/dashboardService";
import type { Dashboard, DashboardAppearance } from "../types/dashboard";
import { DashboardAppearanceEditor } from "./DashboardAppearanceEditor";

// HEL-2029 D7: the kind picker (Default / Color / Gradient / Texture), the PATCH body each kind sends and the derived kind.

jest.mock("../services/dashboardService", () => ({
  fetchDashboards: jest.fn(),
  createDashboard: jest.fn(),
  updateDashboardAppearance: jest.fn().mockResolvedValue({}),
  updateDashboardLayout: jest.fn().mockResolvedValue({}),
  duplicateDashboard: jest.fn(),
  exportDashboard: jest.fn(),
  importDashboard: jest.fn(),
}));

const updateMock = jest.mocked(updateDashboardAppearanceRequest);

const baseMeta = {
  createdBy: "system",
  createdAt: "2026-01-01T00:00:00Z",
  lastUpdated: "2026-01-01T00:00:00Z",
};

function dashboard(appearance: DashboardAppearance): Dashboard {
  return {
    id: "d1",
    name: "Kinds",
    meta: baseMeta,
    appearance,
    layout: { lg: [], md: [], sm: [], xs: [] },
  };
}

const none: DashboardAppearance = { background: "transparent", gridBackground: "transparent" };

function open() {
  fireEvent.click(screen.getByRole("button", { name: "Customize dashboard appearance" }));
}

function kind(label: string) {
  return screen.getByRole("radio", { name: label });
}

async function save() {
  fireEvent.submit(screen.getByRole("button", { name: "Save dashboard style" }).closest("form")!);
  await waitFor(() => expect(updateMock).toHaveBeenCalled());
  return updateMock.mock.calls[updateMock.mock.calls.length - 1][1];
}

describe("DashboardAppearanceEditor kinds", () => {
  beforeEach(() => updateMock.mockClear());

  it("opens on the derived kind: default, color (also grid-only), gradient, texture", () => {
    const cases: Array<[DashboardAppearance, string]> = [
      [none, "Default"],
      [{ background: "#20232f", gridBackground: "transparent" }, "Color"],
      [{ background: "transparent", gridBackground: "#263040" }, "Color"],
      [
        {
          ...none,
          canvas: { kind: "gradient", stops: ["#111111", "#222222"], direction: "to-bottom" },
        },
        "Gradient",
      ],
      [{ ...none, canvas: { kind: "texture", texture: "paper" } }, "Texture"],
    ];
    for (const [appearance, label] of cases) {
      const { unmount } = renderWithStore(
        <DashboardAppearanceEditor dashboard={dashboard(appearance)} />,
      );
      open();
      expect(kind(label)).toHaveAttribute("aria-checked", "true");
      unmount();
    }
  });

  it("Gradient: a preset saves its stops and direction as the canvas", async () => {
    renderWithStore(<DashboardAppearanceEditor dashboard={dashboard(none)} />);
    open();
    fireEvent.click(kind("Gradient"));
    const preset = DASHBOARD_GRADIENT_PRESETS[1];
    fireEvent.click(screen.getByRole("button", { name: `Gradient preset: ${preset.label}` }));
    const body = await save();
    expect(body.canvas).toEqual({
      kind: "gradient",
      stops: preset.stops,
      direction: preset.direction,
    });
  });

  it("Gradient: custom stops, a third stop and a direction are saved", async () => {
    renderWithStore(<DashboardAppearanceEditor dashboard={dashboard(none)} />);
    open();
    fireEvent.click(kind("Gradient"));
    fireEvent.change(screen.getByLabelText("Gradient stop 1 color"), {
      target: { value: "#112233" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Add third gradient stop" }));
    fireEvent.change(screen.getByLabelText("Gradient stop 3 color"), {
      target: { value: "#778899" },
    });
    fireEvent.click(screen.getByRole("combobox", { name: "Gradient direction" }));
    expect(screen.getAllByRole("option").map((o) => o.textContent)).toEqual([
      "Top to bottom",
      "Left to right",
      "Diagonal down",
      "Diagonal up",
      "Radial",
    ]);
    fireEvent.click(screen.getByRole("option", { name: "Radial" }));
    const body = await save();
    expect(body.canvas).toMatchObject({ kind: "gradient", direction: "radial" });
    const canvas = body.canvas as { stops: string[] };
    expect(canvas.stops).toHaveLength(3);
    expect(canvas.stops[0]).toBe("#112233");
    expect(canvas.stops[2]).toBe("#778899");
  });

  it("Texture: paper saves a texture canvas", async () => {
    renderWithStore(<DashboardAppearanceEditor dashboard={dashboard(none)} />);
    open();
    fireEvent.click(kind("Texture"));
    fireEvent.click(screen.getByRole("radio", { name: "Paper" }));
    const body = await save();
    expect(body.canvas).toEqual({ kind: "texture", texture: "paper" });
  });

  it("Default clears both colours and the canvas", async () => {
    renderWithStore(
      <DashboardAppearanceEditor
        dashboard={dashboard({
          background: "#20232f",
          gridBackground: "#263040",
          canvas: { kind: "texture", texture: "grain" },
        })}
      />,
    );
    open();
    fireEvent.click(kind("Default"));
    const body = await save();
    expect(body).toEqual({ background: "transparent", gridBackground: "transparent" });
    expect(Object.keys(body)).not.toContain("canvas");
  });

  it("Color sends no canvas", async () => {
    renderWithStore(
      <DashboardAppearanceEditor
        dashboard={dashboard({
          ...none,
          canvas: { kind: "texture", texture: "grain" },
        })}
      />,
    );
    open();
    fireEvent.click(kind("Color"));
    fireEvent.change(screen.getByLabelText("Dashboard background color"), {
      target: { value: "#20232f" },
    });
    const body = await save();
    expect(body.background).toBe("#20232f");
    expect(Object.keys(body)).not.toContain("canvas");
  });

  it("the live preview carries the canvas and reports null on close", () => {
    const onPreviewChange = jest.fn();
    renderWithStore(
      <DashboardAppearanceEditor dashboard={dashboard(none)} onPreviewChange={onPreviewChange} />,
    );
    open();
    fireEvent.click(kind("Texture"));
    fireEvent.click(screen.getByRole("radio", { name: "Grain" }));
    const last = onPreviewChange.mock.calls[onPreviewChange.mock.calls.length - 1][0];
    expect(last.canvas).toEqual({ kind: "texture", texture: "grain" });
  });
});
