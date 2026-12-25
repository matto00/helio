// HEL-1907: the client half of the config-edit wire seam. The PATCH body must equal the request fixture the server accepted
// (SourceConfigEditRoutesSpec), and the parser must accept the response fixture the real routes wrote.

import fs from "node:fs";
import path from "node:path";

import { httpClient } from "../../../services/httpClient";
import { patchSourceConfig } from "./sourceConfigEditService";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { patch: jest.fn() },
}));

const patchMock = jest.mocked(httpClient.patch);
const DIR = path.resolve(__dirname, "../../../../../shared-test-fixtures/source-config-edit");
const read = (name: string): unknown => JSON.parse(fs.readFileSync(path.join(DIR, name), "utf8"));

describe("patchSourceConfig", () => {
  beforeEach(() => jest.clearAllMocks());

  it.each(["add-pagination", "reset-row-cap", "change-endpoint", "fetch-error"])(
    "sends the %s request fixture and accepts its response fixture",
    async (name) => {
      const request = read(`request-${name}.json`) as { config: Record<string, unknown> };
      const response = read(`response-${name}.json`);
      patchMock.mockResolvedValueOnce({ data: response });
      const result = await patchSourceConfig("src-1", request.config);
      expect(patchMock).toHaveBeenCalledWith("/api/data-sources/src-1", request);
      // HEL-2240: the wire carries the list once, in `inferredSchema.fields`; the service puts it back on the source.
      const { source, inferredSchema } = response as {
        source: object;
        inferredSchema?: { fields: unknown[] };
      };
      expect(result).toEqual(
        inferredSchema
          ? {
              ...(response as object),
              source: { ...source, inferredSchema: inferredSchema.fields },
            }
          : response,
      );
    },
  );

  it("exposes the re-inferred schema and the fetch error from the fixtures", async () => {
    patchMock.mockResolvedValueOnce({ data: read("response-change-endpoint.json") });
    const ok = await patchSourceConfig("src-1", { endpoint: "/named" });
    expect(ok.inferredSchema?.fields.map((f) => f.name)).toContain("name");
    expect(ok.fetchError).toBeUndefined();
    patchMock.mockResolvedValueOnce({ data: read("response-fetch-error.json") });
    const failed = await patchSourceConfig("src-1", { endpoint: "/fail" });
    expect(failed.fetchError).toEqual(expect.any(String));
    expect(failed.inferredSchema).toBeUndefined();
  });

  it("sends no request for an empty patch", async () => {
    await expect(patchSourceConfig("src-1", {})).rejects.toThrow(/nothing to save/i);
    expect(patchMock).not.toHaveBeenCalled();
  });
});
