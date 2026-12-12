import { act, fireEvent, render, screen } from "@testing-library/react";
import { useState, type ComponentProps } from "react";

import { MovePicker } from "./MovePicker";

// HEL-2079: the picker manages keyboard focus for its whole life. The harness models what every surface does: the
// picker unmounts on pick, and the moved row re-renders (a new node) inside its new folder group; a collapsed folder
// hides its rows. `itemId` is passed through an untyped props object so these tests run, and fail on focus, against the
// pre-fix picker too.
const FOLDERS = [
  { id: "f1", name: "Raw" },
  { id: "f2", name: "Finance" },
];

type Placement = Record<string, string | null>;

interface HarnessProps {
  scopes?: number;
  collapsed?: string[];
  /** What the picker's `onPick` returns for this pick, given the placement setter (to model the slice rollback). */
  settle?: (put: (placement: Placement) => void) => Promise<void> | undefined;
  withMarkers?: boolean;
  /** Only the scope marker: no opener or folder markers, so the after-pick chain ends at the list root. */
  scopeOnly?: boolean;
  onOutsideKeyDown?: () => void;
}

function Scope({
  scopeIndex,
  collapsed,
  settle,
  withMarkers = true,
  scopeOnly = false,
  onOutsideKeyDown,
}: HarnessProps & { scopeIndex: number }) {
  const [placement, setPlacement] = useState<Placement>({ a: null });
  const [moving, setMoving] = useState<string | null>(null);
  const [cancelled, setCancelled] = useState(0);
  const rows = (folderId: string | null) =>
    Object.keys(placement)
      .filter((id) => placement[id] === folderId)
      .map((id) => (
        <li key={id}>
          <button
            type="button"
            aria-label={`Move ${id} (${scopeIndex})`}
            {...(withMarkers && !scopeOnly ? { "data-move-opener": id } : {})}
            onClick={() => setMoving(id)}
          >
            Move to
          </button>
          {moving === id && (
            <MovePicker
              {...({
                folders: FOLDERS,
                currentFolderId: placement[id],
                itemId: id,
                label: `Move ${id} to folder`,
                onPick: (folderId: string | null) => {
                  const before = placement;
                  setMoving(null);
                  setPlacement({ ...placement, [id]: folderId });
                  return settle?.((next) => setPlacement(next === before ? before : next));
                },
                onCancel: () => {
                  setMoving(null);
                  setCancelled((n) => n + 1);
                },
              } as ComponentProps<typeof MovePicker>)}
            />
          )}
        </li>
      ));
  return (
    <section
      aria-label={`scope ${scopeIndex}`}
      {...(withMarkers || scopeOnly ? { "data-move-scope": "" } : {})}
      onKeyDown={onOutsideKeyDown}
    >
      <span data-testid={`cancelled-${scopeIndex}`}>{cancelled}</span>
      {FOLDERS.map((folder) => (
        <div key={folder.id}>
          <button
            type="button"
            {...(withMarkers && !scopeOnly ? { "data-move-folder": folder.id } : {})}
            aria-expanded={!collapsed?.includes(folder.id)}
          >
            {folder.name} toggle {scopeIndex}
          </button>
          {!collapsed?.includes(folder.id) && <ul>{rows(folder.id)}</ul>}
        </div>
      ))}
      <ul>{rows(null)}</ul>
    </section>
  );
}

function Harness({ scopes = 1, ...rest }: HarnessProps) {
  return (
    <>
      {Array.from({ length: scopes }, (_, i) => (
        <Scope key={i} scopeIndex={i + 1} {...rest} />
      ))}
    </>
  );
}

function open(scopeIndex = 1) {
  fireEvent.click(screen.getByRole("button", { name: `Move a (${scopeIndex})` }));
}

function pick(name: string) {
  fireEvent.click(screen.getByRole("button", { name }));
}

function frames(count = 12) {
  act(() => {
    jest.advanceTimersByTime(20 * count);
  });
}

beforeEach(() => {
  jest.useFakeTimers();
  (document.activeElement as HTMLElement | null)?.blur();
});

afterEach(() => {
  jest.useRealTimers();
});

describe("MovePicker focus (HEL-2079)", () => {
  it("moves focus to its first enabled option on open, even when focus was on body", () => {
    render(<Harness />);
    expect(document.activeElement).toBe(document.body);
    open();
    // The unfiled item's own location is Unfiled, so the first enabled option is the first folder.
    expect(screen.getByRole("button", { name: "Raw" })).toHaveFocus();
  });

  it("skips the disabled current-folder option", () => {
    render(<Harness settle={() => undefined} />);
    open();
    pick("Raw");
    frames();
    // Now filed in Raw: re-open from its opener; Raw is the disabled current location.
    fireEvent.click(screen.getByRole("button", { name: "Move a (1)" }));
    expect(screen.getByRole("button", { name: "Finance" })).toHaveFocus();
  });

  it("Escape cancels, focuses the opener, and does not bubble", () => {
    const outside = jest.fn();
    render(<Harness onOutsideKeyDown={outside} />);
    open();
    const event = fireEvent.keyDown(screen.getByRole("group", { name: "Move a to folder" }), {
      key: "Escape",
    });
    expect(event).toBe(false); // preventDefault was called
    expect(outside).not.toHaveBeenCalled();
    expect(screen.getByTestId("cancelled-1")).toHaveTextContent("1");
    expect(screen.queryByRole("group")).toBeNull();
    expect(screen.getByRole("button", { name: "Move a (1)" })).toHaveFocus();
  });

  it("Cancel focuses the opener", () => {
    render(<Harness />);
    open();
    pick("Cancel");
    expect(screen.getByTestId("cancelled-1")).toHaveTextContent("1");
    expect(screen.getByRole("button", { name: "Move a (1)" })).toHaveFocus();
  });

  it("after a pick to a visible folder, focuses the moved item's opener in its new place", () => {
    render(<Harness />);
    open();
    pick("Finance");
    frames();
    const opener = screen.getByRole("button", { name: "Move a (1)" });
    expect(opener).toHaveFocus();
    expect(opener.closest("div")).toContainElement(
      screen.getByRole("button", { name: "Finance toggle 1" }),
    );
  });

  it("after a pick into a collapsed folder, focuses that folder's header toggle", () => {
    render(<Harness collapsed={["f2"]} />);
    open();
    pick("Finance");
    frames();
    expect(screen.getByRole("button", { name: "Finance toggle 1" })).toHaveFocus();
  });

  it("a failed move (the promise still resolves) ends on the opener in the original place", async () => {
    let resolve!: () => void;
    render(
      <Harness
        settle={(put) =>
          new Promise<void>((done) => {
            resolve = () => {
              put({ a: null });
              done();
            };
          })
        }
      />,
    );
    open();
    pick("Finance");
    frames();
    expect(screen.getByRole("button", { name: "Move a (1)" })).toHaveFocus();
    await act(async () => {
      resolve();
    });
    frames();
    const opener = screen.getByRole("button", { name: "Move a (1)" });
    expect(opener).toHaveFocus();
    expect(opener.closest("section > div")).toBeNull();
  });

  it("a failed move into a collapsed folder ends on the opener in the original place", async () => {
    let resolve!: () => void;
    render(
      <Harness
        collapsed={["f2"]}
        settle={(put) =>
          new Promise<void>((done) => {
            resolve = () => {
              put({ a: null });
              done();
            };
          })
        }
      />,
    );
    open();
    pick("Finance");
    frames();
    expect(screen.getByRole("button", { name: "Finance toggle 1" })).toHaveFocus();
    await act(async () => {
      resolve();
    });
    frames();
    expect(screen.getByRole("button", { name: "Move a (1)" })).toHaveFocus();
  });

  it("does not take focus from a control the user moved to before the move settled", async () => {
    let resolve!: () => void;
    render(
      <>
        <input aria-label="elsewhere" />
        <Harness
          settle={() =>
            new Promise<void>((done) => {
              resolve = done;
            })
          }
        />
      </>,
    );
    open();
    pick("Finance");
    frames();
    screen.getByRole("textbox", { name: "elsewhere" }).focus();
    await act(async () => {
      resolve();
    });
    frames();
    expect(screen.getByRole("textbox", { name: "elsewhere" })).toHaveFocus();
  });

  it("looks up the opener inside its own scope when two scopes show the same item", () => {
    render(<Harness scopes={2} />);
    open(2);
    pick("Finance");
    frames();
    expect(screen.getByRole("button", { name: "Move a (2)" })).toHaveFocus();
  });

  it("after a pick, falls back to the list root (never body) when no opener or header can be found", () => {
    render(<Harness scopeOnly />);
    open();
    pick("Finance");
    frames();
    const root = screen.getByRole("region", { name: "scope 1" });
    expect(document.activeElement).toBe(root);
    expect(root).toHaveAttribute("tabindex", "-1");
  });

  it("with no markers at all the picker still takes focus on open", () => {
    render(<Harness withMarkers={false} />);
    open();
    expect(document.activeElement).not.toBe(document.body);
  });
});
