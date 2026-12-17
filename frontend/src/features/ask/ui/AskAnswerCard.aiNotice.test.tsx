// HEL-1875 -- an Ask answer carries the short AI-generated label.
import { screen } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { AI_GENERATED_LABEL } from "../../../shared/ui/AiNotice";
import { AskAnswerCard } from "./AskAnswerCard";

jest.mock("../../panels/insight/InsightMarkdown", () => ({
  InsightMarkdown: ({ markdown }: { markdown: string }) => <p>{markdown}</p>,
}));

describe("AskAnswerCard AI disclosure", () => {
  it("shows the label once with the answer", () => {
    renderWithStore(
      <AskAnswerCard
        scope={{ kind: "output", id: "o-1" }}
        response={{
          answer: "Revenue is 10.",
          citations: [],
          citedOutputs: [],
          pin: null,
        }}
        onAnnounce={jest.fn()}
      />,
    );
    expect(screen.getByText("Revenue is 10.")).toBeInTheDocument();
    expect(screen.getAllByText(AI_GENERATED_LABEL)).toHaveLength(1);
    expect(screen.getByText(AI_GENERATED_LABEL)).toBeVisible();
  });
});
