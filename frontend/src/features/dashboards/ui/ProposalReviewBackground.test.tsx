import { render, screen, fireEvent } from "@testing-library/react";

import { ProposalReview } from "./ProposalReview";
import type { DashboardProposal } from "../types/proposal";

beforeAll(() => {
  // jsdom does not implement <dialog> showModal/close natively; stub them.
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.open = true;
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.open = false;
  });
});

const appearance = {
  background: "#20232f",
  gridBackground: "#263040",
  canvas: {
    kind: "image" as const,
    uploadId: "3f2b8c1e-5a47-4d1e-9c0a-7b6e2d1f4a90",
    fit: "contain" as const,
  },
};

function proposal(withAppearance: boolean): DashboardProposal {
  return {
    dashboardName: "Regional Sales",
    panels: [{ title: "Notes", type: "text" }],
    ...(withAppearance ? { appearance } : {}),
  };
}

function renderReview(p: DashboardProposal) {
  const onAccept = jest.fn();
  render(
    <ProposalReview
      proposal={p}
      outputsById={{}}
      applying={false}
      onAccept={onAccept}
      onReject={jest.fn()}
    />,
  );
  return onAccept;
}

describe("ProposalReview keeps a proposal's background (HEL-2084)", () => {
  it("accept forwards the appearance byte-equal, even after the name is edited", () => {
    const onAccept = renderReview(proposal(true));
    fireEvent.change(screen.getByLabelText("Dashboard name"), { target: { value: "Renamed" } });
    fireEvent.click(screen.getByRole("button", { name: /accept & create/i }));
    const sent = onAccept.mock.calls[0]?.[0] as DashboardProposal;
    expect(sent.dashboardName).toBe("Renamed");
    expect(sent.appearance).toEqual(appearance);
    expect(JSON.stringify(sent.appearance)).toBe(JSON.stringify(appearance));
  });

  it("sends no appearance key when the proposal has none", () => {
    const onAccept = renderReview(proposal(false));
    fireEvent.click(screen.getByRole("button", { name: /accept & create/i }));
    expect("appearance" in (onAccept.mock.calls[0]?.[0] as object)).toBe(false);
  });

  it("says plainly that the proposal includes a custom background, only when it does", () => {
    renderReview(proposal(true));
    expect(screen.getByText("Includes a custom background")).toBeInTheDocument();
  });

  it("shows no background line when the proposal has no appearance", () => {
    renderReview(proposal(false));
    expect(screen.queryByText("Includes a custom background")).not.toBeInTheDocument();
  });
});
