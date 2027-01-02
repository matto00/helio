// HEL-562: the real Settings and sign-in pages on the real app store, with `httpClient` answering the deletion route
// and nothing else (every other request stays pending), so the sign-out runs through the app's own listeners.

import { act, fireEvent, render, screen } from "@testing-library/react";
import { AxiosError, AxiosHeaders } from "axios";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes, useLocation } from "react-router-dom";

import { httpClient } from "../../../services/httpClient";
import { OverlayProvider } from "../../../shared/chrome/OverlayProvider";
import { store } from "../../../store/store";
import { ThemeProvider } from "../../../theme/ThemeProvider";
import { setAuth } from "../../auth/state/authSlice";
import type { User } from "../../auth/types/user";
import { LoginPage } from "../../auth/ui/LoginPage";
import { ProtectedRoute } from "../../auth/ui/ProtectedRoute";
import { PublicOnlyRoute } from "../../auth/ui/PublicOnlyRoute";
import { ShareDialogProvider } from "../../dashboards/state/shareDialogContext";
import { SettingsPage } from "../ui/SettingsPage";

export const DELETION_URL = "/api/account/deletion";

export const user: User = {
  id: "user-1",
  email: "leaving@example.test",
  displayName: "Leaving",
  avatarUrl: null,
  createdAt: "2026-01-01T00:00:00Z",
  tier: "free",
};

/** The wire shape of `GET /api/account/deletion`: `blocked` is absent unless the account is blocked. */
export interface Status {
  passwordRequired: boolean;
  codeRequired: boolean;
  recentSignInRequired: boolean;
  recentSignIn: boolean;
  blocked?: "last_owner";
}

export const passwordAccount: Status = {
  passwordRequired: true,
  codeRequired: false,
  recentSignInRequired: false,
  recentSignIn: true,
};

export function refusal(status: number, data: Record<string, string>): AxiosError {
  const config = { headers: new AxiosHeaders() };
  return new AxiosError("refused", undefined, config, undefined, {
    status,
    statusText: "",
    headers: {},
    config,
    data,
  });
}

const pending = () => new Promise<never>(() => {});

export function mockHttp() {
  HTMLDialogElement.prototype.showModal = function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  };
  HTMLDialogElement.prototype.close = function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  };
  const statusRead = jest.fn<Promise<{ data: Status }>, []>();
  const deletion = jest.fn<Promise<{ data: unknown }>, [unknown]>();
  const posted: string[] = [];
  jest
    .spyOn(httpClient, "get")
    .mockImplementation((url) => (url === DELETION_URL ? statusRead() : pending()));
  jest.spyOn(httpClient, "post").mockImplementation((url, body) => {
    posted.push(url);
    return url === DELETION_URL ? deletion(body) : pending();
  });
  jest.spyOn(httpClient, "patch").mockImplementation(pending);
  jest.spyOn(httpClient, "put").mockImplementation(pending);
  return {
    statusRead,
    deletion,
    posted,
    answers(status: Status) {
      statusRead.mockResolvedValue({ data: status });
    },
  };
}

function Where() {
  const location = useLocation();
  return (
    <output data-testid="where">
      {location.pathname}
      {location.state ? " with state" : ""}
    </output>
  );
}

export function renderSettings(path = "/settings") {
  act(() => {
    store.dispatch(setAuth({ user }));
  });
  return render(
    <Provider store={store}>
      <ThemeProvider>
        <OverlayProvider>
          <ShareDialogProvider>
            <MemoryRouter initialEntries={[path]}>
              <Routes>
                <Route element={<PublicOnlyRoute />}>
                  <Route path="/login" element={<LoginPage />} />
                </Route>
                <Route element={<ProtectedRoute />}>
                  <Route path="/settings" element={<SettingsPage />} />
                </Route>
              </Routes>
              <Where />
            </MemoryRouter>
          </ShareDialogProvider>
        </OverlayProvider>
      </ThemeProvider>
    </Provider>,
  );
}

export const dialog = () => screen.getByRole("dialog", { name: "Delete your account?" });

export async function openDialog() {
  fireEvent.click(screen.getByRole("button", { name: "Delete account" }));
  await act(async () => {});
}

export const passwordField = () => screen.queryByLabelText("Password");
export const codeField = () =>
  screen.queryByLabelText("Code from your authenticator app, or a backup code");
export const confirmButton = () => screen.queryByRole("button", { name: "Delete my account" });

export async function confirmWith(password?: string, code?: string) {
  if (password !== undefined) {
    fireEvent.change(passwordField()!, { target: { value: password } });
  }
  if (code !== undefined) fireEvent.change(codeField()!, { target: { value: code } });
  fireEvent.click(confirmButton()!);
  await act(async () => {});
}
