// HEL-1875 -- both AI step editors say once that each row's result is AI-generated.
import { render, screen } from "@testing-library/react";

import { AI_STEP_RESULT_NOTE } from "../../../../shared/ui/AiNotice";
import { AnalyzeWithAiConfig } from "./AnalyzeWithAiConfig";
import { GenerateTextConfig } from "./GenerateTextConfig";

const noteMatcher = (text: string) => text.includes(AI_STEP_RESULT_NOTE);

describe("AI step editors AI disclosure", () => {
  it("Analyze with AI shows the note once, keeping the cost sentence", () => {
    render(
      <AnalyzeWithAiConfig
        config={{ inputField: "", instruction: "", outputSchema: [] }}
        analyzeSchema={[{ name: "content", type: "string-body" }]}
        onChange={jest.fn()}
      />,
    );
    expect(
      screen.getAllByText((_, el) => el?.tagName === "P" && noteMatcher(el.textContent ?? "")),
    ).toHaveLength(1);
    expect(screen.getByText(/calls the AI model once per input row/)).toBeInTheDocument();
  });

  it("Generate text shows the note once", () => {
    render(
      <GenerateTextConfig
        config={{ inputField: "", instruction: "", outputField: "" }}
        analyzeSchema={[{ name: "content", type: "string-body" }]}
        onChange={jest.fn()}
      />,
    );
    expect(
      screen.getAllByText((_, el) => el?.tagName === "P" && noteMatcher(el.textContent ?? "")),
    ).toHaveLength(1);
  });
});
