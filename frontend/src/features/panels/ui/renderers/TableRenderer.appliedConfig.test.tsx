import { StrictMode } from "react";
import { fireEvent, screen } from "@testing-library/react";
import { TableRenderer } from "./TableRenderer";
import { renderWithStore } from "../../../../test/renderWithStore";

// HEL-2043 (evaluation-8 CR1/CR2): a saved sort, filter or pin set that arrives AFTER mount (an apply's or an Undo's re-read of the
// Output) is adopted per field, never written back, and never resets what the reader has.
jest.mock("../../../pipelines/services/outputService", () => ({ updateOutput: jest.fn() }));
const { updateOutput } = jest.requireMock<{ updateOutput: jest.Mock }>(
  "../../../pipelines/services/outputService",
);

const ROWS = [
  { region: "east", amount: "500" },
  { region: "west", amount: "575" },
  { region: "west", amount: "640" },
];
const ME = { auth: { currentUser: { id: "me" } as never } };

function amounts(): string[] {
  return screen
    .getAllByRole("row")
    .filter((row) => row.closest("tbody") != null)
    .map((row) => row.querySelectorAll("td")[1]?.textContent ?? "");
}
function sortButton(key: string): HTMLElement {
  return document.querySelector(`th[title="${key}"] .sortable-th__btn`) as HTMLElement;
}
function quickInput(): HTMLElement {
  const toggle = screen.queryByRole("button", { name: /^Filters/ });
  if (toggle && toggle.getAttribute("aria-expanded") === "false") fireEvent.click(toggle);
  return screen.getByRole("textbox", { name: "Quick filter across all columns" });
}
function view(props: Record<string, unknown> = {}) {
  return (
    <TableRenderer
      outputId="o1"
      ownerId="me"
      paginationRows={ROWS}
      columnOrder={["region", "amount"]}
      {...props}
    />
  );
}

beforeEach(() => updateOutput.mockReset().mockResolvedValue(undefined));
afterEach(() => jest.useRealTimers());

describe("a saved config that arrives after mount", () => {
  it("adopts a new sort, tells the parent (which requests the rows), and sends nothing", () => {
    jest.useFakeTimers();
    const onSortChange = jest.fn();
    const { rerender } = renderWithStore(view(), ME);
    expect(amounts()).toEqual(["500", "575", "640"]);
    rerender(view({ columnSort: { key: "amount", direction: "desc" }, refreshSeq: 1 }));
    expect(amounts()).toEqual(["640", "575", "500"]);
    rerender(
      view({ onSortChange, columnSort: { key: "amount", direction: "asc" }, refreshSeq: 2 }),
    );
    expect(onSortChange).toHaveBeenCalledWith("amount", "asc");
    jest.advanceTimersByTime(5000);
    expect(updateOutput).not.toHaveBeenCalled();
  });

  it("adopts a new filter, tells the parent, and sends nothing", () => {
    jest.useFakeTimers();
    const onFilterChange = jest.fn();
    const { rerender } = renderWithStore(view({ onFilterChange }), ME);
    rerender(view({ onFilterChange, columnFilters: { quick: "640" }, refreshSeq: 1 }));
    expect(amounts()).toEqual(["640"]);
    expect(onFilterChange).toHaveBeenCalledWith({ quick: "640" });
    jest.advanceTimersByTime(5000);
    expect(updateOutput).not.toHaveBeenCalled();
  });

  it("adopts new pins together with a new column order and writes nothing (CR1)", () => {
    jest.useFakeTimers();
    const { rerender } = renderWithStore(view({ pinnedColumns: ["region"] }), ME);
    rerender(
      view({
        columnOrder: ["amount", "region"],
        pinnedColumns: ["amount", "region"],
        refreshSeq: 1,
      }),
    );
    expect(screen.getByRole("button", { name: "Unpin column amount" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Unpin column region" })).toBeInTheDocument();
    jest.advanceTimersByTime(5000);
    expect(updateOutput).not.toHaveBeenCalled();
  });

  it("a reorder that arrives by refresh never writes pins, even with the pins unchanged", () => {
    const { rerender } = renderWithStore(view({ pinnedColumns: ["region"] }), ME);
    rerender(
      view({
        columnOrder: ["amount", "region"],
        pinnedColumns: ["region"],
        refreshSeq: 1,
      }),
    );
    expect(updateOutput).not.toHaveBeenCalled();
  });

  it("the reader's own reorder still persists pins (no refresh flag)", () => {
    const { rerender } = renderWithStore(view({ pinnedColumns: ["region"] }), ME);
    rerender(view({ columnOrder: ["amount", "region"], pinnedColumns: ["region"] }));
    expect(updateOutput).toHaveBeenCalledWith("o1", { config: { pinnedColumns: ["amount"] } });
  });

  it("sends nothing and resets nothing under StrictMode", () => {
    jest.useFakeTimers();
    const { rerender } = renderWithStore(
      <StrictMode>{view({ pinnedColumns: ["region"] })}</StrictMode>,
      ME,
    );
    rerender(
      <StrictMode>
        {view({
          pinnedColumns: ["region"],
          columnSort: { key: "amount", direction: "desc" },
          refreshSeq: 1,
        })}
      </StrictMode>,
    );
    expect(amounts()).toEqual(["640", "575", "500"]);
    jest.advanceTimersByTime(5000);
    expect(updateOutput).not.toHaveBeenCalled();
  });

  it("a viewer who cannot write adopts the same way", () => {
    const { rerender } = renderWithStore(view({ ownerId: "other" }), ME);
    rerender(
      view({ ownerId: "other", columnSort: { key: "amount", direction: "desc" }, refreshSeq: 1 }),
    );
    expect(amounts()).toEqual(["640", "575", "500"]);
    expect(updateOutput).not.toHaveBeenCalled();
  });
});

describe("a re-read that changes nothing the reader sees", () => {
  it("keeps the reader's own sort and sends nothing, however the saved object is rebuilt", () => {
    jest.useFakeTimers();
    const { rerender } = renderWithStore(
      view({ columnSort: { key: "amount", direction: "asc" } }),
      ME,
    );
    fireEvent.click(sortButton("amount"));
    const mine = amounts();
    updateOutput.mockClear();
    jest.advanceTimersByTime(500);
    updateOutput.mockClear();
    rerender(view({ columnSort: { key: "amount", direction: "asc" }, refreshSeq: 1 }));
    expect(amounts()).toEqual(mine);
    jest.advanceTimersByTime(5000);
    expect(updateOutput).not.toHaveBeenCalled();
  });

  it("keeps a filter being typed when only the sort changed", () => {
    jest.useFakeTimers();
    const { rerender } = renderWithStore(view(), ME);
    fireEvent.change(quickInput(), { target: { value: "west" } });
    expect(amounts()).toEqual(["575", "640"]);
    rerender(view({ columnSort: { key: "amount", direction: "desc" }, refreshSeq: 1 }));
    expect(amounts()).toEqual(["640", "575"]);
    jest.advanceTimersByTime(500);
    expect(updateOutput).toHaveBeenCalledWith("o1", {
      config: { columnFilters: { quick: "west" } },
    });
    expect(updateOutput).toHaveBeenCalledTimes(1);
  });
});

describe("pending local writes when the applied value arrives", () => {
  it("the applied sort wins: the pending sort write is dropped, also on unmount", () => {
    jest.useFakeTimers();
    const { rerender, unmount } = renderWithStore(view(), ME);
    fireEvent.click(sortButton("amount"));
    rerender(view({ columnSort: { key: "region", direction: "desc" }, refreshSeq: 1 }));
    jest.advanceTimersByTime(500);
    unmount();
    expect(updateOutput).not.toHaveBeenCalled();
  });

  it("an unrelated pending filter write is kept when only the sort was applied", () => {
    jest.useFakeTimers();
    const { rerender, unmount } = renderWithStore(view(), ME);
    fireEvent.change(quickInput(), { target: { value: "west" } });
    rerender(view({ columnSort: { key: "amount", direction: "desc" }, refreshSeq: 1 }));
    unmount();
    expect(updateOutput).toHaveBeenCalledTimes(1);
    expect(updateOutput).toHaveBeenCalledWith("o1", {
      config: { columnFilters: { quick: "west" } },
    });
  });
});
