// HEL-514 evaluation-5 GUARD (not a red test): the failed-list Retry affordance is opt-in for the Sheets form. The REST form's output
// for a failed connector list stays what it is on main ("No REST Connector yet", no Retry). A guard fails only under a mutation: this one
// fails when RestApiForm passes the opt-in (retryOnFailure) to its ConnectorSelectField.

import { screen } from "@testing-library/react";

import { renderWithStore } from "../../../../test/renderWithStore";
import { fetchConnectors } from "../../../connectors/services/connectorEntityService";
import { useRestSourceForm } from "../../hooks/useRestSourceForm";
import { RestApiForm } from "./RestApiForm";

jest.mock("../../../connectors/services/connectorEntityService", () =>
  require("../../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);

function Harness() {
  const form = useRestSourceForm();
  return <RestApiForm form={form} />;
}

it("GUARD: a failed connector list in the REST form shows the empty state and no Retry", async () => {
  jest.mocked(fetchConnectors).mockRejectedValue(new Error("down"));
  renderWithStore(<Harness />);
  expect(await screen.findByText(/No REST Connector yet/)).toBeInTheDocument();
  expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
  expect(screen.queryByText(/could not be loaded/)).toBeNull();
});
