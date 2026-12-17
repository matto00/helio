// HEL-1875 -- "Refine with AI" states once, at the top of the dialog body, that replies are AI-generated.
import { fireEvent, screen, waitFor } from "@testing-library/react";

import { AI_CONVERSATION_NOTICE } from "../../../shared/ui/AiNotice";
import {
  PATCH_SET,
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

describe("RefinementDialog AI disclosure", () => {
  it("shows the sentence once before any turn, ahead of the form", () => {
    renderDialog();
    const notice = screen.getByText(AI_CONVERSATION_NOTICE);
    expect(notice).toBeVisible();
    expect(screen.getAllByText(AI_CONVERSATION_NOTICE)).toHaveLength(1);
    const field = screen.getByLabelText("Describe a change");
    expect(notice.compareDocumentPosition(field) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("still shows it exactly once after several turns", async () => {
    renderDialog();
    await submitAndReceive("First change");
    for (const message of ["Second change", "Third change"]) {
      mockedHttpClient.post.mockResolvedValueOnce({
        data: { patchSet: PATCH_SET, conversationId: "conv-1" },
      });
      type(message);
      fireEvent.click(screen.getByRole("button", { name: "Send" }));
      await screen.findByText(message);
      await waitFor(() => expect(field()).not.toBeDisabled());
    }
    expect(screen.getAllByText("Third change")).toHaveLength(1);
    expect(screen.getAllByText(AI_CONVERSATION_NOTICE)).toHaveLength(1);
  });
});
