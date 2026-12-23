// HEL-2225: a Google Sheets create response's `rowCapNotice` reaches the creator as a warning toast that stays until dismissed,
// on the success branch and when the form was left while the create ran. A response that carries none, or only a `fetchError`
// (the server never sends both), shows no advisory.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { SHEETS_ON } from "../../../test/sheetsOn";
import { GoogleSheetsSourceForm } from "./GoogleSheetsSourceForm";
import {
  SOURCE,
  acmeOAuth,
  createButton,
  createMock,
  fill,
  setUpSheetsFormMocks,
  sheetsForm,
} from "./googleSheetsFormTestSupport";

jest.mock("../../connectors/services/connectorEntityService", () =>
  require("../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);
jest.mock("../services/dataSourceService", () =>
  require("../test/AddSourceModalMockFactories").dataSourceServiceMock(),
);
jest.mock("./googleSheetsGrantService", () => {
  const actual = jest.requireActual<typeof import("./googleSheetsGrantService")>(
    "./googleSheetsGrantService",
  );
  return {
    GoogleSheetsGrantStartError: actual.GoogleSheetsGrantStartError,
    getGoogleSheetsGrantStatus: jest.fn(),
    startGoogleSheetsGrant: jest.fn(),
    disconnectGoogleSheetsGrant: jest.fn(),
  };
});
jest.mock("./externalRedirect", () => ({ redirectToGoogle: jest.fn() }));

const NOTICE =
  "This source holds 2,500 rows, but a run reads at most 1,000. The rows past the limit are not read.";

beforeEach(setUpSheetsFormMocks);

function renderSheets() {
  const onCreated = jest.fn();
  const onClose = jest.fn();
  const rendered = renderWithStore(
    <GoogleSheetsSourceForm
      brand={acmeOAuth}
      brands={[acmeOAuth]}
      name="Budget"
      formId="sheets-test-form"
      onNameMissing={jest.fn()}
      onCreated={onCreated}
      onClose={onClose}
    />,
    {
      auth: {
        status: "authenticated",
        currentUser: {
          id: "user-1",
          email: "a@example.com",
          displayName: null,
          avatarUrl: null,
          createdAt: "2026-01-01T00:00:00Z",
          tier: "free",
          features: SHEETS_ON,
        },
      },
    },
    "/sources?tab=1",
  );
  return { ...rendered, onClose };
}

describe("GoogleSheetsSourceForm create over the row cap (HEL-2225)", () => {
  it("shows the rowCapNotice verbatim as a warning that stays, beside the created toast", async () => {
    createMock.mockResolvedValue({ source: SOURCE, rowCapNotice: NOTICE } as never);
    const { store, onClose } = renderSheets();
    await screen.findByText("Google Sheets is connected.");
    await fill();
    fireEvent.click(createButton());
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    const toasts = store.getState().toasts.items;
    expect(toasts).toContainEqual(
      expect.objectContaining({ variant: "success", message: 'Data source "Budget" created.' }),
    );
    expect(toasts).toContainEqual(
      expect.objectContaining({ variant: "warning", message: NOTICE, duration: 0 }),
    );
  });

  it("a create finishing after the form was left still shows the notice", async () => {
    let resolveCreate: (v: never) => void = () => {};
    createMock.mockReturnValue(new Promise<never>((r) => (resolveCreate = r)));
    const { store, unmount, onClose } = renderSheets();
    await screen.findByText("Google Sheets is connected.");
    await fill();
    fireEvent.submit(sheetsForm());
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
    unmount();
    resolveCreate({ source: SOURCE, rowCapNotice: NOTICE } as never);
    await waitFor(() =>
      expect(store.getState().toasts.items).toContainEqual(
        expect.objectContaining({ variant: "warning", message: NOTICE, duration: 0 }),
      ),
    );
    expect(onClose).not.toHaveBeenCalled();
  });

  it("a create with no rowCapNotice pushes only the created toast", async () => {
    const { store, onClose } = renderSheets();
    await screen.findByText("Google Sheets is connected.");
    await fill();
    fireEvent.click(createButton());
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    const toasts = store.getState().toasts.items;
    expect(toasts).toHaveLength(1);
    expect(toasts[0]).toMatchObject({ variant: "success" });
  });

  it("a response with only a fetchError shows the read-failure state and no advisory", async () => {
    createMock.mockResolvedValue({ source: SOURCE, fetchError: "no grant" } as never);
    const { store } = renderSheets();
    await screen.findByText("Google Sheets is connected.");
    await fill();
    fireEvent.click(createButton());
    await screen.findByText(/Created, but the sheet could not be read yet/);
    const toasts: Array<{ variant: string }> = store.getState().toasts.items;
    expect(toasts.filter((t) => t.variant === "warning")).toHaveLength(0);
  });
});
