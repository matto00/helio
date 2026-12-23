// HEL-2216 D7/D10: the frontend holds no rules, groups or defaults. A missing user, a missing `features` object and a missing key are
// all OFF. The seam fixtures always carry every key, so only this test catches "a missing key defaults to on".

import { screen } from "@testing-library/react";

import { renderWithStore } from "../../test/renderWithStore";
import type { User } from "../auth/types/user";
import { useFeature } from "./useFeature";

function Probe() {
  return <p>{useFeature("googleSheets") ? "on" : "off"}</p>;
}

const base: User = {
  id: "u1",
  email: "u1@example.test",
  displayName: null,
  avatarUrl: null,
  createdAt: "2026-01-01T00:00:00Z",
  tier: "free",
};

function renderFor(user: User | null) {
  renderWithStore(<Probe />, {
    auth: { status: user ? "authenticated" : "unauthenticated", currentUser: user },
  });
}

describe("useFeature", () => {
  it("is off with no signed-in user", () => {
    renderFor(null);
    expect(screen.getByText("off")).toBeInTheDocument();
  });

  it("is off for a user whose payload has no features object (an older backend)", () => {
    renderFor(base);
    expect(screen.getByText("off")).toBeInTheDocument();
  });

  it("is off for a user with an empty features object (a flag the backend did not send)", () => {
    renderFor({ ...base, features: {} });
    expect(screen.getByText("off")).toBeInTheDocument();
  });

  it("is off when the flag is false and on only when it is exactly true", () => {
    renderFor({ ...base, features: { googleSheets: false } });
    expect(screen.getByText("off")).toBeInTheDocument();
  });

  it("is on when the backend sends true", () => {
    renderFor({ ...base, features: { googleSheets: true } });
    expect(screen.getByText("on")).toBeInTheDocument();
  });

  it("does not read another flag's answer", () => {
    renderFor({ ...base, features: { somethingElse: true } });
    expect(screen.getByText("off")).toBeInTheDocument();
  });
});
