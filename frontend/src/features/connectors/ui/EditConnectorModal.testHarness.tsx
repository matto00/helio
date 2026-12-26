// Shared by the EditConnectorModal specs about the Connector's address (HEL-2274). Each spec mocks
// `connectorEntityService` itself.

import { configureStore } from "@reduxjs/toolkit";
import { fireEvent, render, screen, within } from "@testing-library/react";
import { AxiosError, type AxiosResponse } from "axios";
import { Provider } from "react-redux";

import { toastsReducer } from "../../toasts/state/toastsSlice";
import { connectorsReducer } from "../state/connectorsSlice";
import type { Connector } from "../types/connector";
import { EditConnectorModal } from "./EditConnectorModal";

export const HOME = "https://api.example.invalid/v1";
export const AWAY = "https://other.example.invalid/v1";

export const stored: Connector = {
  id: "conn-1",
  ownerId: "u-1",
  name: "Linear",
  kind: "rest_api",
  baseUrl: HOME,
  config: { authType: "bearer" },
  createdAt: "2026-08-01T00:00:00Z",
  updatedAt: "2026-08-01T00:00:00Z",
  dependentCount: 0,
  pending: false,
};

export const httpError = (status: number, message: string) =>
  new AxiosError("Request failed", "ERR_BAD_REQUEST", undefined, undefined, {
    status,
    data: { message },
  } as unknown as AxiosResponse);

export function stubDialog() {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
    this.dispatchEvent(new Event("close"));
  });
}

export function renderModal(connector: Connector = stored) {
  const store = configureStore({
    reducer: { connectors: connectorsReducer, toasts: toastsReducer },
    preloadedState: {
      connectors: {
        items: [connector],
        status: "idle" as const,
        error: null,
        deleteConflict: {},
      },
    },
  });
  const onClose = jest.fn();
  render(
    <Provider store={store}>
      <EditConnectorModal connector={connector} onClose={onClose} />
    </Provider>,
  );
  return { store, onClose };
}

export const dialog = () => screen.getByRole("dialog");
export const baseUrlField = () => within(dialog()).getByLabelText("Base URL");
export const typeBaseUrl = (value: string) =>
  fireEvent.change(baseUrlField(), { target: { value } });
export const typeName = (value: string) =>
  fireEvent.change(within(dialog()).getByLabelText("Name"), { target: { value } });
export const credentialField = () =>
  within(dialog()).queryByLabelText("Credential", { selector: "input" });
export const typeCredential = (value: string) =>
  fireEvent.change(credentialField() as HTMLElement, { target: { value } });
export const saveButton = () => within(dialog()).getByRole("button", { name: "Save changes" });
export const save = () => fireEvent.click(saveButton());
export const replaceButton = () =>
  within(dialog()).queryByRole("button", { name: "Replace credential" });

export const openReplace = () => fireEvent.click(replaceButton() as HTMLElement);
export const newValueField = () => within(dialog()).getByLabelText("New bearer token value");
export const typeNewValue = (value: string) =>
  fireEvent.change(newValueField(), { target: { value } });
export const submitReplace = () =>
  fireEvent.click(within(dialog()).getByRole("button", { name: "Replace credential" }));
