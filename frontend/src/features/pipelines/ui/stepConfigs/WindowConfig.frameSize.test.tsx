import { fireEvent, render, screen } from "@testing-library/react";
import { WindowConfig } from "./WindowConfig";
import type { WindowConfigValue } from "./WindowConfig";
import {
  sampleSchema,
  sampleColumns,
  emptyConfig,
  chooseSelectOption,
} from "../../test/WindowConfigFixtures";

describe("WindowConfig", () => {
  it("frame size input carries min 1 / max 1000, can be cleared, and ignores out-of-range or fractional values", () => {
    const onChange = jest.fn();
    const config: WindowConfigValue = { ...emptyConfig, function: "rolling_avg", frameSize: 7 };
    render(
      <WindowConfig
        config={config}
        analyzeSchema={sampleSchema}
        analyzeColumns={sampleColumns}
        onChange={onChange}
      />,
    );
    const input = screen.getByRole("spinbutton", { name: /frame size/i });
    expect(input).toHaveAttribute("min", "1");
    expect(input).toHaveAttribute("max", "1000");
    for (const value of ["0", "1001", "2.5", "-3"]) {
      fireEvent.change(input, { target: { value } });
    }
    expect(onChange).not.toHaveBeenCalled();
    fireEvent.change(input, { target: { value: "30" } });
    expect(onChange).toHaveBeenLastCalledWith({ ...config, frameSize: 30 });
    fireEvent.change(input, { target: { value: "" } });
    expect(onChange).toHaveBeenLastCalledWith({ ...config, frameSize: null });
  });

  it("choosing a frame unit patches it in", () => {
    const onChange = jest.fn();
    const config: WindowConfigValue = { ...emptyConfig, function: "rolling_avg", frameSize: 7 };
    render(
      <WindowConfig
        config={config}
        analyzeSchema={sampleSchema}
        analyzeColumns={sampleColumns}
        onChange={onChange}
      />,
    );
    chooseSelectOption("Frame unit", "days");
    expect(onChange).toHaveBeenCalledWith({ ...config, frameUnit: "days" });
  });
});
