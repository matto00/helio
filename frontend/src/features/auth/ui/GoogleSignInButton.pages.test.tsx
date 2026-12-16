import { configureStore } from "@reduxjs/toolkit";
import { render, screen } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import { authReducer } from "../state/authSlice";
import { rememberReturnTo } from "../utils/postLoginReturnTo";
import { LoginPage } from "./LoginPage";
import { RegisterPage } from "./RegisterPage";

// HEL-1716: LoginPage reads the reset availability on mount.
jest.mock("../passwordReset/passwordResetService", () => ({
  getPasswordResetAvailability: () => Promise.resolve(true),
}));
jest.mock("../services/authService", () => ({
  loginRequest: jest.fn(),
  registerRequest: jest.fn(),
  logoutRequest: jest.fn(),
  getMeRequest: jest.fn(),
  oauthCallbackRequest: jest.fn(),
  startGoogleSignIn: jest.fn(() => new Promise(() => undefined)),
}));
jest.mock("../utils/navigateTo", () => ({ navigateTo: jest.fn() }));
jest.mock("../utils/postLoginReturnTo", () => ({
  ...jest.requireActual("../utils/postLoginReturnTo"),
  rememberReturnTo: jest.fn(),
}));

const pages = [
  ["LoginPage", "/login", <LoginPage key="l" />],
  ["RegisterPage", "/register", <RegisterPage key="r" />],
] as const;

// HEL-2161: both pages render Google's button through the one shared component, never a private copy.
describe.each(pages)("%s Google button (HEL-2161)", (_name, path, element) => {
  function renderPage(from?: string) {
    const store = configureStore({ reducer: { auth: authReducer } });
    const entry = from
      ? { pathname: path, state: { from: { pathname: from, search: "", hash: "" } } }
      : path;
    return render(
      <Provider store={store}>
        <MemoryRouter initialEntries={[entry]}>
          <Routes>
            <Route path={path} element={element} />
          </Routes>
        </MemoryRouter>
      </Provider>,
    );
  }

  beforeEach(() => jest.clearAllMocks());

  it("renders the shared button: exact name, logo hidden from assistive technology, no lone 'G'", () => {
    const { container } = renderPage();
    const button = screen.getByRole("button", { name: "Continue with Google" });
    expect(button).toHaveClass("google-signin-btn");
    expect(button).toHaveTextContent(/^Continue with Google$/);
    const logo = button.querySelector(".google-signin-btn__logo");
    expect(logo).toHaveAttribute("aria-hidden", "true");
    expect(screen.queryByText("G")).toBeNull();
    expect(container.querySelector(".auth-google-btn")).toBeNull();
  });

  it("keeps the deep-link return path wired through the shared button", () => {
    renderPage("/pipelines/abc-123");
    screen.getByRole("button", { name: "Continue with Google" }).click();
    expect(jest.mocked(rememberReturnTo)).toHaveBeenCalledWith("/pipelines/abc-123");
  });
});
