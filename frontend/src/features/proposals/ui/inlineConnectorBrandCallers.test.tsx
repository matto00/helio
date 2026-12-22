// HEL-514 D3: both proposal-review pages hand InlineConnectorSetup the generic REST brand (drafts carry no brand).

import { render } from "@testing-library/react";

import type { ConnectorBrand } from "../../connectors/connectorBrands";
import { InlineConnectorSetup } from "../../connectors/ui/InlineConnectorSetup";
import { PipelineProposalReview } from "../../pipelines/ui/proposalReview/PipelineProposalReview";
import type { UnresolvedConnectorRef } from "../utils/unresolvedConnectorRefs";
import { CombinedProposalReview } from "./CombinedProposalReview";

jest.mock("../../connectors/ui/InlineConnectorSetup", () => ({
  InlineConnectorSetup: jest.fn(() => null),
}));
const setup = jest.mocked(InlineConnectorSetup);

const ref: UnresolvedConnectorRef = {
  key: "r1",
  draft: {
    name: "Stripe",
    baseUrl: "https://api.stripe.com",
    authType: "bearer",
    retrievalInstructions: "x",
  },
};

beforeAll(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.open = true;
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.open = false;
  });
});
beforeEach(() => setup.mockClear());

function passedBrand(): ConnectorBrand {
  expect(setup).toHaveBeenCalled();
  return (setup.mock.calls[0][0] as { brand: ConnectorBrand }).brand;
}

describe("proposal-review callers of InlineConnectorSetup", () => {
  it("PipelineProposalReview passes the generic REST brand", () => {
    render(
      <PipelineProposalReview
        proposal={{ pipelineName: "P", roots: [], steps: [], outputs: [] }}
        applying={false}
        unresolvedConnectorRefs={[ref]}
        onAccept={jest.fn()}
        onReject={jest.fn()}
      />,
    );
    expect(passedBrand()).toMatchObject({ id: "rest_api", kind: "rest_api" });
  });

  it("CombinedProposalReview passes the generic REST brand", () => {
    render(
      <CombinedProposalReview
        proposal={{
          pipeline: { pipelineName: "P", roots: [], steps: [], outputs: [] },
          dashboard: { dashboardName: "D", panels: [] },
        }}
        applying={false}
        unresolvedConnectorRefs={[ref]}
        onAccept={jest.fn()}
        onReject={jest.fn()}
      />,
    );
    expect(passedBrand()).toMatchObject({ id: "rest_api", kind: "rest_api" });
  });
});
