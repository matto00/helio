import { fireEvent, render, screen } from "@testing-library/react";
import { useState } from "react";

import { TileRadioGroup } from "./TileRadioGroup";

const options = [
  { value: "a", label: "Alpha", icon: <svg data-testid="icon-a" /> },
  { value: "b", label: "Beta", icon: <svg data-testid="icon-b" /> },
  { value: "c", label: "Gamma", icon: <svg data-testid="icon-c" /> },
];

function Harness({ initial = "a" }: { initial?: string }) {
  const [value, setValue] = useState(initial);
  return <TileRadioGroup label="Pick" options={options} value={value} onChange={setValue} />;
}

describe("TileRadioGroup", () => {
  it("is a named radiogroup with exactly one checked radio and a roving tabindex", () => {
    render(<Harness initial="b" />);
    expect(screen.getByRole("radiogroup", { name: "Pick" })).toBeInTheDocument();
    const radios = screen.getAllByRole("radio");
    expect(radios.map((r) => r.getAttribute("aria-checked"))).toEqual(["false", "true", "false"]);
    expect(radios.map((r) => r.getAttribute("tabindex"))).toEqual(["-1", "0", "-1"]);
  });

  it("makes the first tile the tab stop when the value matches no option, so the group stays reachable", () => {
    render(<Harness initial="gone" />);
    const radios = screen.getAllByRole("radio");
    expect(radios.map((r) => r.getAttribute("tabindex"))).toEqual(["0", "-1", "-1"]);
    expect(radios.map((r) => r.getAttribute("aria-checked"))).toEqual(["false", "false", "false"]);
  });

  it("names each tile by its label and hides the icon from assistive tech", () => {
    render(<Harness />);
    expect(screen.getByRole("radio", { name: "Beta" })).toBeInTheDocument();
    expect(screen.getByTestId("icon-b").parentElement).toHaveAttribute("aria-hidden", "true");
  });

  it("arrow keys move, select and focus, wrapping at both ends", () => {
    render(<Harness />);
    fireEvent.keyDown(screen.getByRole("radio", { name: "Alpha" }), { key: "ArrowRight" });
    expect(screen.getByRole("radio", { name: "Beta" })).toHaveAttribute("aria-checked", "true");
    expect(screen.getByRole("radio", { name: "Beta" })).toHaveFocus();
    fireEvent.keyDown(screen.getByRole("radio", { name: "Beta" }), { key: "ArrowLeft" });
    fireEvent.keyDown(screen.getByRole("radio", { name: "Alpha" }), { key: "ArrowLeft" });
    expect(screen.getByRole("radio", { name: "Gamma" })).toHaveAttribute("aria-checked", "true");
    expect(screen.getByRole("radio", { name: "Gamma" })).toHaveFocus();
  });

  it("click selects", () => {
    render(<Harness />);
    fireEvent.click(screen.getByRole("radio", { name: "Gamma" }));
    expect(screen.getByRole("radio", { name: "Gamma" })).toHaveAttribute("aria-checked", "true");
  });
});
