import { fireEvent, screen } from "@testing-library/react";
import { httpClient } from "../../../services/httpClient";
import * as publicDashboardService from "../services/publicDashboardService";
import * as panelService from "../../panels/services/panelService";
import { makeFormPanel } from "../../../test/panelFixtures";
import { publicPanelsResult } from "../../../test/publicPanelsResult";
import {
  mockWidthListeners,
  item,
  renderViewer,
} from "../test/PublicDashboardViewerPageLayoutFixtures";

let mockContainerWidth = 1408;
// The REAL `useContainerWidth` contract (react-grid-layout 2.2.4): it starts at `initialWidth` 1280 and measures in a
// passive effect after the first commit; with `measureBeforeMount: true`, `mounted` stays false until that measurement.
jest.mock("react-grid-layout", () => {
  const React = require("react") as typeof import("react");
  return {
    ...jest.requireActual("react-grid-layout"),
    useContainerWidth: (options?: { measureBeforeMount?: boolean }) => {
      const [state, setState] = React.useState({
        width: 1280,
        mounted: !options?.measureBeforeMount,
      });
      React.useEffect(() => {
        setState({ width: mockContainerWidth, mounted: true });
        const listener = (width: number) => setState({ width, mounted: true });
        mockWidthListeners.add(listener);
        return () => {
          mockWidthListeners.delete(listener);
        };
      }, []);
      return { ...state, containerRef: { current: null }, measureWidth: () => undefined };
    },
  };
});

jest.mock("../services/publicDashboardService", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").publicDashboardServiceMock(),
);

// A form panel must never reach the signed-in FormRenderer (submit path + authenticated schema route).
jest.mock("../../panels/ui/renderers/FormRenderer", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").FormRendererMock(),
);

jest.mock("../../panels/services/panelService", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").panelServiceMock(),
);

const fetchPanelsMock = jest.mocked(publicDashboardService.fetchPublicDashboardPanels);
const fetchRowsMock = jest.mocked(publicDashboardService.fetchPublicPanelRows);
const fetchMetaMock = jest.mocked(publicDashboardService.fetchPublicOutputMeta);
const fetchFormSchemaMock = jest.mocked(publicDashboardService.fetchPublicFormSchema);
const submitFormPanelMock = jest.mocked(panelService.submitFormPanel);

beforeEach(() => {
  mockContainerWidth = 1408;
  fetchPanelsMock.mockReset();
  fetchRowsMock.mockReset().mockResolvedValue({
    items: [{ region: "east" }],
    total: 1,
    offset: 0,
    limit: 200,
  });
  fetchMetaMock.mockReset().mockResolvedValue({
    kind: "table",
    config: {},
    schema: [{ name: "region", type: "string" }],
    ownerId: null,
  });
  fetchFormSchemaMock.mockReset();
  submitFormPanelMock.mockReset();
});

describe("PublicDashboardViewerPage form preview (HEL-1587)", () => {
  const formPanel = makeFormPanel({
    id: "frm",
    title: "Intake",
    config: {
      dataSourceId: "ds-1",
      fields: [
        { sourceField: "qty", control: "number", label: "Quantity" },
        { sourceField: "note", control: "text", label: "Note", initialValue: "hello" },
        { sourceField: "hits", control: "counter", label: "Hits" },
        { sourceField: "kind", control: "select", label: "Kind", options: ["a", "b"] },
        { sourceField: "ok", control: "checkbox", label: "Okay" },
      ],
      submit: { writeMode: "append", label: "Send it" },
    },
  });
  const schema = {
    fields: [
      { name: "qty", type: "integer" as const, required: true },
      { name: "note", type: "string" as const, required: false },
      { name: "hits", type: "integer" as const, required: true },
      { name: "kind", type: "string" as const, required: false },
      { name: "ok", type: "boolean" as const, required: false },
    ],
  };

  it("shows the labels with every control disabled, no submit control, and sends no submit request", async () => {
    const post = jest.spyOn(httpClient, "post");
    fetchFormSchemaMock.mockResolvedValue(schema);
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([formPanel], { lg: [], md: [item("frm", 0, 0, 5, 6)], sm: [], xs: [] }),
    );
    const { container } = renderViewer("anyone");
    expect(await screen.findByText("Quantity")).toBeInTheDocument();
    expect(screen.getByText("Hits")).toBeInTheDocument();
    expect(screen.getByText("Read-only preview")).toBeInTheDocument();
    expect(container.querySelector("form")).toBeNull();
    expect(container.querySelector("button[type='submit']")).toBeNull();
    expect(screen.queryByRole("button", { name: "Send it" })).toBeNull();

    const qty = screen.getByLabelText("Quantity") as HTMLInputElement;
    expect(qty).toBeDisabled();
    expect(screen.getByLabelText("Note")).toBeDisabled();
    expect((screen.getByLabelText("Note") as HTMLInputElement).value).toBe("hello");
    expect(screen.getByRole("spinbutton", { name: "Hits" })).toHaveAttribute(
      "aria-disabled",
      "true",
    );
    expect(screen.getByRole("button", { name: /Increase Hits/ })).toBeDisabled();
    expect(screen.getByRole("button", { name: /Decrease Hits/ })).toBeDisabled();
    expect(
      container.querySelector("button[aria-label='Kind'], [aria-label='Kind']"),
    ).toBeDisabled();
    expect(container.querySelector("input[type='checkbox']")).toBeDisabled();

    // Try every control.
    fireEvent.change(qty, { target: { value: "5" } });
    fireEvent.click(screen.getByRole("button", { name: /Increase Hits/ }));
    fireEvent.keyDown(screen.getByRole("spinbutton", { name: "Hits" }), { key: "ArrowUp" });
    fireEvent.keyDown(screen.getByLabelText("Note"), { key: "Enter" });
    expect(submitFormPanelMock).not.toHaveBeenCalled();
    expect(post).not.toHaveBeenCalled();
    expect(screen.getByRole("spinbutton", { name: "Hits" })).toHaveAttribute("aria-valuenow", "0");
    post.mockRestore();
  });

  it("shows a quiet unavailable state when the declarations cannot be read", async () => {
    fetchFormSchemaMock.mockRejectedValue(new Error("nope"));
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([formPanel], { lg: [], md: [item("frm", 0, 0, 5, 6)], sm: [], xs: [] }),
    );
    renderViewer();
    expect(await screen.findByText("Form preview unavailable")).toBeInTheDocument();
  });
});
