import { clearAuth } from "../../auth/state/authSlice";
import { store } from "../../../store/store";
import { listSessionResets } from "../../../shared/session/sessionReset";
import {
  RETURN_KEY,
  RETURN_MAX_AGE_MS,
  returnNotice,
  saveCreatedSourceRecord,
  saveValuesRecord,
  takeReturnRecord,
  type SheetsFormValues,
} from "./googleSheetsReturnState";

const NOW = 1_800_000_000_000;
const USER = "user-1";
const values: SheetsFormValues = {
  name: "Budget",
  connectorId: "c1",
  spreadsheet: "https://docs.google.com/spreadsheets/d/abc/edit",
  tab: "Sheet1",
  range: "A1:D20",
};

beforeEach(() => window.sessionStorage.clear());

describe("the saved return record", () => {
  it("saves the before-create shape under one key: userId, returnPath, brandId, values, savedAt", () => {
    saveValuesRecord(USER, "/sources?x=1", "google_sheets", values, NOW);
    expect(JSON.parse(window.sessionStorage.getItem(RETURN_KEY) as string)).toEqual({
      userId: USER,
      returnPath: "/sources?x=1",
      brandId: "google_sheets",
      values,
      savedAt: NOW,
    });
    expect(window.sessionStorage.length).toBe(1);
  });

  it("keeps a nested flag, written only when true", () => {
    saveValuesRecord(USER, "/pipelines", "google_sheets", values, NOW, true);
    expect(JSON.parse(window.sessionStorage.getItem(RETURN_KEY) as string).nested).toBe(true);
    expect(takeReturnRecord(USER, NOW)).toMatchObject({ kind: "values", nested: true });
  });

  it("saves the created-source shape with NO values", () => {
    saveCreatedSourceRecord(USER, "/sources", { id: "s1", name: "Budget" }, NOW);
    const raw = JSON.parse(window.sessionStorage.getItem(RETURN_KEY) as string);
    expect(raw).toEqual({
      userId: USER,
      returnPath: "/sources",
      createdSource: { id: "s1", name: "Budget" },
      savedAt: NOW,
    });
    expect(raw).not.toHaveProperty("values");
  });

  it("a later save replaces the earlier one (one record at a time)", () => {
    saveValuesRecord(USER, "/sources", "google_sheets", values, NOW);
    saveCreatedSourceRecord(USER, "/home", { id: "s1", name: "B" }, NOW);
    expect(takeReturnRecord(USER, NOW)).toMatchObject({
      kind: "createdSource",
      returnPath: "/home",
    });
  });

  it("take reads the record for the same user and deletes it", () => {
    saveValuesRecord(USER, "/sources", "google_sheets", values, NOW + 1000);
    expect(takeReturnRecord(USER, NOW + 2000)).toEqual({
      kind: "values",
      returnPath: "/sources",
      brandId: "google_sheets",
      values,
      nested: false,
      savedAt: NOW + 1000,
    });
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
    expect(takeReturnRecord(USER, NOW + 3000)).toBeNull();
  });

  it("ignores, and deletes, a record older than 15 minutes; one just inside is kept", () => {
    saveValuesRecord(USER, "/sources", "google_sheets", values, NOW);
    expect(takeReturnRecord(USER, NOW + RETURN_MAX_AGE_MS + 1)).toBeNull();
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
    saveValuesRecord(USER, "/sources", "google_sheets", values, NOW);
    expect(takeReturnRecord(USER, NOW + RETURN_MAX_AGE_MS)).not.toBeNull();
  });

  it.each([
    ["not json", "{nope"],
    ["an array", "[1]"],
    ["no savedAt", JSON.stringify({ userId: USER, returnPath: "/sources", brandId: "b", values })],
    [
      "neither values nor createdSource",
      JSON.stringify({ userId: USER, returnPath: "/sources", savedAt: NOW }),
    ],
    [
      "an external returnPath",
      JSON.stringify({
        userId: USER,
        returnPath: "https://evil.example/x",
        brandId: "b",
        values,
        savedAt: NOW,
      }),
    ],
    [
      "a protocol-relative returnPath",
      JSON.stringify({
        userId: USER,
        returnPath: "//evil.example/x",
        brandId: "b",
        values,
        savedAt: NOW,
      }),
    ],
    [
      "non-string values",
      JSON.stringify({
        userId: USER,
        returnPath: "/sources",
        brandId: "b",
        values: { ...values, tab: 3 },
        savedAt: NOW,
      }),
    ],
  ])("reads %s as nothing saved, and clears it", (_label, raw) => {
    window.sessionStorage.setItem(RETURN_KEY, raw);
    expect(takeReturnRecord(USER, NOW)).toBeNull();
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
  });
});

describe("whose record it is (HEL-514 5.3b)", () => {
  it("another user's record is not shown and is deleted", () => {
    saveValuesRecord("user-A", "/sources", "google_sheets", values, NOW);
    expect(takeReturnRecord("user-B", NOW)).toBeNull();
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
    // ...so the first user does not get it back either: it was another person's to throw away.
    expect(takeReturnRecord("user-A", NOW)).toBeNull();
  });

  it("a record with no user id (any record written before this rule) is not shown and is deleted", () => {
    window.sessionStorage.setItem(
      RETURN_KEY,
      JSON.stringify({ returnPath: "/sources", brandId: "google_sheets", values, savedAt: NOW }),
    );
    expect(takeReturnRecord(USER, NOW)).toBeNull();
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
  });

  it("the same user gets their record back", () => {
    saveCreatedSourceRecord(USER, "/sources", { id: "s1", name: "Budget" }, NOW);
    expect(takeReturnRecord(USER, NOW)).toMatchObject({
      kind: "createdSource",
      createdSource: { id: "s1", name: "Budget" },
    });
  });

  it("while the user is not yet known (auth loading) nothing is read and nothing is deleted", () => {
    saveValuesRecord(USER, "/sources", "google_sheets", values, NOW);
    expect(takeReturnRecord(null, NOW)).toBeNull();
    expect(window.sessionStorage.getItem(RETURN_KEY)).not.toBeNull();
    expect(takeReturnRecord(USER, NOW)).not.toBeNull();
  });

  it("registers a session-reset hook, and a sign-out (clearAuth) removes the record", () => {
    expect(listSessionResets().map((h) => h.name)).toContain("googleSheetsReturn");
    saveValuesRecord(USER, "/sources", "google_sheets", values, NOW);
    store.dispatch(clearAuth());
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
  });
});

describe("returnNotice: a message for every callback status", () => {
  const created = {
    kind: "createdSource" as const,
    returnPath: "/sources",
    createdSource: { id: "s1", name: "Budget" },
    savedAt: NOW,
  };

  it("connected is a success and names the created source when one was saved", () => {
    expect(returnNotice("connected", created)).toEqual({
      tone: "success",
      message: "Google Sheets connected. Refresh Budget to read it.",
    });
  });

  it("connected with a saved form says the form is back, not that the user must reopen it (the modal is already open)", () => {
    const notice = returnNotice("connected", {
      kind: "values",
      returnPath: "/sources",
      brandId: "google_sheets",
      values,
      nested: false,
      savedAt: NOW,
    });
    expect(notice).toEqual({
      tone: "success",
      message: "Google Sheets connected. Your form is back as you left it.",
    });
  });

  it("connected with nothing saved says so, briefly", () => {
    const notice = returnNotice("connected", null);
    expect(notice.tone).toBe("success");
    expect(notice.message).toMatch(/connected/i);
    expect(notice.message).toMatch(/Add source/);
  });

  it.each([
    "access_denied",
    "invalid_state",
    "exchange_failed",
    "scope_not_granted",
    "no_refresh_token",
    "storage_unavailable",
    "unavailable",
    "signed_out",
  ])("%s is an error with its own curated message, with or without a saved record", (status) => {
    const bare = returnNotice(status, null);
    const withCreated = returnNotice(status, created);
    expect(bare.tone).toBe("error");
    expect(bare.message.length).toBeGreaterThan(10);
    expect(bare.message).not.toMatch(/connected\. Refresh/);
    // A failed status with a created-source record shows that status's message, not the connected one.
    expect(withCreated).toEqual(bare);
  });

  it("every status has a different message", () => {
    const statuses = [
      "connected",
      "access_denied",
      "invalid_state",
      "exchange_failed",
      "scope_not_granted",
      "no_refresh_token",
      "storage_unavailable",
      "unavailable",
      "signed_out",
    ];
    const messages = statuses.map((s) => returnNotice(s, null).message);
    expect(new Set(messages).size).toBe(statuses.length);
  });

  it("an unknown status is the generic error", () => {
    const notice = returnNotice("something_new", created);
    expect(notice.tone).toBe("error");
    expect(notice.message).toMatch(/could not connect/i);
  });
});

describe("the brand id kept in the record", () => {
  it("keeps only a brand id shaped like a registry id; anything else saves nothing", () => {
    saveValuesRecord(USER, "/sources", "Acme <Sheets> with spaces", values, NOW);
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
    saveValuesRecord(USER, "/sources", "acme_sheets", values, NOW);
    expect(window.sessionStorage.getItem(RETURN_KEY)).not.toBeNull();
  });

  it("reads a record whose brand id is not shaped like a registry id as nothing saved", () => {
    window.sessionStorage.setItem(
      RETURN_KEY,
      JSON.stringify({
        userId: USER,
        returnPath: "/sources",
        brandId: "a b",
        values,
        savedAt: NOW,
      }),
    );
    expect(takeReturnRecord(USER, NOW)).toBeNull();
  });
});
