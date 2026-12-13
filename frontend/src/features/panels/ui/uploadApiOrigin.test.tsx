import { render, screen } from "@testing-library/react";

import { ImagePanel } from "./ImagePanel";
import { MarkdownPanel } from "./MarkdownPanel";
import { resolveMarkdownUrl } from "./markdownUrls";

// HEL-2104: in prod the SPA and the API are different origins, so an upload URL must target the API origin.
jest.mock("../../../config/env", () => ({
  ...jest.requireActual("../../../config/env"),
  API_BASE_URL: "https://api.example.test",
}));

const ID = "3f2b8c1e-5a47-4d1e-9c0a-7b6e2d1f4a90";
const API_URL = `https://api.example.test/api/uploads/image/${ID}`;

describe("ImagePanel upload URLs resolve against the API origin", () => {
  it("renders a root-relative upload path from the API origin", () => {
    const { container } = render(
      <ImagePanel imageUrl={`/api/uploads/image/${ID}`} imageFit={null} />,
    );
    expect(container.querySelector("img")).toHaveAttribute("src", API_URL);
  });

  it("renders a helio upload ref from the API origin", () => {
    const { container } = render(
      <ImagePanel imageUrl={`helio://uploads/image/${ID}`} imageFit={null} />,
    );
    expect(container.querySelector("img")).toHaveAttribute("src", API_URL);
  });
});

describe("markdown upload URLs resolve against the API origin", () => {
  it("resolveMarkdownUrl resolves a helio ref", () => {
    expect(resolveMarkdownUrl(`helio://uploads/image/${ID}`)).toBe(API_URL);
  });

  it("resolveMarkdownUrl resolves a literal uploads path", () => {
    expect(resolveMarkdownUrl(`/api/uploads/image/${ID}`)).toBe(API_URL);
  });

  it("a rendered MarkdownPanel shows the API-origin URL for both forms", () => {
    render(
      <MarkdownPanel
        content={`![a](helio://uploads/image/${ID})\n\n![b](/api/uploads/image/${ID})`}
      />,
    );
    const text = screen.getByTestId("markdown-content").textContent ?? "";
    expect(text).toContain(`![a](${API_URL})`);
    expect(text).toContain(`![b](${API_URL})`);
  });
});
