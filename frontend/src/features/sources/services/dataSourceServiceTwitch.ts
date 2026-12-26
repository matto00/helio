import type { DataSource, InferredField } from "../types/dataSource";
import type { TwitchSourceConfigBody } from "../types/twitchSourceConfig";
import { httpClient } from "../../../services/httpClient";
import { withSourceColumns } from "./createEnvelope";

// HEL-2257: the Twitch create request. There is no infer and no connection test: each dataset's columns are fixed.

interface CreateTwitchResponse {
  source: DataSource;
  inferredSchema?: { fields: InferredField[] };
  fetchError: string | null;
}

export async function createTwitchSource(
  name: string,
  config: TwitchSourceConfigBody,
): Promise<CreateTwitchResponse> {
  const response = await httpClient.post<CreateTwitchResponse>("/api/sources", {
    name,
    type: "twitch",
    config,
  });
  return withSourceColumns(response.data);
}
