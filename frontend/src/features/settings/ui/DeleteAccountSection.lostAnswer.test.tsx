// HEL-562: the answer to the deletion request never arrives, so the page cannot know whether the account is gone. Real
// store, real HTTP client and its 401 interceptor; only the transport is replaced.

import { act, screen } from "@testing-library/react";
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from "axios";

import { httpClient, setupAuthInterceptor } from "../../../services/httpClient";
import { store } from "../../../store/store";
import {
  DELETION_URL,
  confirmWith,
  mockHttp,
  openDialog,
  passwordAccount,
  renderSettings,
} from "../test/deleteAccountHarness";

const UNCONFIRMED = "We could not confirm that your account was deleted. Try again.";
const navigate = jest.fn();

type Answer = 200 | 401 | "none";
let readAnswer: Answer;
let postAnswer: Answer;

function answer(config: InternalAxiosRequestConfig, what: Answer) {
  if (what === "none")
    return Promise.reject(new AxiosError("Network Error", "ERR_NETWORK", config));
  const response = { status: what, data: passwordAccount, statusText: "", headers: {}, config };
  return what === 200
    ? Promise.resolve(response)
    : Promise.reject(new AxiosError("401", "ERR_BAD_REQUEST", config, {}, response));
}

const transport: AxiosAdapter = (config) => {
  if (config.url !== DELETION_URL) return new Promise(() => {});
  return answer(config, config.method === "post" ? postAnswer : readAnswer);
};

const settle = () => act(async () => new Promise((resolve) => setTimeout(resolve, 0)));

beforeAll(() => {
  setupAuthInterceptor(store.dispatch, navigate);
  // Only for the dialog element; the real client is used.
  mockHttp();
  jest.restoreAllMocks();
  httpClient.defaults.adapter = transport;
});

beforeEach(async () => {
  navigate.mockClear();
  readAnswer = 200;
  postAnswer = "none";
  renderSettings();
  await openDialog();
  await settle();
});

describe("Delete account, when no answer comes back", () => {
  it("does not claim that the account is still there, and signs out at the retry if it is gone", async () => {
    readAnswer = "none";
    await confirmWith("hunter2hunter2");
    await settle();

    expect(screen.getByRole("alert")).toHaveTextContent(UNCONFIRMED);
    expect(store.getState().auth.status).toBe("authenticated");

    readAnswer = postAnswer = 401;
    await confirmWith("hunter2hunter2");
    await settle();

    expect(navigate).toHaveBeenCalledWith("/login");
    expect(screen.getByTestId("where")).toHaveTextContent(/^\/login/);
  });

  it("goes to the sign-in page at once when the next read says that the session is gone", async () => {
    readAnswer = 401;
    await confirmWith("hunter2hunter2");
    await settle();

    expect(navigate).toHaveBeenCalledWith("/login");
    expect(screen.getByTestId("where")).toHaveTextContent(/^\/login/);
    expect(screen.queryByText(/your account (is|was)/i)).not.toBeInTheDocument();
  });
});
