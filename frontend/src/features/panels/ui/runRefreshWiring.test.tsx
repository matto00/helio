import { act } from "@testing-library/react";

import { defaultDashboardLayout } from "../../dashboards/state/dashboardLayout";
import * as outputService from "../../pipelines/services/outputService";
import { PANELS, wireOutputService } from "../../../test/remountFixtures";
import { renderWithStore } from "../../../test/renderWithStore";
import { MobilePanelStack } from "./grid/MobilePanelStack";
import { StoryMemberBody } from "./grid/story/StoryMemberBody";
import { PanelCard } from "./PanelCard";

// HEL-2276 D9: each card shell hands its queued refresh to the body, so a run that ends while the card is still reading
// is not dropped. The real shells and body; only the two refresh functions and the run subscription are watched.

const mockRefresh = jest.fn();
const mockQueueRefresh = jest.fn();
const mockRunCallbacks: (() => void)[] = [];

jest.mock("../hooks/usePanelData", () => {
  const actual = jest.requireActual("../hooks/usePanelData");
  return {
    ...actual,
    usePanelData: (...args: unknown[]) => ({
      ...actual.usePanelData(...args),
      refresh: mockRefresh,
      queueRefresh: mockQueueRefresh,
    }),
  };
});
jest.mock("../hooks/usePanelRunRefresh", () => ({
  usePanelRunRefresh: (_: unknown, onRun: () => void) => {
    mockRunCallbacks.push(onRun);
  },
}));
jest.mock("../hooks/usePanelPolling", () => ({ usePanelPolling: jest.fn() }));
jest.mock("../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../pipelines/services/outputService"),
  getOutputRows: jest.fn(),
  getOutputById: jest.fn(),
  getAssertionStatus: jest.fn(),
}));

const panel = PANELS[0];
const noop = () => undefined;

const SHELLS: [string, () => React.ReactElement][] = [
  [
    "the desktop card",
    () => (
      <PanelCard
        panel={panel}
        theme="light"
        isDragging={false}
        dashboardId="d1"
        isEditingTitle={false}
        editingTitle=""
        editingTitleError={null}
        isConfirmingDelete={false}
        onMouseDown={noop}
        onCardClick={noop}
        onStartEdit={noop}
        onTitleChange={noop}
        onTitleKeyDown={noop}
        onTitleBlur={noop}
        onRequestDelete={noop}
        onCancelDelete={noop}
        onDetail={noop}
      />
    ),
  ],
  [
    "the phone stack",
    () => (
      <MobilePanelStack panels={[panel]} layout={defaultDashboardLayout} containerWidth={375} />
    ),
  ],
  ["a story member", () => <StoryMemberBody panel={panel} name="Table" fullSlot={undefined} />],
];

beforeEach(() => {
  mockRefresh.mockReset();
  mockQueueRefresh.mockReset();
  mockRunCallbacks.length = 0;
  wireOutputService(jest.mocked(outputService));
});

it.each(SHELLS)("%s queues the refresh a finished run asks for", async (_, element) => {
  await act(async () => {
    renderWithStore(element(), {
      dashboards: { items: [{ id: "d1", name: "Board" }], selectedDashboardId: "d1" },
    } as never);
  });
  await act(async () => mockRunCallbacks[mockRunCallbacks.length - 1]());
  expect(mockQueueRefresh).toHaveBeenCalledTimes(1);
  expect(mockRefresh).not.toHaveBeenCalled();
});
