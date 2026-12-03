import { AxiosError, AxiosHeaders } from "axios";
import { renderWithStore as renderWithStoreBase } from "../../../test/renderWithStore";
import { testUser } from "../../../test/tabsTestStore";
import type { FormPanelConfig } from "../types/panel";

// The form's owner is the signed-in user, so these tests exercise the owner path (the dataset's own schema + aggregate).
export function renderWithStore(ui: React.ReactElement) {
  return renderWithStoreBase(ui, { auth: { currentUser: testUser(undefined, "user-1") } });
}

export const config: FormPanelConfig = {
  dataSourceId: "ds-1",
  fields: [
    { sourceField: "note", control: "text", label: "Note", required: true },
    { sourceField: "quantity", control: "number", label: "Quantity" },
  ],
  submit: { writeMode: "append" },
};

export const schemaFields = [
  { name: "note", type: "string" as const, required: false },
  { name: "quantity", type: "integer" as const, required: false },
];

export function axiosErrorWith(status: number, data: unknown): AxiosError {
  return new AxiosError("Request failed", String(status), undefined, undefined, {
    status,
    statusText: "",
    headers: new AxiosHeaders(),
    config: { headers: new AxiosHeaders() },
    data,
  });
}
