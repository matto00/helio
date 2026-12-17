// HEL-1716: the form that asks for a reset link. Its confirmation never claims an account exists or that mail was
// delivered; the server's refusals (429, 503) and a network failure each have their own message; when the server cannot
// send email the form is replaced by a notice.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";

import { authReducer } from "../state/authSlice";
import { ForgotPasswordPage } from "./ForgotPasswordPage";
import * as service from "./passwordResetService";
import requestUnavailable from "../../../../../shared-test-fixtures/password-reset/request-unavailable.json";

jest.mock("./passwordResetService", () => ({
  getPasswordResetAvailability: jest.fn(),
  requestPasswordReset: jest.fn(),
  confirmPasswordReset: jest.fn(),
}));

const availability = jest.mocked(service.getPasswordResetAvailability);
const request = jest.mocked(service.requestPasswordReset);

function renderPage() {
  const store = configureStore({ reducer: { auth: authReducer } });
  return render(
    <Provider store={store}>
      <MemoryRouter>
        <ForgotPasswordPage />
      </MemoryRouter>
    </Provider>,
  );
}

async function submit(email: string) {
  fireEvent.change(await screen.findByLabelText("Email"), { target: { value: email } });
  fireEvent.click(screen.getByRole("button", { name: "Send reset link" }));
}

describe("ForgotPasswordPage", () => {
  beforeEach(() => {
    availability.mockReset().mockResolvedValue(true);
    request.mockReset();
  });

  it("sends nothing on load", async () => {
    renderPage();
    expect(await screen.findByLabelText("Email")).toBeInTheDocument();
    expect(request).not.toHaveBeenCalled();
  });

  it("confirms without claiming an account exists or that mail arrived", async () => {
    request.mockResolvedValue({ kind: "requested" });
    renderPage();
    await submit("a@example.test");
    expect(await screen.findByRole("status")).toHaveTextContent(
      "If that address has a Helio account, a message is on its way.",
    );
    expect(request).toHaveBeenCalledWith("a@example.test");
    expect(screen.getByText(/spam/i)).toBeInTheDocument();
    expect(
      screen.getByText(
        /You can ask again after a minute, up to three times an hour\. Only the newest link works\./,
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back to sign in" })).toHaveAttribute("href", "/login");
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("lets the user try another address", async () => {
    request.mockResolvedValue({ kind: "requested" });
    renderPage();
    await submit("a@example.test");
    fireEvent.click(await screen.findByRole("button", { name: "Try another address" }));
    expect(await screen.findByLabelText("Email")).toHaveValue("");
  });

  it("shows the server's message on a 429", async () => {
    request.mockResolvedValue({ kind: "rateLimited", message: "Too many requests. Wait 40 s." });
    renderPage();
    await submit("a@example.test");
    expect(await screen.findByRole("alert")).toHaveTextContent("Too many requests. Wait 40 s.");
    expect(screen.getByLabelText("Email")).toBeInTheDocument();
  });

  it("says reset is unavailable when the request answers 503", async () => {
    request.mockResolvedValue({ kind: "unavailable", message: requestUnavailable.body.message });
    renderPage();
    await submit("a@example.test");
    expect(await screen.findByRole("alert")).toHaveTextContent(requestUnavailable.body.message);
  });

  it("a network failure is retryable and never reads as sent", async () => {
    request.mockResolvedValue({ kind: "failed", message: "Could not reach the server." });
    renderPage();
    await submit("a@example.test");
    expect(await screen.findByRole("alert")).toHaveTextContent("Could not reach the server.");
    expect(screen.queryByRole("status")).not.toBeInTheDocument();
  });

  it("replaces the form with a notice when the server reports reset unavailable", async () => {
    availability.mockResolvedValue(false);
    renderPage();
    expect(await screen.findByRole("status")).toHaveTextContent(
      "Password reset is unavailable on this server",
    );
    expect(screen.queryByLabelText("Email")).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back to sign in" })).toBeInTheDocument();
  });

  it("still offers the form when the availability check fails", async () => {
    availability.mockResolvedValue(null);
    renderPage();
    expect(await screen.findByLabelText("Email")).toBeInTheDocument();
  });

  it("refuses a blank address without a request and says so, tied to the field", async () => {
    renderPage();
    fireEvent.click(await screen.findByRole("button", { name: "Send reset link" }));
    expect(request).not.toHaveBeenCalled();
    expect(await screen.findByRole("alert")).toHaveTextContent("Enter your email address.");
    expect(screen.getByLabelText("Email")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByLabelText("Email")).toHaveAccessibleDescription("Enter your email address.");
  });
});
