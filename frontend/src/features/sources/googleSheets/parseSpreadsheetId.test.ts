import { parseSpreadsheetId } from "./parseSpreadsheetId";

describe("parseSpreadsheetId", () => {
  const ID = "1AbC_dEf-123XYZ";

  it("accepts a bare id, trimmed", () => {
    expect(parseSpreadsheetId(ID)).toBe(ID);
    expect(parseSpreadsheetId(`  ${ID}\n`)).toBe(ID);
  });

  it.each([
    `https://docs.google.com/spreadsheets/d/${ID}/edit`,
    `https://docs.google.com/spreadsheets/d/${ID}/edit#gid=0`,
    `https://docs.google.com/spreadsheets/d/${ID}/edit?usp=sharing`,
    `https://docs.google.com/spreadsheets/d/${ID}`,
    `https://docs.google.com/spreadsheets/d/${ID}/`,
    `https://docs.google.com/spreadsheets/u/0/d/${ID}/edit`,
  ])("takes the id out of the Sheets URL %s", (url) => {
    expect(parseSpreadsheetId(url)).toBe(ID);
  });

  it.each([
    "",
    "   ",
    "has space",
    "id/with/slash",
    "https://example.com/spreadsheets/d/abc/edit",
    "https://docs.google.com/document/d/abc/edit",
    "https://docs.google.com/spreadsheets/",
    "javascript:alert(1)",
  ])("returns null for %j", (input) => {
    expect(parseSpreadsheetId(input)).toBeNull();
  });
});
