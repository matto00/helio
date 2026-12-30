// HEL-2275: the Connectors page after a provider sends the browser back.

import { configureStore } from "@reduxjs/toolkit";
import { render, screen } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, useLocation } from "react-router-dom";

import fixture from "../../../../../shared-test-fixtures/connectors/authorization-code.json";
import { useAppSelector } from "../../../hooks/reduxHooks";
import { authReducer } from "../../auth/state/authSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import { providerRedirectTarget } from "../providerRedirect";
import { SIGN_IN_TEXT, useSignInReturn } from "../hooks/useSignInReturn";
import { signedInAuth } from "./signedInAuth.testSupport";

function Page() {
  useSignInReturn();
  const toasts = useAppSelector((state) => state.toasts.items);
  return (
    <>
      {toasts.map((toast) => (
        <p key={toast.id}>{toast.message}</p>
      ))}
      <output>{useLocation().search}</output>
    </>
  );
}

const at = (search: string) =>
  render(
    <Provider
      store={configureStore({
        reducer: { auth: authReducer, toasts: toastsReducer },
        preloadedState: { auth: signedInAuth() },
      })}
    >
      <MemoryRouter initialEntries={[`/connectors${search}`]}>
        <Page />
      </MemoryRouter>
    </Provider>,
  );

describe("the sign-in status on the Connectors page", () => {
  it.each(fixture.statuses)("shows a fixed text for %s and drops the parameter", (status) => {
    at(`?signIn=${status}&other=1`);
    expect(SIGN_IN_TEXT[status]).toBeDefined();
    expect(screen.getByText(SIGN_IN_TEXT[status].message)).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("?other=1");
  });

  it("shows one general text for any other value, never the value", () => {
    at("?signIn=%3Cscript%3E");
    expect(screen.getByText("The sign-in did not finish. Try again.")).toBeInTheDocument();
    expect(screen.queryByText(/script/)).not.toBeInTheDocument();
  });
});

describe("where a sign-in may send the browser", () => {
  it.each([
    ["https://auth.vendor.example/a?x=1", "https://auth.vendor.example/a?x=1"],
    ["http://auth.vendor.example/a", null],
    ["javascript:alert(1)", null],
    ["data:text/html,x", null],
    ["not a url", null],
  ])("%s", (url, expected) => {
    expect(providerRedirectTarget(url)).toBe(expected);
  });
});
