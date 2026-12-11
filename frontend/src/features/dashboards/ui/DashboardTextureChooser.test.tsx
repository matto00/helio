import { fireEvent, render, screen } from "@testing-library/react";

import { DashboardTextureChooser } from "./DashboardBackgroundKindPicker";

// HEL-2029 D7: the texture chooser is a radiogroup of swatches whose tiles carry the texture the canvas CSS paints.

describe("DashboardTextureChooser", () => {
  it("renders one swatch per texture with a tile keyed by the texture, and checks the selected one", () => {
    const { container } = render(<DashboardTextureChooser texture="paper" onChange={jest.fn()} />);
    expect(screen.getByRole("radiogroup", { name: "Dashboard texture" })).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: "Paper" })).toHaveAttribute("aria-checked", "true");
    expect(screen.getByRole("radio", { name: "Grain" })).toHaveAttribute("aria-checked", "false");
    const tiles = Array.from(container.querySelectorAll(".dashboard-texture-swatch__tile"));
    expect(tiles.map((tile) => tile.getAttribute("data-texture"))).toEqual(["grain", "paper"]);
  });

  it("selects on click and moves with the arrow keys", () => {
    const onChange = jest.fn();
    render(<DashboardTextureChooser texture="grain" onChange={onChange} />);
    fireEvent.click(screen.getByRole("radio", { name: "Paper" }));
    expect(onChange).toHaveBeenLastCalledWith("paper");
    fireEvent.keyDown(screen.getByRole("radio", { name: "Grain" }), { key: "ArrowRight" });
    expect(onChange).toHaveBeenLastCalledWith("paper");
  });
});
