// HEL-604: the webhook source requests.

import { httpClient } from "../../../services/httpClient";
import {
  createWebhookSource,
  createWebhookToken,
  fetchWebhookTokenStatus,
  revokeWebhookToken,
} from "./dataSourceServiceWebhook";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), delete: jest.fn() },
}));

const get = jest.mocked(httpClient.get);
const post = jest.mocked(httpClient.post);
const del = jest.mocked(httpClient.delete);

beforeEach(() => jest.clearAllMocks());

it("creates a webhook source with its row path only when one is given", async () => {
  post.mockResolvedValue({ data: {} });
  await createWebhookSource("Orders", "data.items");
  await createWebhookSource("Orders");
  expect(post.mock.calls).toEqual([
    ["/api/sources", { name: "Orders", type: "webhook", config: { rootSelector: "data.items" } }],
    ["/api/sources", { name: "Orders", type: "webhook", config: {} }],
  ]);
});

it("reads, creates and revokes the token on the source's own path", async () => {
  get.mockResolvedValue({ data: { active: false } });
  post.mockResolvedValue({ data: { token: "t", createdAt: "c" } });
  del.mockResolvedValue({ data: undefined });
  await fetchWebhookTokenStatus("s1");
  await createWebhookToken("s1");
  await revokeWebhookToken("s1");
  expect(get).toHaveBeenCalledWith("/api/data-sources/s1/ingest-token");
  expect(post).toHaveBeenCalledWith("/api/data-sources/s1/ingest-token");
  expect(del).toHaveBeenCalledWith("/api/data-sources/s1/ingest-token");
});
