// HEL-514 D12: Google's consent callback redirects the browser to `/home?googleSheets=<status>`. The query must survive the REAL
// `AppRoutes` wrappers (`ProtectedRoute`, `PublicOnlyRoute`): signed in it lands as is, and signed out it goes through login and back to
// the exact URL (HEL-1709). The old target `/` is the landing page / a `Navigate` to `/home` that dropped the query.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Outlet, useLocation } from "react-router-dom";

import * as authService from "../features/auth/services/authService";
import { authReducer } from "../features/auth/state/authSlice";
import type { User } from "../features/auth/types/user";
import { AppRoutes } from "./AppRoutes";

jest.mock("../features/auth/passwordReset/passwordResetService", () => ({
  getPasswordResetAvailability: () => Promise.resolve(true),
}));
jest.mock("../features/auth/services/authService", () => ({
  loginRequest: jest.fn(),
  registerRequest: jest.fn(),
  logoutRequest: jest.fn(),
  getMeRequest: jest.fn(),
  oauthCallbackRequest: jest.fn(),
  mfaVerifyRequest: jest.fn(),
  startGoogleSignIn: jest.fn(() => new Promise<string>(() => {})),
}));

// Where we ended up, read from the router, rendered by the shell stand-in.
function Probe() {
  const location = useLocation();
  return <div data-testid="landed">{`${location.pathname}${location.search}`}</div>;
}
jest.mock("./App", () => ({
  AppShell: () => (
    <>
      <Probe />
      <Outlet />
    </>
  ),
}));
jest.mock("../features/home/ui/HomePage", () => ({ HomePage: () => <div>home</div> }));

const mocked = jest.mocked(authService);
const LANDING = "/home?googleSheets=connected";

const user: User = {
  id: "u1",
  email: "a@example.com",
  displayName: null,
  avatarUrl: null,
  createdAt: "2026-01-01T00:00:00Z",
  tier: "free",
};

function mount(authenticated: boolean) {
  const store = configureStore({
    reducer: { auth: authReducer },
    preloadedState: {
      auth: {
        currentUser: authenticated ? user : null,
        status: authenticated ? ("authenticated" as const) : ("unauthenticated" as const),
        submitStatus: "idle" as const,
        mfaChallenge: null,
      },
    },
  });
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[LANDING]}>
        <AppRoutes />
      </MemoryRouter>
    </Provider>,
  );
}

describe("the Google Sheets consent landing /home?googleSheets=<status>", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    window.sessionStorage.clear();
  });

  it("keeps its query when signed in", async () => {
    mount(true);
    await waitFor(() => expect(screen.getByTestId("landed")).toHaveTextContent(LANDING));
  });

  it("goes through login and comes back to the exact URL with its query when signed out", async () => {
    mocked.loginRequest.mockResolvedValue({ expiresAt: "2026-12-31T00:00:00Z", user });
    mount(false);
    fireEvent.change(await screen.findByLabelText("Email"), { target: { value: "a@example.com" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "password123" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));
    await waitFor(() => expect(screen.getByTestId("landed")).toHaveTextContent(LANDING));
  });
});
