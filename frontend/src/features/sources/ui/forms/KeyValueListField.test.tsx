// HEL-1717 task 4.9: KeyValueListField keeps its "only the last value is used" hint when no `rowError`
// is passed (source forms unchanged), and uses `rowError` instead when given.

import { fireEvent, render, screen } from "@testing-library/react";

import { KeyValueListField } from "./KeyValueListField";

const dup = [
  { key: "X-A", value: "1" },
  { key: "X-A", value: "2" },
];

describe("KeyValueListField duplicate handling", () => {
  it("without rowError still shows the old duplicate hint on each duplicate row (guard, green before the change)", () => {
    render(<KeyValueListField label="Headers" entries={dup} onChange={jest.fn()} />);
    const alerts = screen.getAllByRole("alert");
    expect(alerts).toHaveLength(2);
    alerts.forEach((a) => expect(a).toHaveTextContent(/only the last value is used/));
  });

  it("without rowError keeps the non-blocking duplicate hint in the warning class (guard)", () => {
    render(<KeyValueListField label="Headers" entries={dup} onChange={jest.fn()} />);
    screen.getAllByRole("alert").forEach((a) => {
      expect(a).toHaveClass("key-value-list-field__duplicate");
      expect(a).not.toHaveClass("key-value-list-field__error");
    });
  });

  it("with rowError, renders the message in the error class and points the name input's aria-describedby at it", () => {
    render(
      <KeyValueListField
        label="Headers"
        entries={dup}
        onChange={jest.fn()}
        rowError={(_e, i) => (i === 1 ? "Refused." : null)}
      />,
    );
    const alert = screen.getByRole("alert");
    expect(alert).toHaveClass("key-value-list-field__error");
    expect(alert).not.toHaveClass("key-value-list-field__duplicate");
    const names = screen.getAllByLabelText("Headers name");
    expect(alert.id).not.toBe("");
    expect(names[1]).toHaveAttribute("aria-describedby", alert.id);
    expect(names[0]).not.toHaveAttribute("aria-describedby");
  });

  it("with rowError, replaces the built-in hint with the caller's message and marks the name invalid", () => {
    const rowError = jest.fn((_entry, index: number) =>
      index === 1 ? "Refused: duplicate." : null,
    );
    render(
      <KeyValueListField label="Headers" entries={dup} onChange={jest.fn()} rowError={rowError} />,
    );
    expect(screen.getAllByRole("alert")).toHaveLength(1);
    expect(screen.getByRole("alert")).toHaveTextContent("Refused: duplicate.");
    expect(screen.queryByText(/only the last value is used/)).not.toBeInTheDocument();
    const names = screen.getAllByLabelText("Headers name");
    expect(names[0]).toHaveAttribute("aria-invalid", "false");
    expect(names[1]).toHaveAttribute("aria-invalid", "true");
    expect(rowError).toHaveBeenCalledWith(dup[1], 1, dup);
  });

  it("still edits through onChange when rowError is given", () => {
    const onChange = jest.fn();
    render(
      <KeyValueListField
        label="Headers"
        entries={[dup[0]]}
        onChange={onChange}
        rowError={() => null}
      />,
    );
    fireEvent.change(screen.getByLabelText("Headers value"), { target: { value: "9" } });
    expect(onChange).toHaveBeenCalledWith([{ key: "X-A", value: "9" }]);
  });
});
