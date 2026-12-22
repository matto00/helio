// HEL-514 / HEL-2203: the tool description states the read bounds the backend enforces (SourceReadLimits: DefaultRowCap 1,000 at line 14,
// MaxHeaderColumns 1,000 at 139, MaxHeaderNameChars 1,000 at 142, MaxSameHashNames 8 at 145, MaxJsonValues 750,000 at 23,
// MaxResponseBytesCeiling 16 MiB = 16,777,216 at 20; checked after the HEL-2211 merge).

import { GOOGLE_SHEETS_SOURCE_DESCRIPTION } from "./googleSheetsSource.js";

describe("create_google_sheets_data_source description", () => {
  it("states the HEL-2203 read bounds (rows 1,000, columns 1,000, name 1,000 chars, cells 750,000, same-hash 8)", () => {
    const d = GOOGLE_SHEETS_SOURCE_DESCRIPTION;
    for (const needle of [
      "first 1,000 rows",
      "1,000 columns",
      "over 1,000 characters",
      "750,000 cells",
      "16,777,216 name characters",
      "8 column names",
      "rowCapNotice",
    ]) {
      expect(d).toContain(needle);
    }
  });
});
