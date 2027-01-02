// HEL-562: what a confirmation ends in: each error, and the sign-out with its notice.

import { act, fireEvent, screen } from "@testing-library/react";
import { AxiosError } from "axios";

import { store } from "../../../store/store";
import { clearAuth, setAuth } from "../../auth/state/authSlice";
import { SIGNED_IN_HINT_KEY } from "../../auth/state/signedInHint";
import {
  codeField,
  confirmButton,
  confirmWith,
  mockHttp,
  openDialog,
  passwordAccount,
  passwordField,
  refusal,
  renderSettings,
  user,
  type Status,
} from "../test/deleteAccountHarness";

const NOTICE = "Your account is deleted. Your data is being removed.";
const FAILED = "Your account was not deleted. Try again.";
const UNCONFIRMED = "We could not confirm that your account was deleted. Try again.";

let http: ReturnType<typeof mockHttp>;

beforeEach(() => {
  http = mockHttp();
  http.answers(passwordAccount);
});

afterEach(() => jest.restoreAllMocks());

const wrongProof = refusal(403, { code: "CONFIRMATION_FAILED", message: "server text" });
const codeOnly: Status = {
  passwordRequired: false,
  codeRequired: true,
  recentSignInRequired: true,
  recentSignIn: true,
};

describe("Delete account errors", () => {
  it.each<[string, Status, string]>([
    ["password", passwordAccount, "That password is not right."],
    ["code", codeOnly, "That code is not right."],
    ["both", { ...passwordAccount, codeRequired: true }, "That password or code is not right."],
  ])("names only the fields shown (%s)", async (_name, status, message) => {
    http.answers(status);
    http.deletion.mockRejectedValue(wrongProof);
    renderSettings();
    await openDialog();

    await confirmWith(
      status.passwordRequired ? "wrong" : undefined,
      status.codeRequired ? "000000" : undefined,
    );

    expect(screen.getByRole("alert")).toHaveTextContent(message);
    expect(store.getState().auth.status).toBe("authenticated");
    expect(confirmButton()).toBeEnabled();
  });

  it.each<[string, unknown, string]>([
    [
      "lockout",
      refusal(429, { message: "Too many sign-in attempts. Try again in 7 minutes." }),
      "Too many sign-in attempts. Try again in 7 minutes.",
    ],
    [
      "last owner",
      refusal(409, { code: "LAST_OWNER", message: "server text" }),
      "This is the only owner account, so it cannot be deleted.",
    ],
    ["a conflict without a code", refusal(409, { message: "server text" }), FAILED],
    ["no session cookie", refusal(403, { code: "SESSION_REQUIRED", message: "x" }), FAILED],
    ["a server error", refusal(500, { message: "server text" }), FAILED],
    ["Helio is not available", refusal(503, { message: "server text" }), FAILED],
    // Written by the hosting when the server did not answer: the account may be gone.
    ["a bad gateway", refusal(502, {}), UNCONFIRMED],
    ["a gateway time-out", refusal(504, {}), UNCONFIRMED],
    ["a lost connection", new AxiosError("Network Error", "ERR_NETWORK"), UNCONFIRMED],
    ["a time-out", new AxiosError("timeout", "ECONNABORTED"), UNCONFIRMED],
  ])("shows what failed (%s)", async (_name, failure, message) => {
    http.deletion.mockRejectedValue(failure);
    renderSettings();
    await openDialog();

    await confirmWith("hunter2hunter2");

    expect(screen.getByRole("alert")).toHaveTextContent(message);
    expect(http.statusRead).toHaveBeenCalledTimes(2);
  });

  // At phone width the message sits below the fields of a long dialog, out of sight without this.
  it("scrolls the message into view, also when it is the same one again", async () => {
    const scroll = jest.fn();
    window.HTMLElement.prototype.scrollIntoView = scroll;
    http.deletion.mockRejectedValue(wrongProof);
    renderSettings();
    await openDialog();

    await confirmWith("wrong");
    await confirmWith("wrong again");

    const shown = scroll.mock.contexts.filter((el: HTMLElement) =>
      el.textContent?.includes("That password is not right."),
    );
    expect(shown).toHaveLength(2);
  });

  it("asks for the code when a second factor was turned on meanwhile", async () => {
    http.statusRead.mockResolvedValueOnce({ data: passwordAccount });
    http.answers({ ...passwordAccount, codeRequired: true });
    http.deletion.mockRejectedValue(wrongProof);
    renderSettings();
    await openDialog();
    expect(codeField()).not.toBeInTheDocument();

    await confirmWith("hunter2hunter2");

    expect(codeField()).toBeInTheDocument();
    expect(passwordField()).toHaveValue("hunter2hunter2");
    expect(screen.getByRole("alert")).toHaveTextContent("That password or code is not right.");
  });

  it("turns to Google sign-in when the recent sign-in has run out", async () => {
    http.statusRead.mockResolvedValueOnce({ data: { ...codeOnly, codeRequired: false } });
    http.answers({ ...codeOnly, codeRequired: false, recentSignIn: false });
    http.deletion.mockRejectedValue(
      refusal(403, { code: "RECENT_SIGN_IN_REQUIRED", message: "x" }),
    );
    renderSettings();
    await openDialog();

    await confirmWith();

    expect(screen.getByRole("button", { name: "Continue with Google" })).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("cannot be cancelled or sent twice while it runs", async () => {
    http.deletion.mockReturnValue(new Promise(() => {}));
    renderSettings();
    await openDialog();

    await confirmWith("hunter2hunter2");

    expect(screen.getByRole("button", { name: "Deleting…" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Cancel" })).toBeDisabled();
    fireEvent.click(screen.getByRole("button", { name: "Close" }));
    expect(screen.getByRole("dialog")).toBeInTheDocument();
  });
});

describe("after the deletion", () => {
  it("signs the browser out without a logout request and says so on the sign-in page", async () => {
    http.deletion.mockResolvedValue({ data: "" });
    renderSettings();
    expect(window.localStorage.getItem(SIGNED_IN_HINT_KEY)).toBe("1");
    await openDialog();

    await confirmWith("hunter2hunter2");

    expect(await screen.findByText(NOTICE)).toHaveAttribute("role", "status");
    expect(screen.getByTestId("where")).toHaveTextContent(/^\/login$/);
    expect(store.getState().auth.currentUser).toBeNull();
    expect(window.localStorage.getItem(SIGNED_IN_HINT_KEY)).toBeNull();
    expect(http.posted).toEqual(["/api/account/deletion"]);
  });

  it("still says so when another request met the ended session first", async () => {
    let accept: (value: { data: string }) => void = () => {};
    http.deletion.mockReturnValue(new Promise((resolve) => (accept = resolve)));
    renderSettings();
    await openDialog();
    await confirmWith("hunter2hunter2");

    // The 401 interceptor's action, as a background request would raise it between the commit and the 202.
    act(() => {
      store.dispatch(clearAuth());
    });
    await act(async () => accept({ data: "" }));

    expect(screen.getByText(NOTICE)).toBeInTheDocument();
    expect(screen.getByTestId("where")).toHaveTextContent(/^\/login$/);
  });

  it("drops the notice at the next sign-in", async () => {
    http.deletion.mockResolvedValue({ data: "" });
    renderSettings();
    await openDialog();
    await confirmWith("hunter2hunter2");

    act(() => {
      store.dispatch(setAuth({ user }));
      store.dispatch(clearAuth());
    });

    expect(screen.queryByText(NOTICE)).not.toBeInTheDocument();
  });
});
