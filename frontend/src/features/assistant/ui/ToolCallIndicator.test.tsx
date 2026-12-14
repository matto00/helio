import { fireEvent, render, screen } from "@testing-library/react";

import { createNameIndex } from "../../../shared/resourceNames";
import { ToolCallIndicator } from "./ToolCallIndicator";
import type { ClaudeToolResultBlockDto, ClaudeToolUseBlockDto } from "../types";

const findToolUse: ClaudeToolUseBlockDto = {
  blockType: "tool_use",
  id: "tu-1",
  name: "find",
  input: { query: "revenue" },
};

const foundResult: ClaudeToolResultBlockDto = {
  blockType: "tool_result",
  toolUseId: "tu-1",
  content: JSON.stringify([
    { id: "d1", resourceType: "dashboard", name: "A", description: "" },
    { id: "d2", resourceType: "dashboard", name: "B", description: "" },
    { id: "d3", resourceType: "dashboard", name: "C", description: "" },
  ]),
  isError: false,
};

const noIndex = createNameIndex([]);

describe("ToolCallIndicator", () => {
  it("shows one plain sentence by default, with no input or result text in the DOM", () => {
    const { container } = render(
      <ToolCallIndicator toolUse={findToolUse} result={foundResult} index={noIndex} />,
    );
    expect(screen.getByText('Searched for "revenue" and found 3 matches')).toBeInTheDocument();
    expect(container.textContent).not.toContain("resourceType");
    expect(container.textContent).not.toContain("find(");
    expect(container.querySelector("pre")).toBeNull();
  });

  it("has a Details toggle wired with aria-expanded and aria-controls to a region that is unmounted when closed", () => {
    render(<ToolCallIndicator toolUse={findToolUse} result={foundResult} index={noIndex} />);
    const toggle = screen.getByRole("button", { name: /details/i });
    expect(toggle).toHaveAttribute("aria-expanded", "false");
    const controls = toggle.getAttribute("aria-controls");
    expect(controls).toBeTruthy();
    expect(document.getElementById(controls!)).toBeNull();

    fireEvent.click(toggle);
    expect(toggle).toHaveAttribute("aria-expanded", "true");
    const region = document.getElementById(controls!);
    expect(region).not.toBeNull();
    expect(region).toHaveTextContent("Input");
    expect(region).toHaveTextContent("Result");
    expect(region).toHaveTextContent('"query": "revenue"');
    expect(region).toHaveTextContent('"resourceType": "dashboard"');
  });

  it("describes each Details button by its step sentence and labels the Input and Result blocks", () => {
    render(<ToolCallIndicator toolUse={findToolUse} result={foundResult} index={noIndex} />);
    const toggle = screen.getByRole("button", { name: /details/i });
    const sentence = screen.getByText('Searched for "revenue" and found 3 matches');
    expect(sentence.id).toBeTruthy();
    expect(toggle).toHaveAttribute("aria-describedby", sentence.id);

    fireEvent.click(toggle);
    const blocks = Array.from(document.querySelectorAll("pre"));
    expect(blocks).toHaveLength(2);
    expect(
      blocks.map(
        (pre) => document.getElementById(pre.getAttribute("aria-labelledby")!)?.textContent,
      ),
    ).toEqual(["Input", "Result"]);
  });

  // jsdom does not turn Enter/Space into a click, so keyboard operation is guaranteed by the control being a native,
  // focusable <button type="button"> (the real key presses are asserted in e2e).
  it("is a native focusable button, so Enter and Space operate it", () => {
    render(<ToolCallIndicator toolUse={findToolUse} result={foundResult} index={noIndex} />);
    const toggle = screen.getByRole("button", { name: /details/i });
    expect(toggle.tagName).toBe("BUTTON");
    expect(toggle).toHaveAttribute("type", "button");
    expect(toggle).not.toHaveAttribute("tabindex", "-1");
    toggle.focus();
    expect(toggle).toHaveFocus();
    fireEvent.click(toggle);
    fireEvent.click(toggle);
    expect(toggle).toHaveAttribute("aria-expanded", "false");
  });

  it("never shows a secret in the default view or in Details", () => {
    const toolUse: ClaudeToolUseBlockDto = {
      blockType: "tool_use",
      id: "tu-2",
      name: "test_connection",
      input: {
        type: "sql",
        config: { host: "db.internal.example", user: "admin", password: "hunter2" },
      },
    };
    const result: ClaudeToolResultBlockDto = {
      blockType: "tool_result",
      toolUseId: "tu-2",
      content: JSON.stringify({ ok: true }),
      isError: false,
    };
    const { container } = render(
      <ToolCallIndicator toolUse={toolUse} result={result} index={noIndex} />,
    );
    expect(container.textContent).not.toContain("hunter2");
    expect(container.textContent).not.toContain("db.internal.example");
    fireEvent.click(screen.getByRole("button", { name: /details/i }));
    expect(container.textContent).not.toContain("hunter2");
    expect(container.textContent).toContain("***");
  });

  it("renders an isError result with error-intent styling and a failed sentence", () => {
    const errorResult: ClaudeToolResultBlockDto = {
      blockType: "tool_result",
      toolUseId: "tu-1",
      content: "Resource not found",
      isError: true,
    };
    const { container } = render(
      <ToolCallIndicator toolUse={findToolUse} result={errorResult} index={noIndex} />,
    );
    expect(container.querySelector(".tool-call-indicator--error")).toBeInTheDocument();
    expect(screen.getByText(/^Couldn't search/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /details/i }));
    expect(screen.getByText("Resource not found")).toBeInTheDocument();
  });

  it("renders a distinct cut-short treatment for a tool_use with no paired result, Details shows input only", () => {
    const { container } = render(
      <ToolCallIndicator toolUse={findToolUse} result={null} index={noIndex} />,
    );
    expect(container.querySelector(".tool-call-indicator--cut-short")).toBeInTheDocument();
    expect(container.querySelector(".tool-call-indicator--error")).not.toBeInTheDocument();
    expect(screen.getByText(/cut short/i)).toBeInTheDocument();
    expect(screen.getByText('Started to search for "revenue"')).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /details/i }));
    expect(screen.getByText(/"query": "revenue"/)).toBeInTheDocument();
    expect(screen.queryByText("Result")).not.toBeInTheDocument();
  });

  it("does NOT render the cut-short treatment for a normally-resolved tool_use", () => {
    const { container } = render(
      <ToolCallIndicator toolUse={findToolUse} result={foundResult} index={noIndex} />,
    );
    expect(container.querySelector(".tool-call-indicator--cut-short")).not.toBeInTheDocument();
    expect(screen.queryByText(/cut short/i)).not.toBeInTheDocument();
  });

  it("renders a web_search server_tool_use paired with its web_search_tool_result", () => {
    render(
      <ToolCallIndicator
        toolUse={{
          blockType: "server_tool_use",
          id: "w1",
          name: "web_search",
          input: { query: "oslo weather" },
        }}
        result={{
          blockType: "web_search_tool_result",
          toolUseId: "w1",
          name: "web_search",
          result: [{ url: "u" }],
        }}
        index={noIndex}
      />,
    );
    expect(screen.getByText('Searched the web for "oslo weather"')).toBeInTheDocument();
  });

  it("names a looked-up object from the index", () => {
    const index = createNameIndex([{ id: "d1", kind: "dashboard", name: "Sales overview" }]);
    render(
      <ToolCallIndicator
        toolUse={{
          blockType: "tool_use",
          id: "t",
          name: "get_resource",
          input: { id: "d1", type: "dashboard" },
        }}
        result={{ blockType: "tool_result", toolUseId: "t", content: "{}", isError: false }}
        index={index}
      />,
    );
    expect(screen.getByText("Looked up the Sales overview dashboard")).toBeInTheDocument();
  });
});
