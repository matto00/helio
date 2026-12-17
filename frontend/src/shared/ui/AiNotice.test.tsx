// HEL-1875 -- the one shared AI-disclosure component: both variants are ordinary visible text in the accessibility tree.
import { render, screen } from "@testing-library/react";

import {
  AI_CONVERSATION_NOTICE,
  AI_GENERATED_LABEL,
  AI_STEP_RESULT_NOTE,
  AiNotice,
} from "./AiNotice";

describe("AiNotice", () => {
  it("the conversation variant is one visible paragraph of plain text naming AI and AI-generated", () => {
    render(<AiNotice variant="conversation" />);
    const el = screen.getByText(AI_CONVERSATION_NOTICE);
    expect(el.tagName).toBe("P");
    expect(el).toBeVisible();
    expect(el).not.toHaveAttribute("aria-hidden");
    expect(el).not.toHaveAttribute("title");
    expect(AI_CONVERSATION_NOTICE).toMatch(/\bAI\b/);
    expect(AI_CONVERSATION_NOTICE).toMatch(/AI-generated/);
  });

  it("the label variant is the short visible text, not hidden from assistive tech", () => {
    render(<AiNotice variant="label" />);
    const el = screen.getByText(AI_GENERATED_LABEL);
    expect(el).toBeVisible();
    expect(el).not.toHaveAttribute("aria-hidden");
    expect(AI_GENERATED_LABEL).toBe("AI-generated");
  });

  it("exports the AI step note as plain AI-generated wording", () => {
    expect(AI_STEP_RESULT_NOTE).toBe("Each row's result is AI-generated.");
  });
});
