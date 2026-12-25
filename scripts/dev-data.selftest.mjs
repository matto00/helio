// HEL-2254: the dev data teardown commands against a throwaway Postgres cluster that this file creates on a free
// port, migrates with the repo's migrations and deletes. It never connects to 5432. It needs initdb and psql
// (16 or later) and fails, never skips, without them.
import { after, before, describe } from "node:test";
import { deleteCases } from "./dev-data/selftest/cases-delete.mjs";
import { lookupCases } from "./dev-data/selftest/cases-lookup.mjs";
import { refusalCases } from "./dev-data/selftest/cases-refusals.mjs";
import { savedRowCases } from "./dev-data/selftest/cases-saved-rows.mjs";
import { settingCases } from "./dev-data/selftest/cases-setting.mjs";
import { startCluster } from "./dev-data/selftest/harness.mjs";

describe("dev data teardown commands", () => {
  const context = {};
  before(async () => {
    context.cluster = await startCluster();
  });
  after(() => context.cluster?.stop());
  deleteCases(context);
  savedRowCases(context);
  settingCases(context);
  refusalCases(context);
  lookupCases(context);
});
