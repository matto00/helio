// HEL-583: the "Files to read" choice in the Cloud Storage and S3 forms: what each choice asks for, what it sends and
// that a prefix or pattern names the list permission.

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
] as const)("the %s form's files choice", (id, Form, permission) => {
  it("starts at one file, with no word about listing", () => {
    renderWithStore(<Form {...props(id)} />);
    expect(screen.getByRole("combobox", { name: "Files to read" })).toHaveTextContent("One file");
    expect(screen.getByLabelText("Object path")).toBeInTheDocument();
    expect(screen.queryByText(new RegExp(permission))).not.toBeInTheDocument();
  });

  it("asks for a prefix or a pattern, and says which permission listing needs", () => {
    renderWithStore(<Form {...props(id)} />);
    choose("Files to read", "All files under a prefix");
    expect(screen.getByLabelText("Prefix")).toBeInTheDocument();
    expect(screen.getByText(new RegExp(permission))).toBeInTheDocument();
    choose("Files to read", "Files matching a pattern");
    expect(screen.getByLabelText("Pattern")).toBeInTheDocument();
    expect(screen.getByText(/\*\* across folders/)).toHaveTextContent(permission);
    expect(screen.queryByText(/Parquet files are slow/)).not.toBeInTheDocument();
    choose("Format (optional)", "Parquet");
    expect(screen.getByText(/Parquet files are slow/)).toBeInTheDocument();
  });
});

describe("what the forms send", () => {
  it("sends objectMatch for a prefix, and no objectMatch at all for one file", async () => {
    renderWithStore(<S3SourceForm {...props("s3")} />);
    fillS3();
    choose("Files to read", "All files under a prefix");
    set("Prefix", " exports/ ");
    submit();
    await waitFor(() => expect(createS3).toHaveBeenCalled());
    expect(createS3.mock.calls[0][1]).toMatchObject({
      objectKey: "exports/",
      objectMatch: "prefix",
    });
  });

  it("leaves objectMatch off a single file", async () => {
    renderWithStore(<S3SourceForm {...props("s3")} />);
    fillS3();
    set("Object path", "a.csv");
    submit();
    await waitFor(() => expect(createS3).toHaveBeenCalled());
    expect(createS3.mock.calls[0][1]).not.toHaveProperty("objectMatch");
  });

  it("sends a pattern from the Cloud Storage form, and asks for the pattern when it is empty", async () => {
    renderWithStore(<GcsSourceForm {...props("gcs")} />);
    set("Bucket", "my-bucket");
    set("Service account key (JSON)", "{}");
    choose("Files to read", "Files matching a pattern");
    submit();
    expect(screen.getByRole("alert")).toHaveTextContent("Enter the pattern");
    set("Pattern", "exports/**.csv");
    submit();
    await waitFor(() => expect(createGcs).toHaveBeenCalled());
    expect(createGcs.mock.calls[0][1]).toMatchObject({
      objectKey: "exports/**.csv",
      objectMatch: "glob",
    });
  });
});

describe("objectLocationText", () => {
  const config = { bucket: "b", objectKey: "exports/" };

  it("is the bare URI for one object, and says what a prefix or pattern reads", () => {
    expect(objectLocationText("gs", config)).toBe("gs://b/exports/");
    expect(objectLocationText("s3", { ...config, objectMatch: "prefix" })).toBe(
      "s3://b/exports/ (all files under this prefix)",
    );
    expect(objectLocationText("s3", { ...config, objectMatch: "glob" })).toBe(
      "s3://b/exports/ (pattern)",
    );
  });
});
