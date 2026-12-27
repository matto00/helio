// HEL-606: the client states the server's row cap. `shared-test-fixtures/webhook-stored-rows-cap.json` is asserted here and on
// `StoredRowsCap.Default` (`StoredRowsPriceSpec`), so one cannot change without the other.

import fixture from "../../../../../shared-test-fixtures/webhook-stored-rows-cap.json";
import { WEBHOOK_CAP_NOTE, WEBHOOK_STORED_ROW_CAP } from "./webhookSourceConfig";

it("states the row cap the server enforces", () => {
  expect(WEBHOOK_STORED_ROW_CAP).toBe(fixture.maxRows);
  expect(WEBHOOK_CAP_NOTE).toContain(fixture.maxRows.toLocaleString("en-US"));
});
