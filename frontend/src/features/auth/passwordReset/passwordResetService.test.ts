// HEL-1716 seam: the web half of the password-reset wire. The bodies the real backend routes write are committed under
// `shared-test-fixtures/password-reset` (`PasswordResetSeamSpec` asserts the server writes exactly these); here the real
// service maps each one to its outcome, so a wording or code change on either side fails one of the two suites.

import { AxiosError, type AxiosResponse } from "axios";

import { httpClient } from "../../../services/httpClient";
import {
  confirmPasswordReset,
  getPasswordResetAvailability,
  requestPasswordReset,
} from "./passwordResetService";
import availabilityFalse from "../../../../../shared-test-fixtures/password-reset/availability-false.json";
import availabilityTrue from "../../../../../shared-test-fixtures/password-reset/availability-true.json";
import confirmExpired from "../../../../../shared-test-fixtures/password-reset/confirm-expired.json";
import confirmInvalid from "../../../../../shared-test-fixtures/password-reset/confirm-invalid.json";
import confirmReset from "../../../../../shared-test-fixtures/password-reset/confirm-reset.json";
import confirmUsed from "../../../../../shared-test-fixtures/password-reset/confirm-used.json";
import confirmWeak from "../../../../../shared-test-fixtures/password-reset/confirm-weak-password.json";
import requestAccepted from "../../../../../shared-test-fixtures/password-reset/request-accepted.json";
import requestInvalidEmail from "../../../../../shared-test-fixtures/password-reset/request-invalid-email.json";
import requestUnavailable from "../../../../../shared-test-fixtures/password-reset/request-unavailable.json";

interface Fixture {
  status: number;
  body: Record<string, unknown>;
}

function refuse(fixture: Fixture): AxiosError {
  return new AxiosError("refused", String(fixture.status), undefined, undefined, {
    status: fixture.status,
    data: fixture.body,
    headers: {},
  } as unknown as AxiosResponse);
}

describe("getPasswordResetAvailability", () => {
  afterEach(() => jest.restoreAllMocks());

  it.each([
    [true, availabilityTrue],
    [false, availabilityFalse],
  ] as const)("reads %s from its fixture", async (expected, fixture) => {
    jest.spyOn(httpClient, "get").mockResolvedValue({ status: 200, data: fixture.body });
    expect(await getPasswordResetAvailability()).toBe(expected);
    expect(httpClient.get).toHaveBeenCalledWith("/api/auth/password-reset/availability");
  });

  it("answers null when the check itself fails, so the page still offers the form", async () => {
    jest.spyOn(httpClient, "get").mockRejectedValue(new Error("offline"));
    expect(await getPasswordResetAvailability()).toBeNull();
  });
});

describe("requestPasswordReset", () => {
  afterEach(() => jest.restoreAllMocks());

  it("posts only the address and reports requested on the 202 fixture", async () => {
    jest.spyOn(httpClient, "post").mockResolvedValue({ status: 202, data: requestAccepted.body });
    expect(await requestPasswordReset("a@example.test")).toEqual({ kind: "requested" });
    expect(httpClient.post).toHaveBeenCalledWith("/api/auth/password-reset/request", {
      email: "a@example.test",
    });
  });

  it("maps the 503 fixture to unavailable with the server's message", async () => {
    jest.spyOn(httpClient, "post").mockRejectedValue(refuse(requestUnavailable));
    expect(await requestPasswordReset("a@example.test")).toEqual({
      kind: "unavailable",
      message: requestUnavailable.body.message,
    });
  });

  it("maps the 400 fixture to invalidEmail", async () => {
    jest.spyOn(httpClient, "post").mockRejectedValue(refuse(requestInvalidEmail));
    expect((await requestPasswordReset("nope")).kind).toBe("invalidEmail");
  });

  it("shows the server's message on a 429", async () => {
    const message = "Too many password reset requests from your network. Try again in 40 seconds.";
    jest.spyOn(httpClient, "post").mockRejectedValue(refuse({ status: 429, body: { message } }));
    expect(await requestPasswordReset("a@example.test")).toEqual({
      kind: "rateLimited",
      message,
    });
  });

  it("reports a network failure as failed, never as a request", async () => {
    jest.spyOn(httpClient, "post").mockRejectedValue(new Error("offline"));
    expect((await requestPasswordReset("a@example.test")).kind).toBe("failed");
  });
});

describe("confirmPasswordReset", () => {
  afterEach(() => jest.restoreAllMocks());

  it("posts the token and password and reports reset on the 200 fixture", async () => {
    jest.spyOn(httpClient, "post").mockResolvedValue({ status: 200, data: confirmReset.body });
    expect(await confirmPasswordReset("tok", "a-new-password")).toEqual({ kind: "reset" });
    expect(httpClient.post).toHaveBeenCalledWith("/api/auth/password-reset/confirm", {
      token: "tok",
      password: "a-new-password",
    });
  });

  it.each([
    ["expired", confirmExpired],
    ["used", confirmUsed],
    ["invalid", confirmInvalid],
  ] as const)("maps the %s fixture", async (kind, fixture) => {
    jest.spyOn(httpClient, "post").mockRejectedValue(refuse(fixture));
    expect(await confirmPasswordReset("tok", "a-new-password")).toEqual({
      kind,
      message: fixture.body.message,
    });
  });

  it("maps a coded-less 400 to weakPassword, keeping the link usable", async () => {
    jest.spyOn(httpClient, "post").mockRejectedValue(refuse(confirmWeak));
    expect(await confirmPasswordReset("tok", "x".repeat(72))).toEqual({
      kind: "weakPassword",
      message: confirmWeak.body.message,
    });
  });

  it("reports a network failure as retryable, not as a refused link", async () => {
    jest.spyOn(httpClient, "post").mockRejectedValue(new Error("offline"));
    expect((await confirmPasswordReset("tok", "a-new-password")).kind).toBe("failed");
  });

  it("shows the server's message on a 429", async () => {
    const message = "Too many requests. Try again in 40 seconds.";
    jest.spyOn(httpClient, "post").mockRejectedValue(refuse({ status: 429, body: { message } }));
    expect(await confirmPasswordReset("tok", "a-new-password")).toEqual({
      kind: "failed",
      message,
    });
  });
});
