import { fireEvent, render, screen } from "@testing-library/react";

import { GoogleSignInButton } from "./GoogleSignInButton";
import { useGoogleSignIn } from "./useGoogleSignIn";

jest.mock("./useGoogleSignIn", () => ({ useGoogleSignIn: jest.fn() }));

const mockedHook = jest.mocked(useGoogleSignIn);

// HEL-2161: the one shared Google button. Behaviour (start request, fallback, pending) lives in useGoogleSignIn and is
// covered by GoogleSignIn.test.tsx; this file pins what the component adds on top of the hook.
describe("GoogleSignInButton (HEL-2161)", () => {
  const start = jest.fn();

  beforeEach(() => {
    jest.clearAllMocks();
    mockedHook.mockReturnValue({ pending: false, start });
  });

  it("is a type=button whose accessible name is exactly 'Continue with Google'", () => {
    render(<GoogleSignInButton returnPath={null} />);
    const button = screen.getByRole("button", { name: "Continue with Google" });
    expect(button).toHaveAttribute("type", "button");
    expect(button).toHaveTextContent(/^Continue with Google$/);
  });

  it("hides the logo from assistive technology and renders no lone 'G' text", () => {
    const { container } = render(<GoogleSignInButton returnPath={null} />);
    const logo = container.querySelector(".google-signin-btn__logo");
    expect(logo).not.toBeNull();
    expect(logo).toHaveAttribute("aria-hidden", "true");
    expect(logo?.textContent).toBe("");
    expect(screen.queryByText("G")).toBeNull();
  });

  it("starts sign-in on click", () => {
    render(<GoogleSignInButton returnPath={null} />);
    fireEvent.click(screen.getByRole("button", { name: "Continue with Google" }));
    expect(start).toHaveBeenCalledTimes(1);
  });

  it("is disabled while the hook reports pending", () => {
    mockedHook.mockReturnValue({ pending: true, start });
    render(<GoogleSignInButton returnPath={null} />);
    const button = screen.getByRole("button", { name: "Continue with Google" });
    expect(button).toBeDisabled();
    fireEvent.click(button);
    expect(start).not.toHaveBeenCalled();
  });

  it("hands its returnPath to the hook (the deep link survives the OAuth round trip)", () => {
    render(<GoogleSignInButton returnPath="/pipelines/abc-123" />);
    expect(mockedHook).toHaveBeenCalledWith("/pipelines/abc-123");
  });
});
