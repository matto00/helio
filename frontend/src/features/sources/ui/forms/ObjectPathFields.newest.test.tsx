// HEL-587: the "Of these, read" choice of the Cloud Storage and S3 forms: offered for a prefix or pattern only, what the
// newest choice says, what it sends, and how such a source's location reads.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import brandsOn from "../../../../../../shared-test-fixtures/connector-brands/brands.json";
import { renderWithStore } from "../../../../test/renderWithStore";
import type { ConnectorBrand } from "../../../connectors/connectorBrands";
import { createGcsSource, createS3Source } from "../../services/dataSourceService";
import { objectLocationText } from "../../utils/objectMatchText";
import { GcsSourceForm } from "./GcsSourceForm";
import { S3SourceForm } from "./S3SourceForm";

jest.mock("../../services/dataSourceService", () => ({
  ...require("../../test/AddSourceModalMockFactories").dataSourceServiceMock(),
  createGcsSource: jest.fn(),
  createS3Source: jest.fn(),
}));

const createGcs = jest.mocked(createGcsSource);
const createS3 = jest.mocked(createS3Source);
const brands = brandsOn as ConnectorBrand[];

function props(id: string) {
  return {
    brand: brands.find((b) => b.id === id) as ConnectorBrand,
    brands,
    name: "Orders",
    formId: `${id}-form`,
    onSubmitStart: jest.fn(),
    onNameMissing: jest.fn(),
    onCreated: jest.fn(),
    onClose: jest.fn(),
  };
}

const set = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });

function choose(select: string, option: string) {
  fireEvent.click(screen.getByRole("combobox", { name: select }));
  fireEvent.click(screen.getByRole("option", { name: option }));
}

const submit = () => fireEvent.click(screen.getByRole("button", { name: "Create source" }));

function fillS3() {
  set("Bucket", "my-bucket");
  set("Region", "us-east-1");
  set("Access key ID", "AKIAIOSFODNN7EXAMPLE");
  set("Secret access key", "example-secret");
}

const created = { source: { id: "s1", name: "Orders" }, fetchError: null } as never;

beforeEach(() => {
  jest.clearAllMocks();
  createGcs.mockResolvedValue(created);
  createS3.mockResolvedValue(created);
});

describe.each([
  ["gcs", GcsSourceForm, "storage.objects.list"],
  ["s3", S3SourceForm, "s3:ListBucket"],
] as const)("the %s form's newest choice", (id, Form, permission) => {
  it("is not offered for one file", () => {
    renderWithStore(<Form {...props(id)} />);
    expect(screen.queryByRole("combobox", { name: "Of these, read" })).not.toBeInTheDocument();
  });

  it("starts at all matching files and states the rule when the newest is chosen", () => {
    renderWithStore(<Form {...props(id)} />);
    choose("Files to read", "All files under a prefix");
    expect(screen.getByRole("combobox", { name: "Of these, read" })).toHaveTextContent(
      "All matching files",
    );
    choose("Format (optional)", "Parquet");
    choose("Of these, read", "Only the newest file");
    const hint = screen.getByText(/Only the newest file under this prefix is read/);
    expect(hint).toHaveTextContent("the one written to the bucket last");
    expect(hint).toHaveTextContent("uploading an old file again makes it the newest");
    expect(hint).toHaveTextContent("Empty files are skipped");
    expect(hint).toHaveTextContent(permission);
    expect(screen.queryByText(/Parquet files are slow/)).not.toBeInTheDocument();
    choose("Files to read", "Files matching a pattern");
    expect(screen.getByText(/Only the newest file matching the pattern is read/)).toHaveTextContent(
      "** across folders",
    );
  });
});

describe("what the forms send", () => {
  it("sends refreshMode for the newest of a prefix", async () => {
    renderWithStore(<S3SourceForm {...props("s3")} />);
    fillS3();
    choose("Files to read", "All files under a prefix");
    choose("Of these, read", "Only the newest file");
    set("Prefix", "exports/");
    submit();
    await waitFor(() => expect(createS3).toHaveBeenCalled());
    expect(createS3.mock.calls[0][1]).toMatchObject({
      objectMatch: "prefix",
      refreshMode: "newest",
    });
  });

  it("sends the newest choice from the Cloud Storage form", async () => {
    renderWithStore(<GcsSourceForm {...props("gcs")} />);
    set("Bucket", "my-bucket");
    set("Service account key (JSON)", "{}");
    choose("Files to read", "Files matching a pattern");
    choose("Of these, read", "Only the newest file");
    set("Pattern", "exports/*.csv");
    submit();
    await waitFor(() => expect(createGcs).toHaveBeenCalled());
    expect(createGcs.mock.calls[0][1]).toMatchObject({
      objectMatch: "glob",
      refreshMode: "newest",
    });
  });

  it("sends no refreshMode for all matching files, nor after going back to one file", async () => {
    renderWithStore(<S3SourceForm {...props("s3")} />);
    fillS3();
    choose("Files to read", "All files under a prefix");
    choose("Of these, read", "Only the newest file");
    choose("Files to read", "One file");
    set("Object path", "a.csv");
    submit();
    await waitFor(() => expect(createS3).toHaveBeenCalled());
    expect(createS3.mock.calls[0][1]).not.toHaveProperty("refreshMode");
    expect(createS3.mock.calls[0][1]).not.toHaveProperty("objectMatch");
  });
});

describe("objectLocationText for a newest source", () => {
  const config = { bucket: "b", objectKey: "exports/", refreshMode: "newest" as const };

  it("says the newest file is read", () => {
    expect(objectLocationText("s3", { ...config, objectMatch: "prefix" })).toBe(
      "s3://b/exports/ (newest file under this prefix)",
    );
    expect(objectLocationText("gs", { ...config, objectMatch: "glob" })).toBe(
      "gs://b/exports/ (newest file matching this pattern)",
    );
  });
});
