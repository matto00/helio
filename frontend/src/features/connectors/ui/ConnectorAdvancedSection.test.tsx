// HEL-1717 task 4.7: the Advanced disclosure of the Add/Edit connector modals.

import { fireEvent, render, screen } from "@testing-library/react";
import { useState } from "react";

import type { KeyValueEntry } from "../../sources/hooks/useRestSourceForm";
import { ConnectorAdvancedSection } from "./ConnectorAdvancedSection";

function Harness({
  initial = [],
  reservedName,
}: {
  initial?: KeyValueEntry[];
  reservedName?: string;
}) {
  const [entries, setEntries] = useState<KeyValueEntry[]>(initial);
  return (
    <ConnectorAdvancedSection entries={entries} onChange={setEntries} reservedName={reservedName} />
  );
}

const disclosure = () => screen.getByText(/^Advanced/).closest("details") as HTMLDetailsElement;

describe("ConnectorAdvancedSection", () => {
  it("is collapsed by default and uses the shared disclosure summary recipe", () => {
    render(<Harness />);
    const summary = screen.getByText("Advanced");
    expect(summary.tagName).toBe("SUMMARY");
    expect(summary).toHaveClass("disclosure-summary", "tap-expand-44");
    expect(disclosure().open).toBe(false);
  });

  it("opens from the summary and shows the hint and an Add header button", () => {
    render(<Harness />);
    fireEvent.click(screen.getByText("Advanced"));
    expect(disclosure().open).toBe(true);
    expect(
      screen.getByText(/Not secret: put credentials in the credential field/),
    ).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Add header" })).toBeInTheDocument();
  });

  it("keeps the summary a native, focusable, un-tabindexed summary so Enter and Space toggle it", () => {
    render(<Harness />);
    const summary = screen.getByText("Advanced");
    summary.focus();
    expect(summary).toHaveFocus();
    expect(summary).not.toHaveAttribute("tabindex", "-1");
  });

  it("shows the header count on the collapsed summary when there is at least one", () => {
    render(
      <Harness
        initial={[
          { key: "X-A", value: "1" },
          { key: "X-B", value: "2" },
        ]}
      />,
    );
    expect(screen.getByText("Advanced — 2 request headers")).toBeInTheDocument();
    expect(disclosure().open).toBe(false);
  });

  it("does not count blank rows", () => {
    render(<Harness initial={[{ key: "", value: "" }]} />);
    expect(screen.getByText("Advanced")).toBeInTheDocument();
  });

  it("adds a row, edits its name and value, and removes it", () => {
    render(<Harness />);
    fireEvent.click(screen.getByText("Advanced"));
    fireEvent.click(screen.getByRole("button", { name: "Add header" }));
    fireEvent.change(screen.getByLabelText("Request headers name"), {
      target: { value: "Content-Type" },
    });
    fireEvent.change(screen.getByLabelText("Request headers value"), {
      target: { value: "application/json" },
    });
    expect(screen.getByLabelText("Request headers name")).toHaveValue("Content-Type");
    expect(screen.getByLabelText("Request headers value")).toHaveValue("application/json");
    expect(screen.getByText("Advanced — 1 request header")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /Remove request headers row/i }));
    expect(screen.queryByLabelText("Request headers name")).not.toBeInTheDocument();
  });

  it("flags a case-insensitive duplicate as refused, on an invalid input, never as last-value-wins", () => {
    render(
      <Harness
        initial={[
          { key: "X-Team", value: "a" },
          { key: "x-team", value: "b" },
        ]}
      />,
    );
    fireEvent.click(screen.getByText(/^Advanced/));
    const alerts = screen.getAllByRole("alert");
    expect(alerts.length).toBeGreaterThan(0);
    alerts.forEach((a) => expect(a).not.toHaveTextContent(/last value/i));
    expect(alerts[0]).toHaveTextContent(/x-team/i);
    screen
      .getAllByLabelText("Request headers name")
      .forEach((el) => expect(el).toHaveAttribute("aria-invalid", "true"));
  });

  it("shows a blocking row error in the error colour class and ties it to the name input with aria-describedby", () => {
    render(<Harness initial={[{ key: "authorization", value: "x" }]} />);
    fireEvent.click(screen.getByText(/^Advanced/));
    const alert = screen.getByRole("alert");
    expect(alert).toHaveClass("key-value-list-field__error");
    expect(alert).not.toHaveClass("key-value-list-field__duplicate");
    expect(alert.id).not.toBe("");
    expect(screen.getByLabelText("Request headers name")).toHaveAttribute(
      "aria-describedby",
      alert.id,
    );
  });

  it("flags a reserved name and a header name that is the api_key name", () => {
    const { unmount } = render(<Harness initial={[{ key: "authorization", value: "Bearer x" }]} />);
    fireEvent.click(screen.getByText(/^Advanced/));
    expect(screen.getByRole("alert")).toHaveTextContent(/authorization/i);
    unmount();

    render(<Harness initial={[{ key: "X-Api-Key", value: "x" }]} reservedName="x-api-key" />);
    fireEvent.click(screen.getByText(/^Advanced/));
    expect(screen.getByRole("alert")).toHaveTextContent(/x-api-key/i);
  });

  it("shows no alert for a valid row", () => {
    render(<Harness initial={[{ key: "apollo-require-preflight", value: "true" }]} />);
    fireEvent.click(screen.getByText(/^Advanced/));
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });
});
