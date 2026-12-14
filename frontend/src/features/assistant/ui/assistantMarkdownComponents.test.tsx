// HEL-2040 D4/D6 -- the a / img / table overrides rendered directly with props (react-markdown is mocked in jest, so the
// real renderer's use of them is asserted in e2e).
import { render, screen } from "@testing-library/react";

import { resolveMarkdownUrl } from "../../panels/ui/markdownUrls";
import { AssistantImage, AssistantLink, AssistantTable } from "./assistantMarkdownComponents";

jest.mock("../../../config/env", () => ({ API_BASE_URL: "https://api.test" }));

describe("AssistantLink", () => {
  it("renders an empty href (an unsafe scheme the URL rule blanked) as a span, not a link", () => {
    const { container } = render(<AssistantLink href="">label</AssistantLink>);
    expect(container.querySelector("a")).toBeNull();
    expect(container.querySelector("span")).toHaveTextContent("label");
  });

  it("renders an absent href as a span", () => {
    const { container } = render(<AssistantLink>label</AssistantLink>);
    expect(container.querySelector("a")).toBeNull();
  });

  it("opens an https link in a new tab with noopener noreferrer", () => {
    render(<AssistantLink href="https://example.com">b</AssistantLink>);
    const link = screen.getByRole("link", { name: "b" });
    expect(link).toHaveAttribute("href", "https://example.com");
    expect(link).toHaveAttribute("target", "_blank");
    expect(link.getAttribute("rel")).toContain("noopener");
    expect(link.getAttribute("rel")).toContain("noreferrer");
  });

  it("keeps a root-relative link in the same tab", () => {
    render(<AssistantLink href="/dashboards/1">in app</AssistantLink>);
    const link = screen.getByRole("link", { name: "in app" });
    expect(link).toHaveAttribute("href", "/dashboards/1");
    expect(link).not.toHaveAttribute("target");
    expect(link.getAttribute("rel")).toContain("noopener");
  });

  it("opens a helio upload ref, resolved to the API origin, in a new tab", () => {
    const href = resolveMarkdownUrl("helio://uploads/image/abc123");
    expect(href).toBe("https://api.test/api/uploads/image/abc123");
    render(<AssistantLink href={href}>upload</AssistantLink>);
    expect(screen.getByRole("link", { name: "upload" })).toHaveAttribute("target", "_blank");
  });
});

describe("AssistantImage", () => {
  it("shows the alt text and never an img", () => {
    const { container } = render(<AssistantImage src="https://example.com/x.png" alt="chart" />);
    expect(container.querySelector("img")).toBeNull();
    expect(container).toHaveTextContent("chart");
  });
});

describe("AssistantTable", () => {
  it("wraps the table in the horizontal scroller", () => {
    const { container } = render(
      <AssistantTable>
        <tbody>
          <tr>
            <td>cell</td>
          </tr>
        </tbody>
      </AssistantTable>,
    );
    const scroller = container.querySelector(".message-turn__table-scroll");
    expect(scroller).not.toBeNull();
    expect(scroller?.querySelector("table td")).toHaveTextContent("cell");
  });
});
