import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import {
  PATCH_SET,
  STORAGE_KEY_FOR,
  apiError,
  field,
  mockedHttpClient,
  renderDialog,
  resetDialogEnvironment,
  submitAndReceive,
  type,
} from "../test/RefinementDialogFixtures";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn() },
}));

beforeEach(resetDialogEnvironment);

describe("RefinementDialog presentation (HEL-2032)", () => {
  it("is the shared BottomSheet at size md, named Refine with AI, and no drawer exists", () => {
    renderDialog();
    const dialog = screen.getByRole("dialog", { name: "Refine with AI" });
    expect(dialog).toHaveClass("ui-modal--md", "bottom-sheet");
    expect(dialog).not.toHaveClass("ui-modal--full");
    expect(document.querySelector(".refinement-drawer")).toBeNull();
    expect(document.querySelector("aside")).toBeNull();
  });

  it("does not show the dialog when open=false", () => {
    renderDialog({ startOpen: false });
    expect(screen.queryByRole("dialog", { name: "Refine with AI" })).not.toBeInTheDocument();
    // The dialog is mounted on every dashboard while closed: its form must not be in the DOM then (hel1756 reads the first
    // `form` of the page for the appearance popover, and a hidden form is a stray tab-order/AT target).
    expect(document.querySelector("form")).toBeNull();
    expect(document.querySelector(".refinement-dialog__description")).toBeNull();
  });

  it("names the field by its visible label (no aria-label override)", () => {
    renderDialog();
    expect(field()).not.toHaveAttribute("aria-label");
    expect(screen.getByText("Describe a change")).toBeInTheDocument();
  });

  it("renders form, then status region, then result, then error, in that DOM order", async () => {
    mockedHttpClient.post.mockResolvedValueOnce({
      data: { patchSet: PATCH_SET, conversationId: "conv-1" },
    });
    renderDialog();
    type("first");
    fireEvent.click(screen.getByRole("button", { name: "Propose changes" }));
    await screen.findByRole("button", { name: "Review & apply" });
    mockedHttpClient.post.mockRejectedValueOnce(apiError(500, { message: "Boom", kind: null }));
    type("second");
    fireEvent.click(screen.getByRole("button", { name: "Send" }));
    const alert = await screen.findByRole("alert");

    const form = field().closest("form") as HTMLElement;
    const status = screen.getByRole("status");
    const thread = screen.getByLabelText("Conversation");
    const follows = (a: Node, b: Node) =>
      Boolean(a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING);
    expect(follows(form, status)).toBe(true);
    expect(follows(status, thread)).toBe(true);
    expect(follows(thread, alert)).toBe(true);
  });
});

describe("RefinementDialog states", () => {
  it("pending: spinner and label inside a disabled submit, the status region says so, the field is disabled", async () => {
    let resolvePost: (value: { data: unknown }) => void = () => {};
    mockedHttpClient.post.mockReturnValueOnce(
      new Promise((resolve) => {
        resolvePost = resolve;
      }),
    );
    renderDialog();
    type("Make that a bar chart");
    fireEvent.click(screen.getByRole("button", { name: "Propose changes" }));

    const submit = await screen.findByRole("button", { name: /Composing your patch set/ });
    expect(submit).toBeDisabled();
    expect(submit.querySelector(".ui-spinner")).not.toBeNull();
    expect(screen.getByRole("status")).toHaveTextContent("Composing your patch set…");
    expect(field()).toBeDisabled();
    expect(field().value).toBe("Make that a bar chart");
    expect(screen.queryByRole("button", { name: "Review & apply" })).not.toBeInTheDocument();

    resolvePost({ data: { patchSet: PATCH_SET, conversationId: "conv-1" } });
    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("Patch set ready."));
  });

  it("sends target={kind:dashboard,id} and appends the completed turn to the thread, staying open", async () => {
    renderDialog();
    await submitAndReceive("Make that a bar chart");
    expect(mockedHttpClient.post).toHaveBeenCalledWith("/api/refinements", {
      target: { kind: "dashboard", id: "dash-1" },
      message: "Make that a bar chart",
      conversationId: undefined,
    });
    expect(screen.getByText("Make that a bar chart")).toBeInTheDocument();
    expect(screen.getByText("Change chart type")).toBeInTheDocument();
    expect(screen.queryByTestId("review-route")).not.toBeInTheDocument();
    expect(field().value).toBe("");
    expect(field()).not.toBeDisabled();
    expect(screen.getByRole("button", { name: "Send" })).toBeInTheDocument();
    expect(window.sessionStorage.getItem(STORAGE_KEY_FOR("dash-1"))).toBe("conv-1");
  });

  it("error keeps the message in the field and Review & apply stays visible when a patch set exists", async () => {
    renderDialog();
    await submitAndReceive("first");
    mockedHttpClient.post.mockRejectedValueOnce(apiError(500, { message: "Boom", kind: null }));
    type("second");
    fireEvent.click(screen.getByRole("button", { name: "Send" }));
    expect(await screen.findByText("Boom")).toBeInTheDocument();
    expect(field().value).toBe("second");
    expect(screen.getByRole("button", { name: "Review & apply" })).toBeInTheDocument();
  });

  it("the banner retry re-sends the last message: a SECOND POST with the same body", async () => {
    mockedHttpClient.post.mockRejectedValueOnce(apiError(500, { message: "Boom", kind: null }));
    mockedHttpClient.post.mockResolvedValueOnce({
      data: { patchSet: PATCH_SET, conversationId: "conv-1" },
    });
    renderDialog();
    type("Change it");
    fireEvent.click(screen.getByRole("button", { name: "Propose changes" }));
    const banner = await screen.findByRole("alert");
    fireEvent.click(within(banner).getByRole("button", { name: /retry/i }));

    await waitFor(() => expect(mockedHttpClient.post).toHaveBeenCalledTimes(2));
    expect(mockedHttpClient.post.mock.calls[1]).toEqual(mockedHttpClient.post.mock.calls[0]);
    await screen.findByRole("button", { name: "Review & apply" });
  });

  it("InvalidProposal: hint, no retry, and edit-and-submit works", async () => {
    mockedHttpClient.post.mockRejectedValueOnce(
      apiError(422, { message: "Model output was invalid twice.", kind: "InvalidProposal" }),
    );
    renderDialog();
    type("Change it");
    fireEvent.click(screen.getByRole("button", { name: "Propose changes" }));
    const banner = await screen.findByRole("alert");
    expect(banner).toHaveTextContent("Model output was invalid twice.");
    expect(screen.getByText("Try refining your message with more specific detail.")).toBeVisible();
    expect(within(banner).queryByRole("button", { name: /retry/i })).not.toBeInTheDocument();
    expect(screen.queryByTestId("review-route")).not.toBeInTheDocument();

    expect(field()).not.toBeDisabled();
    mockedHttpClient.post.mockResolvedValueOnce({
      data: { patchSet: PATCH_SET, conversationId: "conv-1" },
    });
    type("Change it more specifically");
    fireEvent.click(screen.getByRole("button", { name: "Propose changes" }));
    await screen.findByRole("button", { name: "Review & apply" });
    expect(mockedHttpClient.post).toHaveBeenCalledTimes(2);
    expect(mockedHttpClient.post.mock.calls[1][1]).toMatchObject({
      message: "Change it more specifically",
    });
  });

  it.each([
    [403, "TIER_FORBIDDEN", "Chat access is limited during this rollout."],
    [429, "CHAT_LIMIT_REACHED", "Daily chat message limit reached (50 messages)."],
  ])(
    "%i %s: the server's message inline, no retry, no navigation (HEL-1205)",
    async (status, code, message) => {
      mockedHttpClient.post.mockRejectedValueOnce(apiError(status, { code, message }));
      renderDialog();
      type("Change it");
      fireEvent.click(screen.getByRole("button", { name: "Propose changes" }));
      const banner = await screen.findByRole("alert");
      expect(banner).toHaveTextContent(message);
      expect(within(banner).queryByRole("button", { name: /retry/i })).not.toBeInTheDocument();
      expect(screen.queryByTestId("review-route")).not.toBeInTheDocument();
    },
  );

  // HEL-2089 GUARD (not a red): the drawer shows the server's second-person refusal verbatim, with the hint. It pins the client
  // half of the seam only; the server half is the backend specs' equality with this same fixture file.
  describe.each(["restHost", "sqlHost", "sqlTls"])(
    "InvalidProposal refusal text %s (HEL-2089)",
    (key) => {
      const text = (
        JSON.parse(
          readFileSync(
            resolve(
              __dirname,
              "../../../../../shared-test-fixtures/refinement-refusal/user-texts.json",
            ),
            "utf8",
          ),
        ) as Record<string, string>
      )[key];

      it("renders verbatim with the Try refining hint", async () => {
        mockedHttpClient.post.mockRejectedValueOnce(
          apiError(422, { message: text, kind: "InvalidProposal" }),
        );
        renderDialog();
        type("Add a pipeline from my data");
        fireEvent.click(screen.getByRole("button", { name: "Propose changes" }));
        const banner = await screen.findByRole("alert");
        expect(banner).toHaveTextContent(text);
        expect(
          screen.getByText("Try refining your message with more specific detail."),
        ).toBeVisible();
      });
    },
  );

  it("ModelFailure offers retry", async () => {
    mockedHttpClient.post.mockRejectedValueOnce(
      apiError(502, { message: "upstream", kind: "ModelFailure" }),
    );
    renderDialog();
    type("Change it");
    fireEvent.click(screen.getByRole("button", { name: "Propose changes" }));
    const banner = await screen.findByRole("alert");
    expect(banner).toHaveTextContent("The AI model had trouble responding. Please try again.");
    expect(within(banner).getByRole("button", { name: /retry/i })).toBeInTheDocument();
  });

  it("BudgetExceeded offers Start a new conversation (no retry), which clears the thread", async () => {
    renderDialog();
    await submitAndReceive("first");
    mockedHttpClient.post.mockRejectedValueOnce(
      apiError(422, { message: "budget", kind: "BudgetExceeded" }),
    );
    type("second");
    fireEvent.click(screen.getByRole("button", { name: "Send" }));
    const banner = await screen.findByRole("alert");
    expect(within(banner).queryByRole("button", { name: /retry/i })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Start a new conversation" }));
    await waitFor(() => expect(screen.queryByText("Change chart type")).not.toBeInTheDocument());
    expect(window.sessionStorage.getItem(STORAGE_KEY_FOR("dash-1"))).toBeNull();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Propose changes" })).toBeInTheDocument();
  });
});
