// HEL-1715 x HEL-1577: whether the person is signed in is read when the confirm ANSWERS, not when the button was pressed.
// The session check can finish while the confirm is in flight; a user it turns out to be signed in must have the new
// verification state read into the store, or the banner keeps asking a verified user to verify.

import { configureStore } from "@reduxjs/toolkit";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import { getMeRequest } from "../services/authService";
import { authReducer, setAuth } from "../state/authSlice";
import { testUser } from "../test/authSliceFixtures";
import * as service from "./emailVerificationService";
import { VerifyEmailPage } from "./VerifyEmailPage";

jest.mock("./emailVerificationService", () => ({
  sendVerificationLink: jest.fn(),
  confirmEmailVerification: jest.fn(),
}));
jest.mock("../services/authService", () => ({ getMeRequest: jest.fn() }));

const confirmMock = jest.mocked(service.confirmEmailVerification);
const meMock = jest.mocked(getMeRequest);

describe("VerifyEmailPage while the session check is still running", () => {
  it("reads the account again when the session turned out to be signed in during the confirm", async () => {
    let finishConfirm!: () => void;
    confirmMock.mockReturnValue(
      new Promise((resolve) => {
        finishConfirm = () => resolve({ kind: "verified" });
      }),
    );
    meMock.mockResolvedValue({ ...testUser, emailVerification: "verified" });
    const store = configureStore({ reducer: { auth: authReducer } });
    render(
      <Provider store={store}>
        <MemoryRouter initialEntries={["/verify-email#token=abc"]}>
          <Routes>
            <Route path="/verify-email" element={<VerifyEmailPage />} />
          </Routes>
        </MemoryRouter>
      </Provider>,
    );

    fireEvent.click(await screen.findByRole("button", { name: "Verify my email" }));
    act(() => {
      store.dispatch(setAuth({ user: { ...testUser, emailVerification: "link_pending" } }));
    });
    await act(async () => finishConfirm());

    await waitFor(() => expect(meMock).toHaveBeenCalledTimes(1));
    await waitFor(() =>
      expect(store.getState().auth.currentUser?.emailVerification).toBe("verified"),
    );
  });
});
