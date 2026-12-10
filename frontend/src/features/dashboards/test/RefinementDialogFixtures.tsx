import { useState } from "react";
import { fireEvent, render, screen } from "@testing-library/react";
import { MemoryRouter, Route, Routes, useLocation } from "react-router-dom";

import { httpClient } from "../../../services/httpClient";
import { RefinementDialog } from "../ui/RefinementDialog";
import type { PatchSet } from "../../patchSets/types/patchSet";

// Shared setup of the RefinementDialog suites. Each suite declares its own
// `jest.mock("../../../services/httpClient", ...)` (hoisted per test file) before importing this module.

export const mockedHttpClient = jest.mocked(httpClient);

export const STORAGE_KEY_FOR = (dashboardId: string) =>
  `helio.refinement.conversationId.${dashboardId}`;

export const PATCH_SET: PatchSet = {
  summary: "Change chart type",
  edits: [{ target: { kind: "panel", id: "panel-1" }, op: "update", patch: { title: "x" } }],
};

export function apiError(status: number, data: Record<string, unknown>) {
  return Object.assign(new Error(`Request failed with status code ${status}`), {
    isAxiosError: true,
    response: { status, data },
  });
}

/** Renders the exact `location.state.patchSet` handed off, so tests can assert the byte-identical
 *  shape `PatchSetReviewPage` reads. */
function ReviewRouteProbe() {
  const state = useLocation().state as { patchSet?: PatchSet } | null;
  return (
    <div data-testid="review-route">
      <span>{state?.patchSet ? JSON.stringify(state.patchSet) : "none"}</span>
    </div>
  );
}

/** Resets the mocks and storage, and gives jsdom a working native dialog. Call from `beforeEach`. */
export function resetDialogEnvironment() {
  jest.resetAllMocks();
  window.sessionStorage.clear();
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
}

interface HostProps {
  onClose?: () => void;
  dashboardId?: string;
  startOpen?: boolean;
  restoreFocusSelector?: string;
}

function Host({
  onClose = jest.fn(),
  dashboardId = "dash-1",
  startOpen = true,
  restoreFocusSelector,
}: HostProps) {
  const [open, setOpen] = useState(startOpen);
  const [id, setId] = useState(dashboardId);
  return (
    <>
      <button type="button" onClick={() => setOpen(true)}>
        Opener
      </button>
      <button type="button" aria-label="Dashboard actions">
        Kebab
      </button>
      <button type="button" onClick={() => setId("dash-2")}>
        Switch dashboard
      </button>
      <RefinementDialog
        open={open}
        onClose={() => {
          setOpen(false);
          onClose();
        }}
        dashboardId={id}
        restoreFocusSelector={restoreFocusSelector}
      />
    </>
  );
}

export function renderDialog(props: HostProps = {}) {
  return render(
    <MemoryRouter initialEntries={["/"]}>
      <Routes>
        <Route path="/" element={<Host {...props} />} />
        <Route path="/patch-sets/review" element={<ReviewRouteProbe />} />
      </Routes>
    </MemoryRouter>,
  );
}

export const field = () => screen.getByLabelText("Describe a change") as HTMLTextAreaElement;

export function type(message: string) {
  fireEvent.change(field(), { target: { value: message } });
}

export async function submitAndReceive(message: string, conversationId = "conv-1") {
  mockedHttpClient.post.mockResolvedValueOnce({
    data: { patchSet: PATCH_SET, conversationId },
  });
  type(message);
  fireEvent.click(screen.getByRole("button", { name: "Propose changes" }));
  await screen.findByRole("button", { name: "Review & apply" });
}
