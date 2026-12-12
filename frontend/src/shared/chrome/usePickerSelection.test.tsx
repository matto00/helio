import { fireEvent, screen } from "@testing-library/react";

import { renderWithStore } from "../../test/renderWithStore";
import { usePickerSelection } from "./usePickerSelection";

function Probe({ pathname }: { pathname: string }) {
  const selection = usePickerSelection(pathname);
  return (
    <div>
      <span data-testid="create-action-label">{selection.createAction?.cta.label ?? "none"}</span>
      <button
        type="button"
        onClick={() => selection.createAction?.cta.onClick()}
        disabled={selection.createAction === null}
      >
        {selection.createAction?.cta.label ?? "no create action"}
      </button>
    </div>
  );
}

describe("usePickerSelection — chat create-action parity (HEL-789's surviving half)", () => {
  it("Assistant now has a create action ('New chat'), matching desktop's SidebarBody parity", () => {
    renderWithStore(<Probe pathname="/chat" />);
    expect(screen.getByTestId("create-action-label")).toHaveTextContent("New chat");
  });

  it("activating it dispatches the same startNewConversation action desktop's sidebar uses", () => {
    const { store } = renderWithStore(<Probe pathname="/chat" />, {
      assistantConversations: {
        selectedConversationId: "existing-1",
        items: [{ id: "existing-1", title: "Existing" } as never],
      },
    });
    fireEvent.click(screen.getByRole("button", { name: "New chat" }));
    // `startNewConversation` flips `startingNewConversation` — the same
    // effect `SidebarBody`'s inline dispatch has.
    expect(store.getState().assistantConversations.startingNewConversation).toBe(true);
  });
});

// HEL-2077: the pipelines picker (phone sheet and desktop breadcrumb) lists every pipeline the list carries, shared ones
// included, and subtitles a shared one "Shared".
function PipelineProbe() {
  const selection = usePickerSelection("/pipelines/vw");
  return (
    <div>
      <span data-testid="active-name">{selection.activeItemName ?? "none"}</span>
      <ul>
        {selection.items.map((item) => (
          <li key={item.id}>{`${item.name}|${item.subtitle ?? ""}`}</li>
        ))}
      </ul>
    </div>
  );
}

describe("usePickerSelection — shared pipelines (HEL-2077)", () => {
  const item = (id: string, name: string, accessRole: "owner" | "viewer", ownerId: string) => ({
    id,
    name,
    accessRole,
    ownerId,
    roots: [],
    lastRunStatus: null,
    lastRunAt: null,
    lastRunRowCount: null,
  });

  it("names a shared pipeline in the breadcrumb and subtitles it Shared, leaving an owned one unmarked", () => {
    renderWithStore(<PipelineProbe />, {
      auth: { status: "authenticated", currentUser: { id: "me" } },
      pipelines: {
        status: "succeeded",
        items: [item("own", "Mine", "owner", "me"), item("vw", "Theirs", "viewer", "other")],
      },
    } as never);
    expect(screen.getByTestId("active-name")).toHaveTextContent("Theirs");
    expect(screen.getByText("Theirs|Shared")).toBeInTheDocument();
    expect(screen.getByText("Mine|")).toBeInTheDocument();
  });
});
