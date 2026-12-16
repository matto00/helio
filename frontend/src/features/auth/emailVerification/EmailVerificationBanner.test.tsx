// HEL-1715: the banner shows per verification state, never claims delivery, and sends through the shared hook.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { Provider } from "react-redux";

import { authReducer, setAuth } from "../state/authSlice";
import { testUser } from "../test/authSliceFixtures";
import type { EmailVerificationState } from "../types/user";
import * as service from "./emailVerificationService";
import { EmailVerificationBanner } from "./EmailVerificationBanner";
import userStates from "../../../../../shared-test-fixtures/email-verification/user-states.json";
import sendUnknown from "../../../../../shared-test-fixtures/email-verification/send-unknown.json";

jest.mock("./emailVerificationService", () => ({
  sendVerificationLink: jest.fn(),
  confirmEmailVerification: jest.fn(),
}));
jest.mock("../services/authService", () => ({
  getMeRequest: jest.fn(),
}));

const sendMock = jest.mocked(service.sendVerificationLink);

function renderBanner(state: EmailVerificationState | undefined) {
  const store = configureStore({ reducer: { auth: authReducer } });
  store.dispatch(setAuth({ user: { ...testUser, emailVerification: state } }));
  return render(
    <Provider store={store}>
      <EmailVerificationBanner />
    </Provider>,
  );
}

describe("EmailVerificationBanner", () => {
  beforeEach(() => {
    sendMock.mockReset();
  });

  it("knows exactly the states the server reports (shared fixture)", () => {
    expect(userStates.states).toEqual(["verified", "link_pending", "no_link", "unavailable"]);
  });

  it.each([["verified"], [undefined]] as const)("renders nothing for %s", (state) => {
    const { container } = renderBanner(state);
    expect(container).toBeEmptyDOMElement();
  });

  it.each([["no_link"], ["link_pending"], ["unavailable"]] as const)(
    "%s names the address it concerns, in an element that wraps a long address",
    (state) => {
      renderBanner(state);
      const address = screen.getByText(testUser.email);
      expect(address.tagName).toBe("STRONG");
      expect(address).toHaveClass("email-verification-banner__address");
      expect(address.closest("section")).toHaveTextContent(testUser.email);
    },
  );

  it("names a very long address in full", () => {
    const long = `${"a".repeat(60)}@${"b".repeat(60)}.example.test`;
    const store = configureStore({ reducer: { auth: authReducer } });
    store.dispatch(setAuth({ user: { ...testUser, email: long, emailVerification: "no_link" } }));
    render(
      <Provider store={store}>
        <EmailVerificationBanner />
      </Provider>,
    );
    expect(screen.getByText(long)).toBeInTheDocument();
  });

  it("no_link asks to verify and offers Send link", () => {
    renderBanner("no_link");
    expect(screen.getByText(/to unlock Beta/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Send link" })).toBeInTheDocument();
  });

  it("link_pending offers a new link without claiming it arrived", () => {
    renderBanner("link_pending");
    expect(screen.getByRole("button", { name: "Send a new link" })).toBeInTheDocument();
    expect(screen.queryByText(/we sent|was sent|has been sent/i)).not.toBeInTheDocument();
  });

  it("unavailable offers no send button and says why", () => {
    renderBanner("unavailable");
    expect(screen.queryByRole("button", { name: /send/i })).not.toBeInTheDocument();
    expect(screen.getByText(/cannot send email/)).toBeInTheDocument();
  });

  it("an accepted send says a link was requested, not delivered", async () => {
    sendMock.mockResolvedValue({ kind: "accepted" });
    renderBanner("no_link");
    fireEvent.click(screen.getByRole("button", { name: "Send link" }));
    expect(await screen.findByText(/Link requested/)).toBeInTheDocument();
  });

  it("shows the server's own message for an unknown outcome (the email may still arrive)", async () => {
    sendMock.mockResolvedValue({ kind: "unknown", message: sendUnknown.body.message });
    renderBanner("no_link");
    fireEvent.click(screen.getByRole("button", { name: "Send link" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(sendUnknown.body.message);
  });

  it("disables the button while a send is in flight, so a double click sends once", async () => {
    let release: (v: service.SendLinkOutcome) => void = () => {};
    sendMock.mockReturnValue(new Promise((resolve) => (release = resolve)));
    renderBanner("no_link");
    const button = screen.getByRole("button", { name: "Send link" });
    fireEvent.click(button);
    expect(await screen.findByRole("button", { name: "Sending…" })).toBeDisabled();
    fireEvent.click(screen.getByRole("button", { name: "Sending…" }));
    release({ kind: "failed", message: "x" });
    await waitFor(() => expect(sendMock).toHaveBeenCalledTimes(1));
  });

  it("Dismiss hides it until reload", () => {
    renderBanner("no_link");
    fireEvent.click(screen.getByRole("button", { name: "Dismiss" }));
    expect(screen.queryByRole("region")).not.toBeInTheDocument();
  });
});
