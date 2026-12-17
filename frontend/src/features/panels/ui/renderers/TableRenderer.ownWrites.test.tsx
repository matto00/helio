import { act, fireEvent, screen } from "@testing-library/react";
import { TableRenderer } from "./TableRenderer";
import { renderWithStore } from "../../../../test/renderWithStore";
import { subscribeOutputRefresh } from "../../state/outputFreshness";

// HEL-2043 (cycle 9, follow-up to evaluation-8 CR2): "the saved value changed" must learn from this table's OWN writes. A refresh
// that brings back what the reader already saved changes nothing; a refresh that brings an applied value is adopted even when it
// equals what the table was mounted with. Each case for sort, filter and pins, the parent's onSortChange / onFilterChange checked.
jest.mock("../../../pipelines/services/outputService", () => ({ updateOutput: jest.fn() }));
const { updateOutput } = jest.requireMock<{ updateOutput: jest.Mock }>(
  "../../../pipelines/services/outputService",
);

const ROWS = [
  { region: "east", amount: "575" },
  { region: "west", amount: "500" },
  { region: "westerly", amount: "640" },
];
const ME = { auth: { currentUser: { id: "me" } as never } };
const onSortChange = jest.fn();
const onFilterChange = jest.fn();
const refreshed = jest.fn();
let unsubscribe: () => void;

function view(props: Record<string, unknown> = {}) {
  return (
    <TableRenderer
      outputId="o1"
      ownerId="me"
      paginationRows={ROWS}
      columnOrder={["region", "amount"]}
      onSortChange={onSortChange}
      onFilterChange={onFilterChange}
      {...props}
    />
  );
}
const col = (i: number) =>
  screen
    .getAllByRole("row")
    .filter((row) => row.closest("tbody") != null)
    .map((row) => row.querySelectorAll("td")[i]?.textContent ?? "");
const ariaSort = (key: string) =>
  document.querySelector(`th[title="${key}"]`)?.getAttribute("aria-sort");
const sortButton = (key: string) =>
  document.querySelector(`th[title="${key}"] .sortable-th__btn`) as HTMLElement;
const pinButton = (key: string) =>
  document.querySelector(`th[title="${key}"] .ui-data-grid__pin-toggle-btn`) as HTMLElement;
const pinned = (key: string) => pinButton(key).getAttribute("aria-pressed") === "true";
function quickInput(): HTMLElement {
  const toggle = screen.queryByRole("button", { name: /^Filters/ });
  if (toggle && toggle.getAttribute("aria-expanded") === "false") fireEvent.click(toggle);
  return screen.getByRole("textbox", { name: "Quick filter across all columns" });
}
const type = (v: string) => fireEvent.change(quickInput(), { target: { value: v } });
const settle = (ms = 300) =>
  act(async () => {
    jest.advanceTimersByTime(ms);
  });

beforeEach(() => {
  jest.useFakeTimers();
  updateOutput.mockReset().mockResolvedValue(undefined);
  onSortChange.mockReset();
  onFilterChange.mockReset();
  refreshed.mockReset();
  unsubscribe = subscribeOutputRefresh(refreshed);
});
afterEach(() => {
  unsubscribe();
  jest.useRealTimers();
});

describe("(a) a refresh that brings back what the reader already saved", () => {
  it("filter: typing 'west' inside its debounce survives a refresh that brings the saved 'we'", async () => {
    const { rerender } = renderWithStore(view(), ME);
    type("we");
    await settle();
    type("west");
    rerender(view({ columnFilters: { quick: "we" }, refreshSeq: 1 }));
    expect(col(0)).toEqual(["west", "westerly"].slice(0, 2));
    expect((quickInput() as HTMLInputElement).value).toBe("west");
    expect(onFilterChange).toHaveBeenLastCalledWith(expect.objectContaining({ quick: "west" }));
    updateOutput.mockClear();
    await settle();
    expect(updateOutput).toHaveBeenCalledWith("o1", {
      config: { columnFilters: { quick: "west" } },
    });
  });

  it("sort: desc pending survives a refresh that brings the saved asc", async () => {
    const { rerender } = renderWithStore(view(), ME);
    fireEvent.click(sortButton("amount"));
    await settle();
    fireEvent.click(sortButton("amount"));
    rerender(view({ columnSort: { key: "amount", direction: "asc" }, refreshSeq: 1 }));
    expect(ariaSort("amount")).toBe("descending");
    expect(onSortChange).toHaveBeenLastCalledWith("amount", "desc");
    updateOutput.mockClear();
    await settle();
    expect(updateOutput).toHaveBeenCalledWith("o1", {
      config: { columnSort: { key: "amount", direction: "desc" } },
    });
  });

  it("pins: a second pin inside its debounce survives a refresh that brings the saved first one", async () => {
    const { rerender } = renderWithStore(view(), ME);
    fireEvent.click(pinButton("region"));
    await settle();
    fireEvent.click(pinButton("amount"));
    rerender(view({ pinnedColumns: ["region"], refreshSeq: 1 }));
    expect(pinned("region") && pinned("amount")).toBe(true);
    updateOutput.mockClear();
    await settle();
    expect(updateOutput).toHaveBeenCalledWith("o1", {
      config: { pinnedColumns: ["region", "amount"] },
    });
  });
});

describe("(b) a refresh that brings the value the table was mounted with, after the reader saved another", () => {
  it("filter: the applied 'no filter' replaces the reader's saved filter", async () => {
    const { rerender } = renderWithStore(view(), ME);
    type("west");
    await settle();
    rerender(view({ refreshSeq: 1 }));
    expect(col(0)).toEqual(["east", "west", "westerly"]);
    expect(onFilterChange).toHaveBeenLastCalledWith(expect.objectContaining({}));
    updateOutput.mockClear();
    await settle(5000);
    expect(updateOutput).not.toHaveBeenCalled();
  });

  it("sort: the applied 'no sort' replaces the reader's saved sort", async () => {
    const { rerender } = renderWithStore(view(), ME);
    fireEvent.click(sortButton("amount"));
    await settle();
    expect(ariaSort("amount")).toBe("ascending");
    rerender(view({ refreshSeq: 1 }));
    expect(ariaSort("amount")).toBe("none");
    expect(onSortChange).toHaveBeenLastCalledWith("__helio_unsorted__", null);
    updateOutput.mockClear();
    await settle(5000);
    expect(updateOutput).not.toHaveBeenCalled();
  });

  it("pins: the applied 'no pins' replaces the reader's saved pin", async () => {
    const { rerender } = renderWithStore(view(), ME);
    fireEvent.click(pinButton("region"));
    await settle();
    rerender(view({ pinnedColumns: [], refreshSeq: 1 }));
    expect(pinned("region")).toBe(false);
    updateOutput.mockClear();
    await settle(5000);
    expect(updateOutput).not.toHaveBeenCalled();
  });

  it("a FAILED own write leaves the known value alone: the refresh bringing the mount value is unchanged", async () => {
    updateOutput.mockRejectedValue(new Error("403"));
    const { rerender } = renderWithStore(view(), ME);
    type("west");
    await settle();
    rerender(view({ refreshSeq: 1 }));
    expect(col(0)).toEqual(["west", "westerly"]);
  });
});

describe("an own write already in flight when the apply lands", () => {
  function inFlight() {
    let release: (ok: boolean) => void = () => undefined;
    updateOutput.mockImplementationOnce(
      () =>
        new Promise((resolve, reject) => {
          release = (ok) => (ok ? resolve(undefined) : reject(new Error("x")));
        }),
    );
    return (ok = true) => release(ok);
  }

  it("a refresh that brings the in-flight value, or the old one, is unchanged", async () => {
    const release = inFlight();
    const { rerender } = renderWithStore(view(), ME);
    type("west");
    await settle();
    type("westerly");
    rerender(view({ columnFilters: { quick: "west" }, refreshSeq: 1 }));
    expect(col(0)).toEqual(["westerly"]);
    rerender(view({ refreshSeq: 2 }));
    expect(col(0)).toEqual(["westerly"]);
    await act(async () => release());
    expect(refreshed).not.toHaveBeenCalled();
  });

  it("an applied value wins on screen; when the write settles the Output is read again and the screen follows the server", async () => {
    const release = inFlight();
    const { rerender } = renderWithStore(view(), ME);
    type("west");
    await settle();
    rerender(view({ columnFilters: { quick: "east" }, refreshSeq: 1 }));
    expect(col(0)).toEqual(["east"]);
    expect(onFilterChange).toHaveBeenLastCalledWith(expect.objectContaining({ quick: "east" }));
    await act(async () => release());
    expect(refreshed).toHaveBeenCalledTimes(1);
    // The server ended on the reader's write (it landed after the apply): the read-again brings it back.
    rerender(view({ columnFilters: { quick: "west" }, refreshSeq: 2 }));
    expect(col(0)).toEqual(["west", "westerly"]);
    expect(onFilterChange).toHaveBeenLastCalledWith(expect.objectContaining({ quick: "west" }));
  });

  it("when the server ended on the applied value the read-again changes nothing", async () => {
    const release = inFlight();
    const { rerender } = renderWithStore(view(), ME);
    type("west");
    await settle();
    rerender(view({ columnFilters: { quick: "east" }, refreshSeq: 1 }));
    await act(async () => release(false));
    expect(refreshed).toHaveBeenCalledTimes(1);
    onFilterChange.mockClear();
    rerender(view({ columnFilters: { quick: "east" }, refreshSeq: 2 }));
    expect(col(0)).toEqual(["east"]);
    expect(onFilterChange).not.toHaveBeenCalled();
  });
});

describe("the reader's own column reorder after a refresh", () => {
  it("still persists pins when the order changes without a new refresh", async () => {
    const { rerender } = renderWithStore(view({ pinnedColumns: ["region"] }), ME);
    rerender(
      view({
        columnOrder: ["amount", "region"],
        pinnedColumns: ["amount", "region"],
        refreshSeq: 1,
      }),
    );
    expect(updateOutput).not.toHaveBeenCalled();
    rerender(
      view({
        columnOrder: ["region", "amount"],
        pinnedColumns: ["amount", "region"],
        refreshSeq: 1,
      }),
    );
    expect(updateOutput).toHaveBeenCalledWith("o1", {
      config: { pinnedColumns: ["region", "amount"] },
    });
  });
});
