import { fireEvent, render, screen } from "@testing-library/react";

import { GoogleSignInButton, GoogleSignInError } from "./GoogleSignInButton";

// HEL-2161: the one shared Google button. Behaviour (start request, fallback, pending, the 429 message) lives in
// useGoogleSignIn and is covered by GoogleSignIn.test.tsx; this file pins what the components add on top of the hook
// result a page passes in. The return-path wiring is pinned through the real pages in GoogleSignInButton.pages.test.tsx.
describe("GoogleSignInButton (HEL-2161)", () => {
  const start = jest.fn();

  beforeEach(() => jest.clearAllMocks());

  it("is a type=button whose accessible name is exactly 'Continue with Google'", () => {
    render(<GoogleSignInButton google={{ pending: false, start }} />);
    const button = screen.getByRole("button", { name: "Continue with Google" });
    expect(button).toHaveAttribute("type", "button");
    expect(button).toHaveTextContent(/^Continue with Google$/);
  });

  it("hides the logo from assistive technology and renders no lone 'G' text", () => {
    const { container } = render(<GoogleSignInButton google={{ pending: false, start }} />);
    const logo = container.querySelector(".google-signin-btn__logo");
    expect(logo).not.toBeNull();
    expect(logo).toHaveAttribute("aria-hidden", "true");
    expect(logo?.textContent).toBe("");
    expect(screen.queryByText("G")).toBeNull();
  });

  it("starts sign-in on click", () => {
    render(<GoogleSignInButton google={{ pending: false, start }} />);
    fireEvent.click(screen.getByRole("button", { name: "Continue with Google" }));
    expect(start).toHaveBeenCalledTimes(1);
  });

  it("is disabled while the hook reports pending", () => {
    render(<GoogleSignInButton google={{ pending: true, start }} />);
    const button = screen.getByRole("button", { name: "Continue with Google" });
    expect(button).toBeDisabled();
    fireEvent.click(button);
    expect(start).not.toHaveBeenCalled();
  });
});

describe("GoogleSignInError (HEL-837)", () => {
  it("shows the message in a role=alert block", () => {
    render(<GoogleSignInError error="Too many sign-in attempts. Try again in 5 minutes." />);
    expect(screen.getByRole("alert")).toHaveTextContent(
      "Too many sign-in attempts. Try again in 5 minutes.",
    );
  });

  it("renders nothing without an error", () => {
    const { container } = render(<GoogleSignInError error={null} />);
    expect(container).toBeEmptyDOMElement();
  });
});
