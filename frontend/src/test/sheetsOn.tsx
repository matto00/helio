// HEL-2216: test set-up for specs that exercise Google Sheets. Sheets is off by default (a user's `features` is empty), and the client checks
// `useFeature("googleSheets")` before it shows the Sheets form, the grant panel or acts on the return from Google, so a spec about Sheets
// states a user the flag is ON for. Set-up only: no expectation of any Sheets spec depends on how the user got the flag.

import { act } from "@testing-library/react";
import type { ReactElement } from "react";

import { setAuth } from "../features/auth/state/authSlice";
import type { User } from "../features/auth/types/user";
import { renderWithStore } from "./renderWithStore";

export const SHEETS_ON = { googleSheets: true } as const;

/** A signed-in user the Google Sheets flag is on for. */
export function sheetsOnUser(overrides: Partial<User> = {}): User {
  return {
    id: "user-1",
    email: "a@example.com",
    displayName: null,
    avatarUrl: null,
    createdAt: "2026-01-01T00:00:00Z",
    tier: "owner",
    features: { ...SHEETS_ON },
    ...overrides,
  };
}

/** `renderWithStore` with a signed-in user the Sheets flag is on for. With no explicit state the store keeps its default slices and the user
 *  is signed in right after the first render (an explicit state would swap in the harness's normalised slices, which some specs read). */
export function renderWithSheetsOn(
  ui: ReactElement,
  explicitState?: Parameters<typeof renderWithStore>[1],
  initialPath?: string,
  options?: Parameters<typeof renderWithStore>[3],
) {
  if (explicitState !== undefined) {
    return renderWithStore(
      ui,
      { auth: { status: "authenticated", currentUser: sheetsOnUser() }, ...explicitState },
      initialPath,
      options,
    );
  }
  const rendered = renderWithStore(ui, undefined, initialPath, options);
  act(() => {
    rendered.store.dispatch(setAuth({ user: sheetsOnUser() }));
  });
  return rendered;
}
