import { fireEvent, render, screen } from "@testing-library/react";

import brandsOn from "../../../../../shared-test-fixtures/connector-brands/brands.json";
import { FALLBACK_CONNECTOR_BRANDS, type ConnectorBrand } from "../../connectors/connectorBrands";
import { SourceBrandPicker } from "./SourceBrandPicker";

const EXPECTED_LABELS = [
  "REST API",
  "CSV File",
  "Manual",
  "SQL Database",
  "Text/Markdown",
  "PDF",
  "Image",
  "Google BigQuery",
  "Google Cloud Storage",
  "Amazon S3",
  "Incoming webhook",
  "Twitch",
  "Snowflake",
  "Google Sheets",
];

describe("SourceBrandPicker (HEL-2181)", () => {
  it("renders 14 tiles in the pre-brand order, BigQuery, Cloud Storage, Amazon S3, Incoming webhook, Twitch, Snowflake then Google Sheets last, with the same labels, as one named radiogroup", () => {
    render(
      <SourceBrandPicker
        // HEL-2216 D2b set-up: the full list (Sheets on), not the fallback, which no longer carries Sheets.
        brands={brandsOn as ConnectorBrand[]}
        value="rest_api"
        onChange={jest.fn()}
      />,
    );
    const group = screen.getByRole("radiogroup", { name: "Source type" });
    const radios = Array.from(group.querySelectorAll('[role="radio"]'));
    expect(radios.map((r) => r.textContent)).toEqual(EXPECTED_LABELS);
  });

  it("marks only the selected brand checked", () => {
    render(
      <SourceBrandPicker brands={FALLBACK_CONNECTOR_BRANDS} value="sql" onChange={jest.fn()} />,
    );
    expect(screen.getByRole("radio", { name: "SQL Database" })).toHaveAttribute(
      "aria-checked",
      "true",
    );
    expect(screen.getAllByRole("radio", { checked: true })).toHaveLength(1);
  });

  it("calls onChange with the chosen brand id", () => {
    const onChange = jest.fn();
    render(
      <SourceBrandPicker brands={FALLBACK_CONNECTOR_BRANDS} value="rest_api" onChange={onChange} />,
    );
    fireEvent.click(screen.getByRole("radio", { name: "PDF" }));
    expect(onChange).toHaveBeenCalledWith("pdf");
  });

  it("renders an unknown icon key as the fallback icon beside its name, never broken", () => {
    const brands = [
      {
        ...FALLBACK_CONNECTOR_BRANDS[0],
        id: "mystery",
        displayName: "Mystery",
        icon: { type: "generic" as const, key: "no-such-icon" },
      },
    ];
    render(<SourceBrandPicker brands={brands} value="mystery" onChange={jest.fn()} />);
    const tile = screen.getByRole("radio", { name: "Mystery" });
    expect(tile.querySelector("svg")).not.toBeNull();
    expect(tile.querySelector("img")).toBeNull();
  });
});
