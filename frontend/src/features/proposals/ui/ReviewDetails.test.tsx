import { fireEvent, render, screen } from "@testing-library/react";

import { ReviewDetails } from "./ReviewDetails";

const RAW = { id: "0b6f7a3e-1c2d-4e5f-8a9b-0c1d2e3f4a5b", name: "Revenue", password: "hunter2" };

describe("ReviewDetails", () => {
  it("keeps the raw region out of the DOM while collapsed", () => {
    render(<ReviewDetails value={RAW} />);
    const toggle = screen.getByRole("button", { name: "Show details" });
    expect(toggle).toHaveAttribute("aria-expanded", "false");
    expect(document.body.textContent).not.toContain("0b6f7a3e");
    expect(document.querySelector("pre")).toBeNull();
    expect(toggle.getAttribute("aria-controls")).toBeTruthy();
  });

  it("is a native button, so Enter and Space activate it (keyboard is proven in the e2e spec)", () => {
    render(<ReviewDetails value={RAW} />);
    const toggle = screen.getByRole("button", { name: "Show details" });
    expect(toggle.tagName).toBe("BUTTON");
    expect(toggle).toHaveAttribute("type", "button");
  });

  it("opens and closes on click, links aria-controls to the region and shows ids", () => {
    render(<ReviewDetails value={RAW} />);
    fireEvent.click(screen.getByRole("button", { name: "Show details" }));
    const toggle = screen.getByRole("button", { name: "Hide details" });
    expect(toggle).toHaveAttribute("aria-expanded", "true");
    const region = document.getElementById(toggle.getAttribute("aria-controls") ?? "");
    expect(region).not.toBeNull();
    expect(region?.textContent).toContain("0b6f7a3e-1c2d-4e5f-8a9b-0c1d2e3f4a5b");
    fireEvent.click(toggle);
    expect(document.querySelector("pre")).toBeNull();
  });

  it("redacts secrets as *** in the expanded JSON", () => {
    render(<ReviewDetails value={RAW} />);
    fireEvent.click(screen.getByRole("button", { name: "Show details" }));
    expect(document.body.textContent).toContain('"password": "***"');
    expect(document.body.textContent).not.toContain("hunter2");
  });

  it("gives each toggle an accessible name from `label` while the visible text stays 'Show details'", () => {
    render(<ReviewDetails value={RAW} label="Show details for edit 2" />);
    const toggle = screen.getByRole("button", { name: "Show details for edit 2" });
    expect(toggle.textContent).toContain("Show details");
  });

  it("shows labelled Before and After blocks when given blocks", () => {
    render(
      <ReviewDetails
        blocks={[
          { label: "Before", value: { title: "Old" } },
          { label: "After", value: { title: "New" } },
        ]}
      />,
    );
    fireEvent.click(screen.getByRole("button", { name: "Show details" }));
    expect(screen.getByText("Before")).toBeInTheDocument();
    expect(screen.getByText("After")).toBeInTheDocument();
    expect(document.body.textContent).toContain('"title": "Old"');
  });
});
