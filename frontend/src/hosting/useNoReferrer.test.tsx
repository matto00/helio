// HEL-1716: the shared hook that gives a token page its own `<meta name="referrer" content="no-referrer">` while mounted.

import { render } from "@testing-library/react";

import { useNoReferrer } from "./useNoReferrer";

function Page() {
  useNoReferrer();
  return null;
}

const meta = () => document.head.querySelector<HTMLMetaElement>('meta[name="referrer"]');

describe("useNoReferrer", () => {
  afterEach(() => meta()?.remove());

  it("adds the meta tag while mounted and removes it after", () => {
    const { unmount } = render(<Page />);
    expect(meta()?.content).toBe("no-referrer");
    unmount();
    expect(meta()).toBeNull();
  });

  it("restores a pre-existing policy on unmount", () => {
    const existing = document.createElement("meta");
    existing.name = "referrer";
    existing.content = "origin";
    document.head.append(existing);
    const { unmount } = render(<Page />);
    expect(meta()?.content).toBe("no-referrer");
    unmount();
    expect(meta()?.content).toBe("origin");
  });
});
