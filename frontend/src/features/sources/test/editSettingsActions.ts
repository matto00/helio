// HEL-2321: what a user does in the edit-settings form, for its tests.

import { AxiosError, type AxiosResponse } from "axios";
import { fireEvent, screen, waitFor } from "@testing-library/react";

export const openSettings = () =>
  fireEvent.click(screen.getByRole("button", { name: "Edit settings" }));
export const save = () => fireEvent.click(screen.getByRole("button", { name: "Save settings" }));
export const confirm = () =>
  fireEvent.click(screen.getByRole("button", { name: "Save and re-read" }));
export const type = (label: string | RegExp, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
/** Types something and takes it out again: the control counts as changed and holds the stored value. */
export const touch = (label: string) => {
  const value = (screen.getByLabelText(label) as HTMLInputElement).value;
  type(label, `${value} x`);
  type(label, value);
};
export const formShown = () => screen.queryByRole("region", { name: "Edit settings" });
export const closed = () => waitFor(() => expect(formShown()).not.toBeInTheDocument());
export const refusal = (message: string, data: object = {}) =>
  new AxiosError("bad", "ERR_BAD_REQUEST", undefined, undefined, {
    status: 422,
    data: { message, ...data },
  } as AxiosResponse);
