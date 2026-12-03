import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import {
  chooseStepAction,
  findStepRow,
  openStepSheet,
  stepRow,
  stepRows,
  stepSheet,
  stubDialogMethods,
} from "./pipelineMobileTestKit";
import {
  runPipeline,
  fetchRunHistory,
  getPipelineById,
  getPipelineSteps,
  updatePipeline,
  updatePipelineStep,
  createPipelineStep,
  deletePipelineStep,
  analyzePipeline,
  getPipelineSchedule,
  getPipelineStepCatalog,
} from "../services/pipelineService";
import {
  axiosError,
  stepCatalogFixture,
  emptyAnalyzeResponse,
  defaultPipeline,
  renderDetailPage,
  renderDetailPageSettled,
} from "../test/PipelineDetailPageFixtures";

jest.mock("../services/pipelineService", () =>
  require("../test/PipelineDetailPageMockFactories").pipelineServiceMock(),
);

const runPipelineMock = jest.mocked(runPipeline);
const fetchRunHistoryMock = jest.mocked(fetchRunHistory);
const getPipelineByIdMock = jest.mocked(getPipelineById);
const getPipelineStepsMock = jest.mocked(getPipelineSteps);
const updatePipelineMock = jest.mocked(updatePipeline);
const updatePipelineStepMock = jest.mocked(updatePipelineStep);
const createPipelineStepMock = jest.mocked(createPipelineStep);
const deletePipelineStepMock = jest.mocked(deletePipelineStep);
const analyzePipelineMock = jest.mocked(analyzePipeline);
const getPipelineScheduleMock = jest.mocked(getPipelineSchedule);
const getPipelineStepCatalogMock = jest.mocked(getPipelineStepCatalog);

// Default across the whole file: no schedule set (404), mirroring the common
// case — individual tests override with mockResolvedValueOnce/mockRejectedValueOnce.
getPipelineScheduleMock.mockRejectedValue(axiosError(404));
getPipelineStepCatalogMock.mockResolvedValue(stepCatalogFixture);

// The page tests assert the phone layout (HEL-1582: header, Steps / Preview / Runs tabs, step list and sheet, floating
// run pills) and layout-independent page logic reached through its DOM; jsdom has no `matchMedia`, so stub the phone
// shell. The desktop step spine has its own tests (`PipelineDetailPage.spine*.test.tsx`).
let restorePhoneShell: () => void = () => {};
beforeEach(() => {
  restorePhoneShell = installPhoneShell();
});
afterEach(() => {
  restorePhoneShell();
});

describe("PipelineDetailPage", () => {
  beforeAll(() => {
    // jsdom doesn't implement HTMLDialogElement.showModal — stub it for the run-history modal and the step sheet.
    stubDialogMethods();
  });

  beforeEach(() => {
    runPipelineMock.mockResolvedValue({
      rowCount: 0,
      rows: [],
      stepRowCounts: {},
      sourceRowCount: 0,
    });
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(defaultPipeline);
    getPipelineStepsMock.mockResolvedValue([]);
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
    deletePipelineStepMock.mockResolvedValue(undefined);
    updatePipelineMock.mockResolvedValue(defaultPipeline);
    updatePipelineStepMock.mockResolvedValue({
      id: "step-1",
      pipelineId: "pipe-1",
      position: 0,
      type: "select",
      config: { fields: [] },
      createdAt: "",
      updatedAt: "",
    });
    createPipelineStepMock.mockResolvedValue({
      id: "step-uuid-new",
      pipelineId: "pipe-1",
      position: 0,
      type: "select",
      config: { fields: [] },
      createdAt: "",
      updatedAt: "",
    });
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  // HEL-1109 (design.md D3, pipeline-ai-step-authoring spec) — an AI step's
  // create is deferred until its config first becomes complete.
  describe("deferred create for AI step kinds (HEL-1109)", () => {
    // The draft opens in the step sheet as soon as it is added.
    function chooseSelectOption(comboboxName: RegExp, optionLabel: string) {
      fireEvent.click(within(stepSheet()).getByRole("combobox", { name: comboboxName }));
      fireEvent.click(screen.getByRole("option", { name: optionLabel }));
    }

    // HEL-1109 (design.md Risks) — the draft's field picker falls back to the
    // pipeline's own source schema (no upstream step exists yet for this
    // first-ever step), so a real inputField selection is reachable here.
    const analyzeWithSourceField = {
      ...emptyAnalyzeResponse,
      sourceSchemas: [{ rootId: "root-1", sourceSchema: [{ name: "notes", type: "string" }] }],
    };

    it("completing a draft's config fires exactly one create request", async () => {
      analyzePipelineMock.mockResolvedValue(analyzeWithSourceField);
      createPipelineStepMock.mockResolvedValueOnce({
        id: "ai-1",
        pipelineId: "pipe-1",
        position: 0,
        type: "generatetext",
        config: { inputField: "notes", instruction: "Summarize", outputField: "summary" },
        createdAt: "",
        updatedAt: "",
      });
      await renderDetailPageSettled();
      await waitFor(() => expect(analyzePipelineMock).toHaveBeenCalledTimes(1));

      fireEvent.click(screen.getByRole("button", { name: "+ Add step" }));
      fireEvent.click(await screen.findByRole("option", { name: /Generate text/i }));

      expect(createPipelineStepMock).not.toHaveBeenCalled();
      chooseSelectOption(/input field to generate from/i, "notes");
      fireEvent.change(
        within(stepSheet()).getByRole("textbox", { name: /instruction for the model/i }),
        { target: { value: "Summarize" } },
      );
      fireEvent.change(within(stepSheet()).getByRole("textbox", { name: /destination field/i }), {
        target: { value: "summary" },
      });

      await waitFor(() => expect(createPipelineStepMock).toHaveBeenCalledTimes(1));
      expect(createPipelineStepMock).toHaveBeenCalledWith(
        "pipe-1",
        "generatetext",
        { inputField: "notes", instruction: "Summarize", outputField: "summary" },
        undefined,
        undefined,
        undefined,
        "root-1",
      );

      // A further edit after the create resolved goes into the client-only draft (HEL-1631), not a PATCH and not a re-create.
      // (HEL-1321: the editor keeps its stable render key across the id swap, so the sheet stays open.)
      await waitFor(() =>
        expect(within(stepSheet()).queryByText(/draft.*not yet saved/i)).not.toBeInTheDocument(),
      );
      fireEvent.change(
        within(stepSheet()).getByRole("textbox", { name: /instruction for the model/i }),
        { target: { value: "Summarize briefly" } },
      );
      await waitFor(() =>
        expect(document.querySelector('[data-slot="draft-status"]')).toHaveTextContent(
          "Draft · unsaved changes",
        ),
      );
      expect(updatePipelineStepMock).not.toHaveBeenCalled();
      expect(createPipelineStepMock).toHaveBeenCalledTimes(1);
    });

    it("draft create failure is shown inline and the step remains a draft", async () => {
      analyzePipelineMock.mockResolvedValue(analyzeWithSourceField);
      createPipelineStepMock.mockRejectedValueOnce(
        new Error("Request failed with status code 422"),
      );
      await renderDetailPageSettled();
      await waitFor(() => expect(analyzePipelineMock).toHaveBeenCalledTimes(1));

      fireEvent.click(screen.getByRole("button", { name: "+ Add step" }));
      fireEvent.click(await screen.findByRole("option", { name: /Generate text/i }));

      chooseSelectOption(/input field to generate from/i, "notes");
      fireEvent.change(
        within(stepSheet()).getByRole("textbox", { name: /instruction for the model/i }),
        { target: { value: "Summarize" } },
      );
      fireEvent.change(within(stepSheet()).getByRole("textbox", { name: /destination field/i }), {
        target: { value: "summary" },
      });

      await waitFor(() => expect(createPipelineStepMock).toHaveBeenCalledTimes(1));
      expect(await within(stepSheet()).findByText(/failed to save this step/i)).toBeInTheDocument();
      expect(within(stepSheet()).getByText(/draft.*not yet saved/i)).toBeInTheDocument();
    });

    // evaluation-1.md CR2(c) — the "nearest earlier step" backward-walk path
    // (trunk drafts, no `parentStepId`), previously untested: only the
    // first-ever-step root-schema fallback was exercised before this cycle.
    it("a trunk draft added after a persisted step offers THAT step's own output schema, not the root's source schema", async () => {
      getPipelineStepsMock.mockResolvedValue([
        {
          id: "rename-1",
          pipelineId: "pipe-1",
          position: 0,
          type: "rename",
          config: { renames: { raw_notes: "clean_notes" } },
          createdAt: "",
          updatedAt: "",
        },
      ]);
      analyzePipelineMock.mockResolvedValue({
        ...emptyAnalyzeResponse,
        // The root's OWN source schema deliberately has NO field named
        // "clean_notes" -- if the draft's picker offered a root-schema
        // fallback instead of the preceding step's real output, this
        // field would not appear as an option at all.
        sourceSchemas: [
          { rootId: "root-1", sourceSchema: [{ name: "raw_notes", type: "string" }] },
        ],
        steps: [
          {
            id: "rename-1",
            position: 0,
            type: "rename",
            config: { renames: { raw_notes: "clean_notes" } },
            inputSchema: [{ name: "raw_notes", type: "string" }],
            outputSchema: [{ name: "clean_notes", type: "string" }],
          },
        ],
      });
      renderDetailPage();
      await findStepRow(/Rename column/i);
      await waitFor(() => expect(analyzePipelineMock).toHaveBeenCalled());

      fireEvent.click(screen.getByRole("button", { name: "+ Add transformation step" }));
      fireEvent.click(await screen.findByRole("option", { name: /Generate text/i }));

      fireEvent.click(
        within(stepSheet()).getByRole("combobox", { name: /input field to generate from/i }),
      );
      expect(screen.getByRole("option", { name: "clean_notes" })).toBeInTheDocument();
      expect(screen.queryByRole("option", { name: "raw_notes" })).not.toBeInTheDocument();
    });

    // HEL-1414 evaluation-1 CR1 -- the page's analyze result reaches each step's card through the
    // real `usePipelineDetailPage` grouping (a hook that dropped every warning must fail here).
    it("renders each step's analyze warnings on its own step, in server order, none on other steps", async () => {
      getPipelineStepsMock.mockResolvedValue([
        {
          id: "rename-1",
          pipelineId: "pipe-1",
          position: 0,
          type: "rename",
          config: { renames: {} },
          createdAt: "",
          updatedAt: "",
        },
        {
          id: "limit-1",
          pipelineId: "pipe-1",
          position: 1,
          type: "limit",
          config: { count: 5 },
          createdAt: "",
          updatedAt: "",
        },
      ]);
      analyzePipelineMock.mockResolvedValue({
        ...emptyAnalyzeResponse,
        warnings: [
          {
            stepId: "rename-1",
            code: "field-not-in-input-schema",
            message: "first rename warning",
          },
          { stepId: "rename-1", code: "join-column-renamed", message: "second rename warning" },
        ],
      });
      renderDetailPage();
      // The row's accessible name says its warnings (the markers sit inside the button): only the rename row has them.
      const renameRow = await screen.findByRole("button", {
        name: /^Step 1: Rename column.*2 schema warnings$/,
      });
      expect(stepRow(/Limit rows/i)).not.toHaveAccessibleName(/schema warning/);
      expect(
        stepRows().filter((row) => /schema warning/.test(row.getAttribute("aria-label") ?? "")),
      ).toHaveLength(1);
      fireEvent.click(renameRow);
      const region = await within(stepSheet()).findByRole("region", {
        name: /Check before running/,
      });
      const items = within(region).getAllByRole("listitem");
      expect(items.map((li) => li.textContent)).toEqual([
        "first rename warning",
        "second rename warning",
      ]);
    });

    // evaluation-1.md CR2(a)/(c) — a LANE draft resolves its field picker from
    // its OWN anchor (`pendingDraftMetaRef`'s recorded `parentStepId`), never
    // a flat array-position walk. This live end-to-end test is NOT
    // discriminating on its own (`handleAddLaneStep`'s own insertion always
    // keeps a fresh draft array-adjacent to its true anchor, so the two
    // resolution strategies necessarily agree for any state a real "+lane"
    // click can produce) -- the genuinely discriminating coverage is the
    // pure `resolveDraftFallbackSchema` unit tests in `stepNarrowing.test.ts`
    // (skeptic-final-1.md), which control array order and `meta.parentStepId`
    // independently. This test's job is proving the wiring reaches the real
    // app: the anchor-based contract fires end-to-end, not just in a unit.
    it("a lane draft resolves its field picker from its own anchor step, not an unrelated trunk step", async () => {
      getPipelineStepsMock.mockResolvedValue([
        {
          id: "rename-1",
          pipelineId: "pipe-1",
          position: 0,
          type: "rename",
          config: { renames: {} },
          createdAt: "",
          updatedAt: "",
        },
        {
          id: "filter-1",
          pipelineId: "pipe-1",
          position: 1,
          type: "filter",
          config: { combinator: "AND", conditions: [] },
          createdAt: "",
          updatedAt: "",
        },
      ]);
      analyzePipelineMock.mockResolvedValue({
        ...emptyAnalyzeResponse,
        sourceSchemas: [{ rootId: "root-1", sourceSchema: [] }],
        steps: [
          {
            id: "rename-1",
            position: 0,
            type: "rename",
            config: { renames: {} },
            inputSchema: [],
            outputSchema: [{ name: "anchor_field", type: "string" }],
          },
          {
            id: "filter-1",
            position: 1,
            type: "filter",
            config: { combinator: "AND", conditions: [] },
            inputSchema: [{ name: "anchor_field", type: "string" }],
            outputSchema: [{ name: "unrelated_trunk_field", type: "string" }],
          },
        ],
      });
      renderDetailPage();
      await findStepRow(/Rename column/i);
      await waitFor(() => expect(analyzePipelineMock).toHaveBeenCalled());

      openStepSheet(/Rename column/i);
      chooseStepAction("Branch from here");
      fireEvent.click(await screen.findByRole("option", { name: /Generate text/i }));

      fireEvent.click(
        within(stepSheet()).getByRole("combobox", { name: /input field to generate from/i }),
      );
      expect(screen.getByRole("option", { name: "anchor_field" })).toBeInTheDocument();
      expect(
        screen.queryByRole("option", { name: "unrelated_trunk_field" }),
      ).not.toBeInTheDocument();
    });
  });
});
