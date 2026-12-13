import { act, render, screen } from "@testing-library/react";
import { memo, useState } from "react";

import { PanelAskProvider, useOpenPanelAsk } from "./PanelAskContext";
import { usePanelAskState } from "./usePanelAskState";

// HEL-2031: the shell re-renders on every panel-slice update, so the opener it provides must keep its identity or every
// panel card header and detail modal (all `useOpenPanelAsk` consumers) re-renders through context, past `PanelCard`'s memo.
const consumerRenders = jest.fn();

const Consumer = memo(function Consumer() {
  const open = useOpenPanelAsk();
  consumerRenders();
  return (
    <button type="button" onClick={() => open?.({ dashboardId: "d1", panelId: "p1" })}>
      open
    </button>
  );
});

function Shell() {
  const { ask, openPanelAsk, closeAsk } = usePanelAskState();
  const [unrelated, setUnrelated] = useState(0);
  return (
    <PanelAskProvider openPanelAsk={openPanelAsk}>
      <button type="button" onClick={() => setUnrelated((n) => n + 1)}>
        bump
      </button>
      <button type="button" onClick={closeAsk}>
        close
      </button>
      <output>{`${unrelated}:${ask.open}:${ask.dashboardId ?? "none"}:${ask.panelId ?? "none"}`}</output>
      <Consumer />
    </PanelAskProvider>
  );
}

describe("usePanelAskState", () => {
  beforeEach(() => consumerRenders.mockClear());

  it("keeps the opener's identity, so an unrelated shell re-render does not re-render a consumer", () => {
    render(<Shell />);
    const before = consumerRenders.mock.calls.length;
    act(() => screen.getByRole("button", { name: "bump" }).click());
    act(() => screen.getByRole("button", { name: "bump" }).click());
    expect(screen.getByRole("status").textContent).toBe("2:false:none:none");
    expect(consumerRenders.mock.calls.length).toBe(before);
  });

  it("opens for the requested panel and closes keeping the panel", () => {
    render(<Shell />);
    act(() => screen.getByRole("button", { name: "open" }).click());
    expect(screen.getByRole("status").textContent).toBe("0:true:d1:p1");
    act(() => screen.getByRole("button", { name: "close" }).click());
    expect(screen.getByRole("status").textContent).toBe("0:false:d1:p1");
  });
});
