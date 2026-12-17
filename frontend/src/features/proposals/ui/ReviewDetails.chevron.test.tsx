import { fireEvent, render, screen } from "@testing-library/react";

import { ReviewDetails } from "./ReviewDetails";

// HEL-2043 D11: the "Show details" toggle shows the disclosure chevron the app's other disclosures use
// (ToolCallIndicator): right when closed, down when open, decorative.

describe("ReviewDetails chevron", () => {
  it("shows a decorative chevron that turns down when open", () => {
    render(<ReviewDetails value={{ a: 1 }} />);
    const toggle = screen.getByRole("button", { name: "Show details" });
    const closed = toggle.querySelector("svg");
    expect(closed).not.toBeNull();
    expect(closed).toHaveAttribute("aria-hidden", "true");
    expect(closed).toHaveClass("lucide-chevron-right");
    fireEvent.click(toggle);
    const open = screen.getByRole("button", { name: "Hide details" }).querySelector("svg");
    expect(open).toHaveClass("lucide-chevron-down");
  });
});
