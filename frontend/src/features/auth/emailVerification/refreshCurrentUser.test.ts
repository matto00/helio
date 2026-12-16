// HEL-1715 x HEL-1577: a /me answer that lands after the session it was asked for has ended must not write. The refresh
// captures the session epoch when it starts and drops a superseded answer, the same rule `rehydrateAuth` uses.

import { configureStore } from "@reduxjs/toolkit";

import { createSessionEpochMiddleware } from "../../../shared/session/sessionEpochMiddleware";
import { getMeRequest } from "../services/authService";
import { authReducer, clearAuth, setAuth } from "../state/authSlice";
import { testUser } from "../test/authSliceFixtures";
import type { User } from "../types/user";
import { refreshCurrentUser } from "./refreshCurrentUser";

jest.mock("../services/authService", () => ({ getMeRequest: jest.fn() }));

const meMock = jest.mocked(getMeRequest);
const other: User = { ...testUser, id: "user-2", email: "other@example.com", displayName: "Other" };

function pendingMe() {
  let resolve!: (user: User) => void;
  meMock.mockReturnValueOnce(
    new Promise<User>((r) => {
      resolve = r;
    }),
  );
  return (user: User) => resolve(user);
}

function makeStore() {
  const store = configureStore({
    reducer: { auth: authReducer },
    middleware: (getDefault) => getDefault().concat(createSessionEpochMiddleware()),
  });
  store.dispatch(setAuth({ user: testUser }));
  return store;
}

describe("refreshCurrentUser", () => {
  beforeEach(() => meMock.mockReset());

  it("writes the answer when the session is unchanged", async () => {
    const store = makeStore();
    meMock.mockResolvedValueOnce({ ...testUser, emailVerification: "verified" });
    await store.dispatch(refreshCurrentUser());
    expect(store.getState().auth.currentUser?.emailVerification).toBe("verified");
  });

  it("drops an answer that lands after a sign-out", async () => {
    const store = makeStore();
    const answer = pendingMe();
    const done = store.dispatch(refreshCurrentUser());
    store.dispatch(clearAuth());
    answer({ ...testUser, emailVerification: "verified" });
    await done;
    expect(store.getState().auth.currentUser).toBeNull();
    expect(store.getState().auth.status).toBe("unauthenticated");
  });

  it("drops an answer that lands after a different account signed in", async () => {
    const store = makeStore();
    const answer = pendingMe();
    const done = store.dispatch(refreshCurrentUser());
    store.dispatch(clearAuth());
    store.dispatch(setAuth({ user: other }));
    answer({ ...testUser, emailVerification: "verified" });
    await done;
    expect(store.getState().auth.currentUser?.id).toBe("user-2");
  });
});
