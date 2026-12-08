import { render, screen } from "@testing-library/react";

import { LegalLinks } from "./LegalLinks";

describe("LegalLinks", () => {
  it("links to the static privacy and terms pages with plain anchors", () => {
    render(<LegalLinks />);
    expect(screen.getByRole("link", { name: "Privacy" })).toHaveAttribute("href", "/privacy");
    expect(screen.getByRole("link", { name: "Terms" })).toHaveAttribute("href", "/terms");
  });
});
