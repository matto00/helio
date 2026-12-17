// HEL-1859 D4: the shared referrer hook. It must set the meta before any child effect (so a page's own request effects
// already carry no Referer) and restore the previous policy on leave.
import { useEffect } from "react";
import { render } from "@testing-library/react";

import { useNoReferrer } from "./useNoReferrer";

const meta = () => document.head.querySelector<HTMLMetaElement>('meta[name="referrer"]');

function Page({ seen }: { seen: string[] }) {
  useNoReferrer();
  return <Child seen={seen} />;
}
function Child({ seen }: { seen: string[] }) {
  useEffect(() => {
    seen.push(meta()?.content ?? "none");
  }, [seen]);
  return null;
}

afterEach(() => meta()?.remove());

describe("useNoReferrer", () => {
  it("is already no-referrer when a child's effect runs, and restores the previous policy", () => {
    const m = document.createElement("meta");
    m.name = "referrer";
    m.content = "strict-origin";
    document.head.append(m);
    const seen: string[] = [];
    const { unmount } = render(<Page seen={seen} />);
    expect(seen).toEqual(["no-referrer"]);
    unmount();
    expect(meta()?.content).toBe("strict-origin");
  });

  it("creates the meta when absent and removes it on leave", () => {
    const seen: string[] = [];
    const { unmount } = render(<Page seen={seen} />);
    expect(seen).toEqual(["no-referrer"]);
    unmount();
    expect(meta()).toBeNull();
  });
});
