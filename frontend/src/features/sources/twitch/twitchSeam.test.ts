// HEL-2257: the frontend's half of the seam fixture the backend's TwitchWireSeamSpec reads.

import wire from "../../../../../shared-test-fixtures/twitch/wire.json";
import { httpClient } from "../../../services/httpClient";
import { TWITCH_DATASETS } from "./twitchDatasets";
import { getTwitchGrantStatus } from "./twitchGrantService";

describe("the Twitch wire shapes", () => {
  it("offers exactly the backend's datasets", () => {
    expect(TWITCH_DATASETS.map((d) => d.value)).toEqual(wire.datasets);
  });

  it("reads the backend's status answers", async () => {
    const get = jest
      .spyOn(httpClient, "get")
      .mockResolvedValue({ data: wire.grantStatusReconnect });
    await expect(getTwitchGrantStatus()).resolves.toMatchObject({
      connected: false,
      reconnectNeeded: true,
      login: "streamer_one",
    });
    get.mockRestore();
  });
});
