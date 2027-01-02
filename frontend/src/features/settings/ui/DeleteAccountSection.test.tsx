// HEL-562: the "Delete account" section and its dialog: every text, field and blocked state.

import { fireEvent, screen, within } from "@testing-library/react";

import {
  DELETION_URL,
  codeField,
  confirmButton,
  confirmWith,
  dialog,
  mockHttp,
  openDialog,
  passwordAccount,
  passwordField,
  renderSettings,
} from "../test/deleteAccountHarness";

let http: ReturnType<typeof mockHttp>;

beforeEach(() => {
  http = mockHttp();
  http.answers(passwordAccount);
  window.sessionStorage.clear();
});

afterEach(() => jest.restoreAllMocks());

describe("Delete account section", () => {
  it("is the last settings section and reads nothing until the dialog is opened", () => {
    const { container } = renderSettings();

    const sections = container.querySelectorAll(".settings-section");
    const last = sections[sections.length - 1] as HTMLElement;
    expect(last).toHaveAttribute("id", "delete-account");
    expect(within(last).getByRole("heading", { name: "Delete account" })).toBeInTheDocument();
    expect(within(last).getByText("Delete your account and everything in it.")).toBeInTheDocument();
    expect(http.statusRead).not.toHaveBeenCalled();
  });

  it("is scrolled to when the address names it (the way back from Google)", () => {
    const scroll = jest.fn();
    window.HTMLElement.prototype.scrollIntoView = scroll;

    renderSettings("/settings#delete-account");

    expect(scroll.mock.contexts[0]).toHaveProperty("id", "delete-account");
  });

  it("says who is deleted, what goes and what stays, without promising when the log goes", async () => {
    renderSettings();
    await openDialog();

    const text = dialog().textContent;
    expect(text).toContain("leaving@example.test");
    for (const line of [
      "Deleted: your dashboards, pipelines, sources, connectors, files, conversations with the assistant, alerts, settings and access tokens. This runs in the background and is finished within 30 days.",
      "You are signed out everywhere at once. Access tokens, connected apps, share links and webhook addresses stop working.",
      "Other people: dashboards and pipelines you shared disappear for them, with everything others added or entered there, and so do panels and alerts of theirs that use results of your pipelines. Panels and Outputs you added to their dashboards and pipelines stay with them, without pictures you uploaded, except panels that show results of your pipelines. What you entered or uploaded in their forms stays too. Their pipelines lose the sources you added and stop updating; results they already saved stay with them, without your files.",
      "Kept: the log of changes and sign-ins keeps its entries. They hold your user ID, and older records of failed sign-ins can hold your email address. Your data leaves our backups 7 days after it is removed.",
      "Connected accounts: If you connected Google Sheets or Twitch, Helio asks them to end its access. If you sign in with Google, remove Helio in your Google account yourself. For other services that your connectors sign in to, end the access there yourself.",
      // Right before the last line, so nobody confirms without having met it.
      "Want a copy of your data? Email support@helioapp.dev before you delete your account.This cannot be undone.",
    ]) {
      expect(text).toContain(line);
    }
    expect(text).not.toMatch(/year|12 months|365/i);
  });

  it("asks a password account for the password only", async () => {
    renderSettings();
    await openDialog();

    expect(passwordField()).toHaveAttribute("type", "password");
    expect(passwordField()).toHaveAttribute("autocomplete", "current-password");
    expect(codeField()).not.toBeInTheDocument();
    expect(confirmButton()).toBeDisabled();

    http.deletion.mockReturnValue(new Promise(() => {}));
    await confirmWith("hunter2hunter2");

    expect(http.deletion).toHaveBeenCalledWith({ password: "hunter2hunter2" });
  });

  it("asks for the code as well where a second factor is on", async () => {
    http.answers({ ...passwordAccount, codeRequired: true });
    http.deletion.mockReturnValue(new Promise(() => {}));
    renderSettings();
    await openDialog();

    expect(codeField()).toHaveAttribute("autocomplete", "one-time-code");
    fireEvent.change(passwordField()!, { target: { value: "hunter2hunter2" } });
    expect(confirmButton()).toBeDisabled();
    await confirmWith(undefined, " 123456 ");

    expect(http.deletion).toHaveBeenCalledWith({ password: "hunter2hunter2", code: "123456" });
  });

  it("needs nothing typed after a recent Google sign-in", async () => {
    http.answers({
      passwordRequired: false,
      codeRequired: false,
      recentSignInRequired: true,
      recentSignIn: true,
    });
    http.deletion.mockReturnValue(new Promise(() => {}));
    renderSettings();
    await openDialog();

    expect(passwordField()).not.toBeInTheDocument();
    expect(codeField()).not.toBeInTheDocument();
    await confirmWith();

    expect(http.deletion).toHaveBeenCalledWith({});
  });

  it("offers Google sign-in, and the way back, when the sign-in is old", async () => {
    http.answers({
      passwordRequired: false,
      codeRequired: true,
      recentSignInRequired: true,
      recentSignIn: false,
    });
    renderSettings();
    await openDialog();

    expect(
      screen.getByText(
        "To confirm it is you, sign in with Google again. Then come back here within 10 minutes.",
      ),
    ).toBeInTheDocument();
    expect(confirmButton()).not.toBeInTheDocument();
    expect(codeField()).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "Continue with Google" }));

    expect(http.posted).toContain("/api/auth/google/start");
    expect(http.posted).not.toContain(DELETION_URL);
    expect(window.sessionStorage.getItem("helio.auth.returnTo")).toBe("/settings#delete-account");
  });

  it("gives the reason instead of the button to the only owner", async () => {
    http.answers({ ...passwordAccount, blocked: "last_owner" });
    renderSettings();
    await openDialog();

    expect(
      screen.getByText("This is the only owner account, so it cannot be deleted."),
    ).toBeInTheDocument();
    expect(confirmButton()).not.toBeInTheDocument();
    expect(passwordField()).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancel" })).toBeEnabled();
  });

  it("offers a retry when what is needed cannot be read", async () => {
    http.statusRead.mockReset();
    http.statusRead.mockRejectedValueOnce(new Error("offline"));
    http.statusRead.mockResolvedValue({ data: passwordAccount });
    renderSettings();
    await openDialog();

    expect(screen.getByRole("alert")).toHaveTextContent(
      "Couldn't check what is needed to delete your account.",
    );
    expect(confirmButton()).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    await screen.findByLabelText("Password");
  });

  it("keeps nothing typed after the dialog is closed", async () => {
    http.answers({ ...passwordAccount, codeRequired: true });
    renderSettings();
    await openDialog();
    fireEvent.change(passwordField()!, { target: { value: "typed" } });
    fireEvent.change(codeField()!, { target: { value: "typed" } });

    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    await openDialog();

    expect(passwordField()).toHaveValue("");
    expect(codeField()).toHaveValue("");
  });
});
