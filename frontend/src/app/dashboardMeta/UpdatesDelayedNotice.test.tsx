import { act, render, screen } from "@testing-library/react";

import { clearDelay, noteRefused, resetUpdatesDelayed } from "../../services/updatesDelayed";
import { RefreshFact } from "./RefreshFact";

// HEL-2276 D11: the refresh fact both the desktop meta row and the phone caption render.

afterEach(() => {
  resetUpdatesDelayed();
  jest.useRealTimers();
});

it("says updates are delayed beside the refresh time, as a status, after 3 s of refusal and until it clears", () => {
  jest.useFakeTimers();
  render(<RefreshFact fact={{ text: "refreshed 2m ago", iso: null }} intent={null} />);
  const status = screen.getByRole("status");
  expect(status).toBeEmptyDOMElement();

  act(() => {
    noteRefused("reads");
    jest.advanceTimersByTime(2_999);
  });
  expect(status).toBeEmptyDOMElement();
  act(() => jest.advanceTimersByTime(1));
  expect(status).toHaveTextContent("Updates delayed");

  act(() => clearDelay("reads"));
  expect(status).toBeEmptyDOMElement();
});
