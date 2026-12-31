import { fireEvent, render, screen } from "@testing-library/react";

import { GoogleSheetsGrantPanel } from "./GoogleSheetsGrantPanel";
import type { GoogleSheetsGrant } from "./useGoogleSheetsGrant";

function grant(over: Partial<GoogleSheetsGrant>): GoogleSheetsGrant {
  return {
    status: "disconnected",
    unavailable: false,
    message: null,
    busy: false,
    refresh: jest.fn(),
    connect: jest.fn(),
    disconnect: jest.fn(),
    ...over,
  };
}

const NOTE =
  "If you disconnect, other Helio accounts that use the same Google account lose access to Google Sheets too and must reconnect.";

describe("GoogleSheetsGrantPanel", () => {
  it("offers Connect when there is no grant, and Connect starts the flow", () => {
    const onConnect = jest.fn();
    render(<GoogleSheetsGrantPanel grant={grant({})} onConnect={onConnect} />);
    fireEvent.click(screen.getByRole("button", { name: "Connect Google Sheets" }));
    expect(onConnect).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole("button", { name: "Disconnect" })).toBeNull();
  });

  it("shows connected with Disconnect, and no Connect", () => {
    const disconnect = jest.fn();
    render(
      <GoogleSheetsGrantPanel
        grant={grant({ status: "connected", disconnect })}
        onConnect={jest.fn()}
      />,
    );
    expect(screen.getByText("Google Sheets is connected.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Connect Google Sheets" })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Disconnect" }));
    expect(disconnect).toHaveBeenCalledTimes(1);
  });

  it("offers Reconnect next to a connected grant when asked (a revoked grant still reads connected)", () => {
    const onConnect = jest.fn();
    render(
      <GoogleSheetsGrantPanel
        grant={grant({ status: "connected" })}
        onConnect={onConnect}
        showReconnect
      />,
    );
    fireEvent.click(screen.getByRole("button", { name: "Reconnect Google Sheets" }));
    expect(onConnect).toHaveBeenCalledTimes(1);
  });

  it("with Reconnect shown (a read just failed) it does not also claim 'Google Sheets is connected.'", () => {
    render(
      <GoogleSheetsGrantPanel
        grant={grant({ status: "connected" })}
        onConnect={jest.fn()}
        showReconnect
      />,
    );
    expect(screen.queryByText("Google Sheets is connected.")).toBeNull();
    expect(screen.getByRole("button", { name: "Reconnect Google Sheets" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Disconnect" })).toBeTruthy();
  });

  it.each([false, true])(
    "says beside Disconnect that other Helio accounts must reconnect (Reconnect shown: %s)",
    (showReconnect) => {
      render(
        <GoogleSheetsGrantPanel
          grant={grant({ status: "connected" })}
          onConnect={jest.fn()}
          showReconnect={showReconnect}
        />,
      );
      expect(screen.getByRole("button", { name: "Disconnect" })).toBeTruthy();
      expect(screen.getByText(NOTE)).toBeTruthy();
    },
  );

  it("does not say it where there is no Disconnect, and shows what the disconnect said", () => {
    render(
      <GoogleSheetsGrantPanel
        grant={grant({ notice: "What the disconnect said." })}
        onConnect={jest.fn()}
      />,
    );
    expect(screen.queryByText(NOTE)).toBeNull();
    expect(screen.getByText("What the disconnect said.")).toBeTruthy();
  });

  it("moves focus inside the panel when Connect answers not-available (the pressed button is removed)", () => {
    const { rerender } = render(<GoogleSheetsGrantPanel grant={grant({})} onConnect={jest.fn()} />);
    screen.getByRole("button", { name: "Connect Google Sheets" }).focus();
    rerender(<GoogleSheetsGrantPanel grant={grant({ unavailable: true })} onConnect={jest.fn()} />);
    const panel = screen.getByText("Google Sheets is not available yet.")
      .parentElement as HTMLElement;
    expect(panel).toHaveFocus();
  });

  it("moves focus to Connect when Disconnect removes the grant (the pressed button is removed)", () => {
    const { rerender } = render(
      <GoogleSheetsGrantPanel grant={grant({ status: "connected" })} onConnect={jest.fn()} />,
    );
    screen.getByRole("button", { name: "Disconnect" }).focus();
    rerender(
      <GoogleSheetsGrantPanel grant={grant({ status: "disconnected" })} onConnect={jest.fn()} />,
    );
    expect(screen.getByRole("button", { name: "Connect Google Sheets" })).toHaveFocus();
  });

  it("leaves focus alone when it is elsewhere", () => {
    const { rerender } = render(
      <>
        <input aria-label="elsewhere" />
        <GoogleSheetsGrantPanel grant={grant({})} onConnect={jest.fn()} />
      </>,
    );
    screen.getByLabelText("elsewhere").focus();
    rerender(
      <>
        <input aria-label="elsewhere" />
        <GoogleSheetsGrantPanel grant={grant({ unavailable: true })} onConnect={jest.fn()} />
      </>,
    );
    expect(screen.getByLabelText("elsewhere")).toHaveFocus();
  });

  it("shows the curated not-available state with no Connect button", () => {
    render(<GoogleSheetsGrantPanel grant={grant({ unavailable: true })} onConnect={jest.fn()} />);
    expect(screen.getByText("Google Sheets is not available yet.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: /Connect Google Sheets/ })).toBeNull();
  });

  it("shows a status-read failure with Retry", () => {
    const refresh = jest.fn();
    render(
      <GoogleSheetsGrantPanel grant={grant({ status: "error", refresh })} onConnect={jest.fn()} />,
    );
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    expect(refresh).toHaveBeenCalledTimes(1);
  });

  it("shows a curated message as an alert and disables the buttons while busy", () => {
    render(
      <GoogleSheetsGrantPanel
        grant={grant({ message: "Could not start the Google connection. Try again.", busy: true })}
        onConnect={jest.fn()}
      />,
    );
    expect(screen.getByRole("alert")).toHaveTextContent(
      "Could not start the Google connection. Try again.",
    );
    expect(screen.getByRole("button", { name: "Connect Google Sheets" })).toBeDisabled();
  });

  it("shows a loading line while the status is unknown", () => {
    render(<GoogleSheetsGrantPanel grant={grant({ status: "loading" })} onConnect={jest.fn()} />);
    expect(screen.getByText("Checking your Google connection…")).toBeTruthy();
    expect(screen.queryByRole("button")).toBeNull();
  });
});
