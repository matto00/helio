// HEL-609 D11, D12: the Duplicates group on a webhook source's page, "nothing new", the example request and the mode switch.

import { fireEvent, screen, waitFor } from "@testing-library/react";
import { useState } from "react";

import { fetchSources } from "../../services/dataSourceService";
import {
  fetchWebhookTokenStatus,
  saveWebhookDedupeSettings,
  switchWebhookSyncMode,
} from "../../services/dataSourceServiceWebhook";
import { renderAsWebhookUser } from "../../test/webhookFixtures";
import type { WebhookDedupeStatus, WebhookTokenStatus } from "../../types/webhookSourceConfig";
import { WebhookDeliverySection } from "./WebhookDeliverySection";

jest.mock("../../services/dataSourceServiceWebhook", () => ({
  fetchWebhookTokenStatus: jest.fn(),
  createWebhookToken: jest.fn(),
  revokeWebhookToken: jest.fn(),
  switchWebhookSyncMode: jest.fn(),
  saveWebhookDedupeSettings: jest.fn(),
}));
jest.mock("../../services/dataSourceService", () => ({ fetchSources: jest.fn() }));

const statusMock = jest.mocked(fetchWebhookTokenStatus);
const saveMock = jest.mocked(saveWebhookDedupeSettings);
const switchMock = jest.mocked(switchWebhookSyncMode);

const T1 = "2026-12-05T10:00:00Z";
const T2 = "2026-12-05T11:00:00Z";
const T3 = "2026-12-05T12:00:00Z";
const at = (iso: string) => new Date(iso).toLocaleString();

const counts = (over: Partial<WebhookDedupeStatus> = {}): WebhookDedupeStatus => ({
  leftOutRows: 0,
  replacedRows: 0,
  rowsWithoutKey: 0,
  repeatedDeliveries: 0,
  deliveriesWithoutId: 0,
  ...over,
});

const status = (over: Partial<WebhookTokenStatus> = {}, rowCount = 5): WebhookTokenStatus => ({
  active: true,
  stored: { rowCount, byteCount: 100, droppedRows: 0 },
  ...over,
});

const section = () => screen.getByRole("region", { name: "Incoming webhook" });
const group = () => screen.findByRole("group", { name: "Duplicates" });
const button = (name: string | RegExp) => screen.findByRole("button", { name });
const rowKey = { columns: ["id"], keep: "last" as const };

function show(props: Partial<Parameters<typeof WebhookDeliverySection>[0]> = {}) {
  renderAsWebhookUser(<WebhookDeliverySection sourceId="wh-1" syncMode="incremental" {...props} />);
}

beforeEach(() => {
  jest.clearAllMocks();
  switchMock.mockResolvedValue(undefined);
  saveMock.mockResolvedValue(undefined);
  jest.mocked(fetchSources).mockResolvedValue([]);
});

describe("the Duplicates group", () => {
  it("is not offered while deliveries replace the rows", async () => {
    statusMock.mockResolvedValue(status());
    show({ syncMode: "replace" });
    await screen.findByText("Replaces all rows");
    expect(screen.queryByRole("group", { name: "Duplicates" })).not.toBeInTheDocument();
  });

  it("shows the settings and each count that is not zero", async () => {
    statusMock.mockResolvedValue(
      status({
        dedupe: counts({
          leftOutRows: 3,
          replacedRows: 1,
          rowsWithoutKey: 2,
          repeatedDeliveries: 4,
          repeatsKnownSince: T1,
        }),
      }),
    );
    show({ rowKey, skipRepeatedDeliveries: true });
    const box = await group();
    expect(box).toHaveTextContent("Key columns: id");
    expect(box).toHaveTextContent("Keeps the newest row");
    expect(box).toHaveTextContent("Repeated deliveries are skipped");
    expect(box).toHaveTextContent("3 rows left out");
    expect(box).toHaveTextContent("1 row replaced");
    expect(box).toHaveTextContent("2 rows had no key");
    expect(box).toHaveTextContent("4 deliveries skipped");
    expect(box).not.toHaveTextContent("had no id");
    expect(box).toHaveTextContent(`Repeats are recognised from ${at(T1)}`);
    expect(box).toHaveTextContent(
      "A repeat of an earlier delivery replaces the rows with the same key, which can put an older state back.",
    );
  });

  it.each([
    [{ columns: ["id"], keep: "first" as const }, "is left out if its keys are still stored."],
    [undefined, "is added again."],
  ])("says what a repeat of an earlier delivery does under %o", async (key, said) => {
    statusMock.mockResolvedValue(status({ dedupe: counts({ repeatsKnownSince: T1 }) }));
    show({ rowKey: key, skipRepeatedDeliveries: true });
    expect(await group()).toHaveTextContent(`A repeat of an earlier delivery ${said}`);
  });

  it("shows no count of a setting that is off", async () => {
    statusMock.mockResolvedValue(
      status({ dedupe: counts({ leftOutRows: 3, repeatedDeliveries: 4, lastUnchangedAt: T1 }) }),
    );
    show();
    const box = await group();
    expect(box).toHaveTextContent("No row key");
    expect(box).not.toHaveTextContent(/left out|skipped\b.*4|4 deliveries/);
  });

  it("edits, saves and returns focus, saying what stays", async () => {
    statusMock.mockResolvedValueOnce(status());
    statusMock.mockResolvedValue(status({ dedupe: counts({ rowsWithoutKey: 5 }) }));
    show();
    fireEvent.click(await button("Edit duplicate settings"));
    const field = screen.getByRole("textbox", { name: /Key columns/ });
    expect(field).toHaveFocus();
    expect(await group()).toHaveTextContent("Changing these removes no stored row.");
    fireEvent.change(field, { target: { value: "idd" } });
    fireEvent.click(screen.getByRole("switch", { name: "Skip repeated deliveries" }));
    expect(await group()).toHaveTextContent("Deliveries received before now are not recognised.");
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() =>
      expect(saveMock).toHaveBeenCalledWith("wh-1", {
        rowKey: { columns: ["idd"], keep: "last" },
        skipRepeatedDeliveries: true,
      }),
    );
    await waitFor(async () => expect(await button("Edit duplicate settings")).toHaveFocus());
  });

  it("removes the key when the names are emptied, and cancels on Escape without a request", async () => {
    statusMock.mockResolvedValue(status({ dedupe: counts() }));
    show({ rowKey });
    fireEvent.click(await button("Edit duplicate settings"));
    fireEvent.keyDown(screen.getByRole("textbox", { name: /Key columns/ }), { key: "Escape" });
    await waitFor(async () => expect(await button("Edit duplicate settings")).toHaveFocus());
    expect(saveMock).not.toHaveBeenCalled();
    fireEvent.click(await button("Edit duplicate settings"));
    fireEvent.change(screen.getByRole("textbox", { name: /Key columns/ }), {
      target: { value: "" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() =>
      expect(saveMock).toHaveBeenCalledWith("wh-1", {
        rowKey: null,
        skipRepeatedDeliveries: false,
      }),
    );
  });

  it("keeps the fields and announces a refusal", async () => {
    statusMock.mockResolvedValue(status());
    saveMock.mockRejectedValue(new Error("boom"));
    show();
    fireEvent.click(await button("Edit duplicate settings"));
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Failed to save the settings.");
    expect(screen.getByRole("textbox", { name: /Key columns/ })).toBeInTheDocument();
  });
});

describe("a key column that has never had a value", () => {
  const two = { columns: ["shpo", "order"], keep: "last" as const };
  const twoFirst = { columns: ["shpo", "order"], keep: "first" as const };
  const corrected = { columns: ["shop", "order"], keep: "last" as const };
  const unseen = (over: Partial<WebhookDedupeStatus> = {}) =>
    status({ dedupe: counts({ keyColumnsWithoutValue: ["shpo"], ...over }) });

  const NOTICE =
    'None of the stored rows has a value in the key column "shpo". Check the column name. Until it has a value, ';
  const NEWEST = "every new row is added and none is replaced.";
  const FIRST = "every new row is added.";
  const COMPARED = "New rows are compared with the stored ones.";
  const ADDED = "its rows are added twice.";
  const REPLACES = "its rows replace the ones with the same key";
  const LEFT_OUT = "its rows are left out if their keys are still stored.";
  const OLDER = "an event that arrives late can put an older state back.";
  const storedRows = () => screen.getByRole("group", { name: "Stored rows" });

  it.each([
    ["newest", two, NOTICE + NEWEST],
    ["first", twoFirst, NOTICE + FIRST],
  ])("is named by the loaded page of a source that keeps the %s row", async (_l, key, said) => {
    statusMock.mockResolvedValue(unseen());
    show({ rowKey: key });
    expect(await group()).toHaveTextContent(said);
  });

  it.each([
    ["newest", two],
    ["first", twoFirst],
  ])("makes a source that keeps the %s row say a repeat is added twice", async (_label, key) => {
    statusMock.mockResolvedValue(unseen());
    show({ rowKey: key });
    await group();
    expect(storedRows()).toHaveTextContent(ADDED);
    expect(storedRows()).not.toHaveTextContent(REPLACES);
    expect(storedRows()).not.toHaveTextContent(LEFT_OUT);
    expect(storedRows()).not.toHaveTextContent(OLDER);
  });

  it.each([
    ["newest", two],
    ["first", twoFirst],
  ])("says a repeat of an earlier delivery is added again, keeping the %s row", async (_l, key) => {
    statusMock.mockResolvedValue(unseen({ repeatsKnownSince: T1 }));
    show({ rowKey: key, skipRepeatedDeliveries: true });
    expect(await group()).toHaveTextContent("A repeat of an earlier delivery is added again.");
    expect(storedRows()).not.toHaveTextContent(OLDER);
  });

  it.each([
    ["last", two],
    ["first", twoFirst],
  ])("follows the open form's choice, saved as %s", async (_label, key) => {
    statusMock.mockResolvedValue(unseen());
    show({ rowKey: key });
    fireEvent.click(await button("Edit duplicate settings"));
    const form = () => screen.getByRole("group", { name: "Duplicates" });
    for (const choice of ["Keep the newest row", "Keep the first row"]) {
      fireEvent.click(screen.getByRole("radio", { name: choice }));
      expect(form()).toHaveTextContent(ADDED);
      expect(form()).not.toHaveTextContent(OLDER);
      expect(form()).not.toHaveTextContent(COMPARED);
    }
    fireEvent.change(screen.getByRole("textbox", { name: /Key columns/ }), {
      target: { value: "shop\norder" },
    });
    expect(form()).toHaveTextContent(LEFT_OUT);
    expect(form()).toHaveTextContent(COMPARED);
    fireEvent.click(screen.getByRole("radio", { name: "Keep the newest row" }));
    expect(form()).toHaveTextContent(REPLACES);
    expect(form()).toHaveTextContent(COMPARED);
  });

  it("names nothing after a save that corrects the name, though the status cannot be read", async () => {
    statusMock.mockResolvedValueOnce(unseen());
    statusMock.mockRejectedValue(new Error("boom"));
    function Saved() {
      const [key, setKey] = useState(two);
      saveMock.mockImplementation(async () => setKey(corrected));
      return <WebhookDeliverySection sourceId="wh-1" syncMode="incremental" rowKey={key} />;
    }
    renderAsWebhookUser(<Saved />);
    expect(await group()).toHaveTextContent(NOTICE);
    fireEvent.click(await button("Edit duplicate settings"));
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(async () => expect(await button("Edit duplicate settings")).toHaveFocus());
    expect(await group()).not.toHaveTextContent("None of the stored rows");
    expect(storedRows()).toHaveTextContent(REPLACES);
  });
});

describe("a delivery that added nothing", () => {
  const signed = (lastAt: string, unchanged: string) =>
    status({
      lastDelivery: { receivedAt: T1, rowCount: 2 },
      lastResult: { result: "stored", at: lastAt },
      dedupe: counts({ lastUnchangedAt: unchanged }),
    });

  it.each([
    ["stored", signed(T1, ""), `Stored, ${at(T1)}.`],
    ["then repeated", signed(T2, T2), `Received ${at(T2)}, nothing new to add.`],
    ["then empty", signed(T3, T2), `Received ${at(T3)}, no rows.`],
  ])("is told apart on a signed source: %s", async (_label, loaded, expected) => {
    statusMock.mockResolvedValue(loaded);
    show({ service: "stripe", skipRepeatedDeliveries: true });
    expect(await screen.findByText(expected)).toBeInTheDocument();
  });

  it.each([
    ["stored", "", false],
    ["then repeated", T2, true],
  ])("adds a sentence on a token source only when later: %s", async (_label, unchanged, said) => {
    statusMock.mockResolvedValue(
      status({
        lastDelivery: { receivedAt: T1, rowCount: 2 },
        dedupe: counts(unchanged ? { lastUnchangedAt: unchanged } : {}),
      }),
    );
    show({ skipRepeatedDeliveries: true });
    await group();
    const sentence = `A later delivery, received ${at(T2)}, added nothing new.`;
    expect(section()).toHaveTextContent("2 rows, received");
    expect(section().textContent?.includes(sentence)).toBe(said);
  });

  it("is still shown after both settings are turned off", async () => {
    statusMock.mockResolvedValue(signed(T2, T2));
    show({ service: "github" });
    expect(await screen.findByText(`Received ${at(T2)}, nothing new to add.`)).toBeInTheDocument();
  });
});

describe("the last delivery of a source with a row key", () => {
  // The number stored with a delivery is the rows kept, which a key can make fewer than the rows received.
  const loaded = status({ lastDelivery: { receivedAt: T1, rowCount: 2 } });

  it.each([
    ["with a key", rowKey, `2 rows added, received ${at(T1)}`],
    ["without one", undefined, `2 rows, received ${at(T1)}`],
  ])("says on a token source %s what the number is", async (_label, key, expected) => {
    statusMock.mockResolvedValue(loaded);
    show({ rowKey: key });
    expect(await screen.findByText(expected)).toBeInTheDocument();
  });

  it.each([
    ["with a key", rowKey, `Last stored delivery: 2 rows added, received ${at(T1)}`],
    ["without one", undefined, `Last stored delivery: 2 rows, received ${at(T1)}`],
  ])("says on a signed source %s what the number is", async (_label, key, expected) => {
    statusMock.mockResolvedValue(loaded);
    show({ service: "github", rowKey: key });
    expect(await screen.findByText(expected)).toBeInTheDocument();
  });
});

describe("the page around the settings", () => {
  it.each([
    ["stripe", "data.object", "id"],
    ["stripe", undefined, "data.object.id"],
    ["github", "issue", "id"],
  ] as const)(
    "shows a %s example column that exists under row path %s",
    async (service, path, column) => {
      statusMock.mockResolvedValue(status());
      show({ service, rootSelector: path });
      fireEvent.click(await button("Edit duplicate settings"));
      expect(screen.getByRole("textbox", { name: /Key columns/ })).toHaveAttribute(
        "placeholder",
        column,
      );
    },
  );

  it("shows the header in the example request only while repeats are skipped", async () => {
    statusMock.mockResolvedValue(status());
    show({ skipRepeatedDeliveries: true });
    await group();
    expect(screen.getByRole("group", { name: "Example request" })).toHaveTextContent(
      '-H "Idempotency-Key: YOUR_UNIQUE_ID"',
    );
  });

  it("says before a switch to replace that the settings go, even with no row stored", async () => {
    statusMock.mockResolvedValue(status({}, 0));
    show({ rowKey, skipRepeatedDeliveries: true });
    fireEvent.click(await button("Replace all rows instead"));
    await button("Confirm change of sync mode");
    expect(section()).toHaveTextContent(
      "Replace all rows? The row key is removed and repeated deliveries are no longer skipped.",
    );
    expect(switchMock).not.toHaveBeenCalled();
  });
});
