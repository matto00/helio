import { fireEvent, screen } from "@testing-library/react";
import { TableRenderer } from "./TableRenderer";
import { renderWithStore } from "../../../../test/renderWithStore";

// HEL-448: `updateOutput` is the persistence write under test in several
// blocks below — mocked so no real HTTP call is attempted and every call's
// arguments can be asserted directly.
jest.mock("../../../pipelines/services/outputService", () => ({
  updateOutput: jest.fn(),
}));

// ── HEL-451 task 1/2/4: in-panel column filtering ───────────────────────
describe("TableRenderer — column filtering (HEL-451)", () => {
  // HEL-451 design D4d: both filter rows sit behind ONE toggle, collapsed
  // by default when no filter is already active. Expands it on first
  // access so every test below can keep addressing the inputs directly,
  // exactly as it did before the toggle existed.
  function expandFiltersIfCollapsed(): void {
    const toggle = screen.queryByRole("button", { name: /^Filters/ });
    if (toggle && toggle.getAttribute("aria-expanded") === "false") {
      fireEvent.click(toggle);
    }
  }

  function quickFilterInput(): HTMLElement {
    expandFiltersIfCollapsed();
    return screen.getByRole("textbox", { name: "Quick filter across all columns" });
  }

  function columnFilterInput(column: string): HTMLElement {
    expandFiltersIfCollapsed();
    return screen.getByRole("textbox", { name: `Filter column ${column}` });
  }

  it("typing in the quick filter narrows rows across all columns live", () => {
    renderWithStore(
      <TableRenderer
        outputId="p"
        paginationRows={[
          { a: "alice", b: "1" },
          { a: "bob", b: "2" },
        ]}
      />,
    );
    fireEvent.change(quickFilterInput(), { target: { value: "alice" } });
    expect(screen.getByText("alice")).toBeInTheDocument();
    expect(screen.queryByText("bob")).not.toBeInTheDocument();
  });

  it("clearing the quick filter restores all rows", () => {
    renderWithStore(
      <TableRenderer
        outputId="p"
        paginationRows={[
          { a: "alice", b: "1" },
          { a: "bob", b: "2" },
        ]}
      />,
    );
    fireEvent.change(quickFilterInput(), { target: { value: "alice" } });
    fireEvent.change(quickFilterInput(), { target: { value: "" } });
    expect(screen.getByText("alice")).toBeInTheDocument();
    expect(screen.getByText("bob")).toBeInTheDocument();
  });

  it("a per-column filter narrows on that column only", () => {
    renderWithStore(
      <TableRenderer
        outputId="p"
        paginationRows={[
          { a: "alice", b: "1" },
          { a: "bob", b: "1" },
        ]}
      />,
    );
    fireEvent.change(columnFilterInput("a"), { target: { value: "alice" } });
    expect(screen.getByText("alice")).toBeInTheDocument();
    expect(screen.queryByText("bob")).not.toBeInTheDocument();
  });

  it("multiple column filters AND together", () => {
    renderWithStore(
      <TableRenderer
        outputId="p"
        paginationRows={[
          { a: "alice", b: "1" },
          { a: "alice", b: "2" },
        ]}
      />,
    );
    fireEvent.change(columnFilterInput("a"), { target: { value: "alice" } });
    fireEvent.change(columnFilterInput("b"), { target: { value: "1" } });
    // Only one row satisfies BOTH terms.
    expect(screen.getAllByRole("row").filter((r) => r.closest("tbody"))).toHaveLength(1);
  });

  it("filtering composes with sort without either regressing", () => {
    renderWithStore(
      <TableRenderer
        outputId="p"
        paginationRows={[{ n: "3" }, { n: "1" }, { n: "20" }]}
        columnSort={{ key: "n", direction: "asc" }}
      />,
    );
    fireEvent.change(quickFilterInput(), { target: { value: "" } });
    const rows = screen.getAllByRole("row").filter((r) => r.closest("tbody"));
    expect(rows.map((r) => r.textContent)).toEqual(["1", "3", "20"]);

    fireEvent.change(columnFilterInput("n"), { target: { value: "2" } });
    const filteredRows = screen.getAllByRole("row").filter((r) => r.closest("tbody"));
    expect(filteredRows.map((r) => r.textContent)).toEqual(["20"]);
  });

  it("filtered empty state shows the shared empty pattern with a Clear-filters action", () => {
    renderWithStore(<TableRenderer outputId="p" paginationRows={[{ a: "alice" }]} />);
    fireEvent.change(quickFilterInput(), { target: { value: "nobody" } });
    expect(screen.getByText("No rows match your filter.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Clear filters" })).toBeInTheDocument();
  });

  it("Clear filters restores all rows", () => {
    renderWithStore(<TableRenderer outputId="p" paginationRows={[{ a: "alice" }]} />);
    fireEvent.change(quickFilterInput(), { target: { value: "nobody" } });
    fireEvent.click(screen.getByRole("button", { name: "Clear filters" }));
    expect(screen.getByText("alice")).toBeInTheDocument();
  });

  // Task 4.0a: the detail modal has no `onLoadMore` at all -- the sharpest
  // (truncated-empty) state renders the disclosure TEXT WITHOUT the
  // Load-more action, offering Clear filters alone. This state exists on
  // exactly ONE surface, which makes it the state nobody exercises by
  // accident -- REQUIRED direct test.
  it(
    "4.0a: truncated + filtered + empty with NO onLoadMore (the modal shape) offers Clear filters " +
      "alone, never an undefined-prop Load-more button",
    () => {
      renderWithStore(
        <TableRenderer outputId="p" paginationRows={[{ a: "alice" }]} rowsTruncated />,
      );
      fireEvent.change(quickFilterInput(), { target: { value: "nobody" } });
      // HEL-1027 design.md D10 (task 4.8) — collapsed to the same simple message every other
      // filtered-empty case uses; the "rows loaded so far... load more to widen the search"
      // wording is now false once filtering is server-side (D5).
      expect(screen.getByText("No rows match your filter.")).toBeInTheDocument();
      expect(screen.getByRole("button", { name: "Clear filters" })).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: /load more/i })).not.toBeInTheDocument();
    },
  );

  it("truncated + filtered + empty WITH onLoadMore offers BOTH Clear filters AND Load more", () => {
    renderWithStore(
      <TableRenderer
        outputId="p"
        paginationRows={[{ a: "alice" }]}
        rowsTruncated
        onLoadMore={jest.fn()}
      />,
    );
    fireEvent.change(quickFilterInput(), { target: { value: "nobody" } });
    expect(screen.getByRole("button", { name: "Clear filters" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /load more/i })).toBeInTheDocument();
  });

  // Task 4.2/4.1: a count is NEVER rendered bare when truncated.
  it("a truncated result count is always paired with its denominator (never a bare number)", () => {
    renderWithStore(
      <TableRenderer
        outputId="p"
        paginationRows={[{ a: "alice" }, { a: "bob" }]}
        rowsTruncated
        onLoadMore={jest.fn()}
      />,
    );
    fireEvent.change(quickFilterInput(), { target: { value: "alice" } });
    expect(screen.getByText("1 of 2 loaded rows match.")).toBeInTheDocument();
  });

  it("a non-truncated result count is unqualified -- a complete answer, no denominator", () => {
    renderWithStore(<TableRenderer outputId="p" paginationRows={[{ a: "alice" }, { a: "bob" }]} />);
    fireEvent.change(quickFilterInput(), { target: { value: "alice" } });
    expect(screen.getByText("1 result.")).toBeInTheDocument();
  });

  // Task 4.0f SUPERSESSION: with a filter active AND the set truncated,
  // exactly ONE loaded-scope message renders (the filter-scoped one, never
  // stacked with the plain sort note).
  it("4.0f SUPERSESSION: filtering + truncated renders exactly ONE loaded-scope message", () => {
    renderWithStore(
      <TableRenderer
        outputId="p"
        paginationRows={[{ a: "alice" }, { a: "bob" }]}
        rowsTruncated
        onLoadMore={jest.fn()}
      />,
    );
    fireEvent.change(quickFilterInput(), { target: { value: "alice" } });
    expect(screen.getByText("1 of 2 loaded rows match.")).toBeInTheDocument();
    expect(screen.queryByText("Sort covers only the loaded rows.")).not.toBeInTheDocument();
  });

  it("4.3: the disclosure disappears entirely when the set is not truncated and no filter is active", () => {
    renderWithStore(<TableRenderer outputId="p" paginationRows={[{ a: "alice" }]} />);
    expect(screen.queryByText(/loaded rows/)).not.toBeInTheDocument();
    expect(screen.queryByText(/rows? match/)).not.toBeInTheDocument();
  });

  // ── HEL-451 evaluation-1.md CR4 / task 2.3 — REOPENED: this exact
  // describe block previously had ZERO `rawRows` renders, even though 2.3
  // explicitly names the `rawRows` branch as where "BOTH of HEL-448's
  // ordering defects actually lived." Every assertion below renders
  // `rawRows`/`headers`, not `paginationRows`. ─────────────────────────────
  it("2.3 PROOF: on the rawRows branch, a filtered table stays sorted, and re-sorting does not restore filtered-out rows", () => {
    renderWithStore(
      <TableRenderer
        outputId="p"
        rawRows={[["3"], ["1"], ["20"]]}
        headers={["n"]}
        columnSort={{ key: "n", direction: "asc" }}
      />,
    );
    const rows = () => screen.getAllByRole("row").filter((r) => r.closest("tbody"));
    expect(rows().map((r) => r.textContent)).toEqual(["1", "3", "20"]);

    fireEvent.change(columnFilterInput("n"), { target: { value: "2" } });
    expect(rows().map((r) => r.textContent)).toEqual(["20"]);

    // Re-sort (toggle to descending) -- the filtered-out rows ("1", "3")
    // must NOT come back.
    const headerButton = screen
      .getAllByRole("columnheader")
      .filter((th) => !th.closest(".ui-data-grid__filter-row, .ui-data-grid__filter-toggle-row"))
      .map((th) => th.querySelector("button") as HTMLElement)[0];
    fireEvent.click(headerButton);
    expect(rows().map((r) => r.textContent)).toEqual(["20"]);
  });

  // ── HEL-451 evaluation-1.md CR4 / task 4.5 — REOPENED alongside 2.3: the
  // five-state disclosure matrix, on the `rawRows` branch. ─────────────────
  // HEL-1027 design.md D7 (task 5.1) — supersedes the former "4.5 rawRows: not filtering +
  // truncated -> the sort qualifier only" assertion: the qualifier is removed outright.
  it("HEL-1027 D7: rawRows, not filtering + truncated -> no loaded-scope text at all", () => {
    renderWithStore(
      <TableRenderer outputId="p" rawRows={[["1"], ["2"]]} headers={["n"]} rowsTruncated />,
    );
    expect(screen.queryByText("Sort covers only the loaded rows.")).not.toBeInTheDocument();
  });

  it("4.5 rawRows: filtering + not truncated + results -> an unqualified count", () => {
    renderWithStore(<TableRenderer outputId="p" rawRows={[["1"], ["2"]]} headers={["n"]} />);
    fireEvent.change(columnFilterInput("n"), { target: { value: "1" } });
    expect(screen.getByText("1 result.")).toBeInTheDocument();
  });

  it("4.5 rawRows: filtering + not truncated + empty -> the filtered-empty message + Clear filters", () => {
    renderWithStore(<TableRenderer outputId="p" rawRows={[["1"], ["2"]]} headers={["n"]} />);
    fireEvent.change(columnFilterInput("n"), { target: { value: "nope" } });
    expect(screen.getByText("No rows match your filter.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Clear filters" })).toBeInTheDocument();
  });

  it("4.5 rawRows: filtering + truncated + results -> a SCOPED count, never bare", () => {
    renderWithStore(
      <TableRenderer outputId="p" rawRows={[["1"], ["2"]]} headers={["n"]} rowsTruncated />,
    );
    fireEvent.change(columnFilterInput("n"), { target: { value: "1" } });
    expect(screen.getByText("1 of 2 loaded rows match.")).toBeInTheDocument();
  });

  it("4.5 rawRows: filtering + truncated + empty -> loaded-scope text + Clear filters (no onLoadMore on this branch -- see 4.0a)", () => {
    renderWithStore(
      <TableRenderer outputId="p" rawRows={[["1"], ["2"]]} headers={["n"]} rowsTruncated />,
    );
    fireEvent.change(columnFilterInput("n"), { target: { value: "nope" } });
    // HEL-1027 design.md D10 (task 4.8) — same collapse as the paginationRows case above.
    expect(screen.getByText("No rows match your filter.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Clear filters" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /load more/i })).not.toBeInTheDocument();
  });
});
