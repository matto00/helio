// HEL-2240: the server sends the column list once, in `inferredSchema.fields`; each create service and the config edit hand callers a
// `source` that still holds it. The envelope is the one the real routes write (SourceConfigEditRoutesSpec's fixture).

import fs from "node:fs";
import path from "node:path";

import { httpClient } from "../../../services/httpClient";
import { createBigQuerySource } from "./dataSourceServiceBigQuery";
import { createRestSource, createSqlSource } from "./dataSourceServiceCreate";
import { createGcsSource } from "./dataSourceServiceGcs";
import { createS3Source } from "./dataSourceServiceS3";
import { patchSourceConfig } from "./sourceConfigEditService";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { post: jest.fn(), patch: jest.fn() },
}));

interface Envelope {
  source: { inferredSchema: unknown[] };
  inferredSchema?: { fields: Array<{ name: string }> };
}

const FIXTURE = path.resolve(
  __dirname,
  "../../../../../shared-test-fixtures/source-config-edit/response-change-endpoint.json",
);
const envelope = (): Envelope => JSON.parse(fs.readFileSync(FIXTURE, "utf8")) as Envelope;

const postMock = jest.mocked(httpClient.post);
const patchMock = jest.mocked(httpClient.patch);

const calls: Array<[string, () => Promise<{ source: { inferredSchema: unknown[] } }>]> = [
  ["createRestSource", () => createRestSource("n", { connectorId: "c" })],
  ["createSqlSource", () => createSqlSource("n", {} as never)],
  ["createBigQuerySource", () => createBigQuerySource("n", {} as never)],
  ["createGcsSource", () => createGcsSource("n", {} as never)],
  ["createS3Source", () => createS3Source("n", {} as never)],
  ["patchSourceConfig", () => patchSourceConfig("s", { endpoint: "/named" })],
];

function answer(data: Envelope) {
  postMock.mockResolvedValueOnce({ data });
  patchMock.mockResolvedValueOnce({ data });
}

describe("the create envelope's one column list", () => {
  beforeEach(() => jest.resetAllMocks());

  it.each(calls)("%s returns a source holding the envelope's columns", async (_name, call) => {
    const wire = envelope();
    expect(wire.source.inferredSchema).toEqual([]);
    answer(wire);
    const result = await call();
    expect(result.source.inferredSchema).toEqual(wire.inferredSchema!.fields);
    expect(result.source.inferredSchema).toHaveLength(2);
  });

  // GUARD: no `inferredSchema` (a failed or skipped read): the source's own list is the only copy.
  it.each(calls)("%s leaves an answer without inferredSchema unchanged", async (_name, call) => {
    const wire = envelope();
    delete wire.inferredSchema;
    wire.source.inferredSchema = [{ name: "kept" }];
    answer(wire);
    expect(await call()).toEqual(wire);
  });

  // GUARD: an older backend (a rollback) still sends the source copy, which wins.
  it.each(calls)("%s leaves a non-empty source list unchanged", async (_name, call) => {
    const wire = envelope();
    wire.source.inferredSchema = [{ name: "from-source" }];
    answer(wire);
    expect(await call()).toEqual(wire);
  });
});
