import { fireEvent, render, screen } from "@testing-library/react";
import { FormFieldControl } from "./FormFieldControl";
import { COUNTER_TALLY_CAPTION } from "./counterTallyCaption";
import type { DatasetFieldResponse } from "../../../sources/types/dataSource";
import type { FormFieldSpec } from "../../types/panel";
import type { FormFieldValue } from "./useFormPanelValues";
import { Harness } from "../../test/FormFieldControlHelpers";

describe("FormFieldControl", () => {
  it("unfit control is surfaced disabled with the issue as its description", () => {
    const field: FormFieldSpec = { sourceField: "flag", control: "text", label: "Flag" };
    render(
      <Harness field={field} issue="Control 'text' does not fit — fitting controls: checkbox" />,
    );
    expect(screen.getByLabelText("Flag")).toBeDisabled();
  });

  it("bad select options are surfaced disabled with the issue as its description", () => {
    const field: FormFieldSpec = { sourceField: "size", control: "select", label: "Size" };
    render(<Harness field={field} issue="Options must be a non-empty list" />);
    const control = screen.getByLabelText("Size");
    expect(control).toBeDisabled();
    expect(control).toHaveAccessibleDescription("Options must be a non-empty list");
  });

  // HEL-1788 design.md D4: the caption id is appended to, never replacing, the error/hint id.
  it("counter: tallyCaption is described alongside an existing error, not instead of it", () => {
    const field: FormFieldSpec = { sourceField: "delta", control: "counter", label: "Delta" };
    render(
      <FormFieldControl
        field={field}
        declared={{ name: "delta", type: "integer", required: false }}
        value="0"
        error="Something went wrong"
        onChange={() => {}}
        onBlur={() => {}}
        immediate
        onImmediateStep={() => {}}
        tallyCaption={COUNTER_TALLY_CAPTION}
      />,
    );
    const control = screen.getByRole("spinbutton", { name: "Delta" });
    expect(control).toHaveAccessibleDescription(`Something went wrong ${COUNTER_TALLY_CAPTION}`);
  });

  it("counter: tallyCaption is described alongside an existing hint", () => {
    const field: FormFieldSpec = {
      sourceField: "delta",
      control: "counter",
      label: "Delta",
      helpText: "Count widgets",
    };
    render(
      <FormFieldControl
        field={field}
        declared={{ name: "delta", type: "integer", required: false }}
        value="0"
        error={null}
        onChange={() => {}}
        onBlur={() => {}}
        immediate
        onImmediateStep={() => {}}
        tallyCaption={COUNTER_TALLY_CAPTION}
      />,
    );
    expect(screen.getByRole("spinbutton", { name: "Delta" })).toHaveAccessibleDescription(
      `Count widgets ${COUNTER_TALLY_CAPTION}`,
    );
  });

  // HEL-1818 design.md D2 — an external description id moves the error text out of the field.
  describe("errorDescriptionId", () => {
    const field: FormFieldSpec = { sourceField: "delta", control: "counter", label: "Delta" };
    function renderWith(error: string | null) {
      render(
        <>
          <p id="ext-alert" role="alert">
            {error}
          </p>
          <FormFieldControl
            field={field}
            declared={{ name: "delta", type: "integer", required: false }}
            value="0"
            error={error}
            onChange={() => {}}
            onBlur={() => {}}
            immediate
            onImmediateStep={() => {}}
            tallyCaption={COUNTER_TALLY_CAPTION}
            errorDescriptionId="ext-alert"
          />
        </>,
      );
      return screen.getByRole("spinbutton", { name: "Delta" });
    }

    it("with an error: renders no error paragraph, stays invalid, described by the external id then the caption", () => {
      const control = renderWith("Nope");
      expect(document.querySelector(".ui-form-field__error")).toBeNull();
      expect(control).toHaveAttribute("aria-invalid", "true");
      expect(control.getAttribute("aria-describedby")?.split(" ")[0]).toBe("ext-alert");
      expect(control).toHaveAccessibleDescription(`Nope ${COUNTER_TALLY_CAPTION}`);
    });

    it("without an error: unchanged (not invalid, only the caption describes it)", () => {
      const control = renderWith(null);
      expect(control).not.toHaveAttribute("aria-invalid");
      expect(control).toHaveAccessibleDescription(COUNTER_TALLY_CAPTION);
    });
  });
});

describe("FormFieldControl disabled prop (HEL-1587)", () => {
  const decl = (type: DatasetFieldResponse["type"]): DatasetFieldResponse => ({
    name: "f",
    type,
    required: false,
  });
  function renderDisabled(
    field: FormFieldSpec,
    declared: DatasetFieldResponse,
    value: FormFieldValue = "",
  ) {
    return render(
      <FormFieldControl
        field={field}
        declared={declared}
        value={value}
        error={null}
        onChange={() => {}}
        onBlur={() => {}}
        disabled
      />,
    );
  }

  it.each([
    ["text", "string"],
    ["textarea", "string"],
    ["number", "integer"],
    ["date", "timestamp"],
  ] as const)("disables a %s control", (control, type) => {
    const { container } = renderDisabled({ sourceField: "f", control, label: "L" }, decl(type));
    expect(container.querySelector("input, textarea")).toBeDisabled();
  });

  it("disables select, checkbox and file", () => {
    const sel = renderDisabled(
      { sourceField: "f", control: "select", label: "S", options: ["a"] },
      decl("string"),
    );
    expect(sel.container.querySelector("button")).toBeDisabled();
    sel.unmount();
    const chk = renderDisabled(
      { sourceField: "f", control: "checkbox", label: "C" },
      decl("boolean"),
      false,
    );
    expect(chk.container.querySelector("input")).toBeDisabled();
    chk.unmount();
    const file = renderDisabled(
      { sourceField: "f", control: "file", label: "F" },
      decl("binary-ref"),
      null,
    );
    expect(file.container.querySelector("input[type='file']")).toBeDisabled();
  });

  it("disables a counter's spinbutton and both step buttons, and ignores the keyboard", () => {
    const onChange = jest.fn();
    render(
      <FormFieldControl
        field={{ sourceField: "f", control: "counter", label: "Hits" }}
        declared={decl("integer")}
        value="0"
        error={null}
        onChange={onChange}
        onBlur={() => {}}
        disabled
      />,
    );
    expect(screen.getByRole("spinbutton", { name: "Hits" })).toHaveAttribute(
      "aria-disabled",
      "true",
    );
    expect(screen.getByRole("button", { name: /Increase Hits/ })).toBeDisabled();
    expect(screen.getByRole("button", { name: /Decrease Hits/ })).toBeDisabled();
    fireEvent.keyDown(screen.getByRole("spinbutton", { name: "Hits" }), { key: "ArrowUp" });
    expect(onChange).not.toHaveBeenCalled();
  });
});
