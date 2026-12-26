// ConnectorCompletionPage tests (HEL-955 evaluation-1.md CR4): renders the credential field
// from the pending Connector's ACTUAL fetched auth shape (never a discarded chooser), submits
// only { token, credential }, and handles the missing-token / invalid-token / success states.

import { MemoryRouter, Route, Routes, useLocation, useNavigate } from "react-router-dom";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";

import * as connectorCompletionService from "../services/connectorCompletionService";
import { ConnectorCompletionPage } from "./ConnectorCompletionPage";
// HEL-1925 seam: the exact completion URL helio-mcp mints (asserted by helio-mcp's completionUrlSeam.test.ts).
import completionUrlFixture from "../../../../../shared-test-fixtures/connectors/completion-url.json";

jest.mock("../services/connectorCompletionService", () => ({
  completeConnector: jest.fn(),
  getPendingConnectorAuthShape: jest.fn(),
}));

const completeConnectorMock = jest.mocked(connectorCompletionService.completeConnector);
const getShapeMock = jest.mocked(connectorCompletionService.getPendingConnectorAuthShape);

function LocationProbe() {
  const location = useLocation();
  return (
    <output data-testid="location">
      {JSON.stringify({
        pathname: location.pathname,
        search: location.search,
        hash: location.hash,
      })}
    </output>
  );
}

function NavigateTo({ to }: { to: string }) {
  const navigate = useNavigate();
  return (
    <button type="button" onClick={() => navigate(to)}>
      go
    </button>
  );
}

function renderAt(path: string, navigateTo?: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/connectors/complete" element={<ConnectorCompletionPage />} />
      </Routes>
      <LocationProbe />
      {navigateTo ? <NavigateTo to={navigateTo} /> : null}
    </MemoryRouter>,
  );
}

function currentLocation(): { pathname: string; search: string; hash: string } {
  return JSON.parse(screen.getByTestId("location").textContent ?? "{}");
}

describe("ConnectorCompletionPage", () => {
  beforeEach(() => {
    jest.clearAllMocks();
  });

  it("renders 'This link is missing its completion token' with no token param, never calling the service", () => {
    renderAt("/connectors/complete");
    expect(screen.getByText(/missing its completion token/i)).toBeInTheDocument();
    expect(getShapeMock).not.toHaveBeenCalled();
  });

  it("names the address the credential will be sent to, tied to the field", async () => {
    const shape = { authType: "bearer", destination: "https://api.example.invalid:8443" };
    getShapeMock.mockResolvedValue(shape);
    renderAt("/connectors/complete#token=good-token");

    const field = await screen.findByLabelText(/Bearer token value/i);
    expect(
      screen.getByText("Helio will send this credential to https://api.example.invalid:8443."),
    ).toBeInTheDocument();
    expect(field).toHaveAccessibleDescription(
      "Helio will send this credential to https://api.example.invalid:8443.",
    );
  });

  it("shows no address line when the lookup names none", async () => {
    getShapeMock.mockResolvedValue({ authType: "bearer" });
    renderAt("/connectors/complete#token=good-token");

    const field = await screen.findByLabelText(/Bearer token value/i);
    expect(screen.queryByText(/Helio will send this credential/)).not.toBeInTheDocument();
    expect(field).not.toHaveAttribute("aria-describedby");
  });

  it("renders the credential field labeled from the FETCHED auth shape (api_key), never a chooser", async () => {
    getShapeMock.mockResolvedValue({ authType: "api_key" });
    renderAt("/connectors/complete?token=good-token");

    expect(await screen.findByLabelText(/API key value/i)).toBeInTheDocument();
    // The old dead chooser is gone entirely.
    expect(
      screen.queryByRole("combobox", { name: /authentication type/i }),
    ).not.toBeInTheDocument();
    expect(getShapeMock).toHaveBeenCalledWith("good-token");
  });

  it("renders the credential field labeled 'Bearer token value' for a bearer shape", async () => {
    getShapeMock.mockResolvedValue({ authType: "bearer" });
    renderAt("/connectors/complete?token=good-token");

    expect(await screen.findByLabelText(/Bearer token value/i)).toBeInTheDocument();
  });

  it("renders the invalid-link message when the shape lookup fails, never a form", async () => {
    getShapeMock.mockRejectedValue(new Error("400"));
    renderAt("/connectors/complete?token=bad-token");

    expect(await screen.findByRole("alert")).toHaveTextContent(/invalid or has expired/i);
    expect(screen.queryByLabelText(/token value|key value/i)).not.toBeInTheDocument();
  });

  it("submits ONLY { token, credential } — never the fetched authType", async () => {
    getShapeMock.mockResolvedValue({ authType: "api_key", apiKeyName: "X-Api-Key" });
    completeConnectorMock.mockResolvedValue();
    renderAt("/connectors/complete?token=good-token");

    const input = await screen.findByLabelText(/API key value/i);
    fireEvent.change(input, { target: { value: "sk-the-real-value" } });
    fireEvent.click(screen.getByRole("button", { name: /submit credential/i }));

    await waitFor(() => expect(completeConnectorMock).toHaveBeenCalledTimes(1));
    expect(completeConnectorMock).toHaveBeenCalledWith({
      token: "good-token",
      credential: "sk-the-real-value",
    });

    expect(await screen.findByText(/is now ready to use/i)).toBeInTheDocument();
  });

  it("shows the generic invalid-or-expired alert on a rejected submission", async () => {
    getShapeMock.mockResolvedValue({ authType: "bearer" });
    completeConnectorMock.mockRejectedValue(new Error("400"));
    renderAt("/connectors/complete?token=good-token");

    const input = await screen.findByLabelText(/Bearer token value/i);
    fireEvent.change(input, { target: { value: "wrong-or-late" } });
    fireEvent.click(screen.getByRole("button", { name: /submit credential/i }));

    expect(await screen.findByRole("alert")).toHaveTextContent(/invalid or has expired/i);
  });

  describe("HEL-837: a 429 is a try-again-shortly message, not the invalid-link one", () => {
    const tooMany = () =>
      Object.assign(new Error("429"), { isAxiosError: true, response: { status: 429, data: {} } });

    it("says to try again shortly on a 429 read, and recovers through 'Try again'", async () => {
      getShapeMock.mockRejectedValueOnce(tooMany());
      getShapeMock.mockResolvedValueOnce({ authType: "bearer" });
      renderAt("/connectors/complete?token=good-token");

      expect(await screen.findByRole("alert")).toHaveTextContent(/try again shortly/i);
      expect(screen.queryByText(/invalid or has expired/i)).not.toBeInTheDocument();

      fireEvent.click(screen.getByRole("button", { name: /try again/i }));
      expect(await screen.findByLabelText(/Bearer token value/i)).toBeInTheDocument();
    });

    it("says to try again shortly on a 429 submit and keeps the form usable", async () => {
      getShapeMock.mockResolvedValue({ authType: "bearer" });
      completeConnectorMock.mockRejectedValue(tooMany());
      renderAt("/connectors/complete?token=good-token");

      const input = await screen.findByLabelText(/Bearer token value/i);
      fireEvent.change(input, { target: { value: "secret" } });
      fireEvent.click(screen.getByRole("button", { name: /submit credential/i }));

      expect(await screen.findByRole("alert")).toHaveTextContent(/try again shortly/i);
      expect(screen.getByLabelText(/Bearer token value/i)).toHaveValue("secret");
      expect(screen.getByRole("button", { name: /submit credential/i })).toBeEnabled();
    });
  });

  describe("HEL-1925: the token travels in the URL fragment", () => {
    it("reads the exact fixture token from the URL helio-mcp mints, and strips the URL", async () => {
      getShapeMock.mockResolvedValue({ authType: "bearer" });
      renderAt(completionUrlFixture.completionUrl);

      expect(await screen.findByLabelText(/Bearer token value/i)).toBeInTheDocument();
      expect(getShapeMock).toHaveBeenCalledWith(completionUrlFixture.token);
      await waitFor(() =>
        expect(currentLocation()).toEqual({
          pathname: "/connectors/complete",
          search: "",
          hash: "",
        }),
      );
    });

    it("still submits the token it read after the URL has been stripped", async () => {
      getShapeMock.mockResolvedValue({ authType: "bearer" });
      completeConnectorMock.mockResolvedValue();
      renderAt(completionUrlFixture.completionUrl);

      const input = await screen.findByLabelText(/Bearer token value/i);
      await waitFor(() => expect(currentLocation().hash).toBe(""));
      fireEvent.change(input, { target: { value: "cred" } });
      fireEvent.click(screen.getByRole("button", { name: /submit credential/i }));

      await waitFor(() => expect(completeConnectorMock).toHaveBeenCalledTimes(1));
      expect(completeConnectorMock).toHaveBeenCalledWith({
        token: completionUrlFixture.token,
        credential: "cred",
      });
    });

    it("keeps a legacy ?token= link working and strips it from the URL", async () => {
      getShapeMock.mockResolvedValue({ authType: "api_key" });
      renderAt("/connectors/complete?token=legacy-token");

      expect(await screen.findByLabelText(/API key value/i)).toBeInTheDocument();
      expect(getShapeMock).toHaveBeenCalledWith("legacy-token");
      await waitFor(() =>
        expect(currentLocation()).toEqual({
          pathname: "/connectors/complete",
          search: "",
          hash: "",
        }),
      );
    });

    it("prefers the fragment token over a query token", async () => {
      getShapeMock.mockResolvedValue({ authType: "bearer" });
      renderAt("/connectors/complete?token=query-token#token=fragment-token");

      expect(await screen.findByLabelText(/Bearer token value/i)).toBeInTheDocument();
      expect(getShapeMock).toHaveBeenCalledWith("fragment-token");
    });

    it("reads, not discards, a fragment link opened in a tab already showing the page", async () => {
      getShapeMock.mockResolvedValue({ authType: "bearer" });
      renderAt("/connectors/complete", completionUrlFixture.completionUrl);
      expect(screen.getByText(/open the original link again/i)).toBeInTheDocument();

      fireEvent.click(screen.getByRole("button", { name: "go" }));

      expect(await screen.findByLabelText(/Bearer token value/i)).toBeInTheDocument();
      expect(getShapeMock).toHaveBeenCalledWith(completionUrlFixture.token);
      await waitFor(() =>
        expect(currentLocation()).toEqual({
          pathname: "/connectors/complete",
          search: "",
          hash: "",
        }),
      );
    });

    it("resets a half-filled form when a different token arrives in the same tab", async () => {
      getShapeMock.mockResolvedValue({ authType: "bearer" });
      renderAt("/connectors/complete#token=first", "/connectors/complete#token=second");
      const input = await screen.findByLabelText(/Bearer token value/i);
      fireEvent.change(input, { target: { value: "typed" } });

      fireEvent.click(screen.getByRole("button", { name: "go" }));

      await waitFor(() => expect(getShapeMock).toHaveBeenCalledWith("second"));
      expect(await screen.findByLabelText(/Bearer token value/i)).toHaveValue("");
    });

    it("tells the human to open the original link again when there is no token", () => {
      renderAt("/connectors/complete");
      expect(screen.getByText(/open the original link again/i)).toBeInTheDocument();
    });
  });
});
