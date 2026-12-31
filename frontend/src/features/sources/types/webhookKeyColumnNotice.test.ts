// HEL-2320: every row of the change's text table, and which columns the page may name.

import { columnsWithoutValue, keyColumnNotice } from "./webhookKeyColumnNotice";
import type { WebhookRowKeep } from "./webhookSourceConfig";

const head = (names: string, noun: "name" | "names") =>
  `None of the stored rows has a value in the key column ${names}. Check the column ${noun}. `;
const ONE = head('"shpo"', "name");
const TWO = head('"shpo" or "ordr"', "names");

describe("the notice of a key column that has never had a value", () => {
  it.each([
    [
      "last",
      ["shpo"],
      ["shpo", "n"],
      ONE + "Until it has a value, every new row is added and none is replaced.",
    ],
    [
      "last",
      ["shpo", "ordr"],
      ["shpo", "ordr", "n"],
      TWO + "Until each of them has a value, every new row is added and none is replaced.",
    ],
    ["first", ["shpo"], ["shpo", "n"], ONE + "Until it has a value, every new row is added."],
    [
      "first",
      ["shpo", "ordr"],
      ["shpo", "ordr", "n"],
      TWO + "Until each of them has a value, every new row is added.",
    ],
    ["first", ["shpo"], ["shpo"], ONE + "Until it has a value, every new row is added."],
    [
      "first",
      ["shpo", "ordr"],
      ["shpo", "ordr"],
      TWO + "Until each of them has a value, every new row is added.",
    ],
  ] as const)("keeping the %s row, without %j of %j", (keep, missing, columns, said) => {
    const key = { columns: [...columns], keep: keep as WebhookRowKeep };
    expect(keyColumnNotice([...missing], key)).toBe(said);
  });

  it("lists three names with commas and a last or", () => {
    expect(keyColumnNotice(["a", "b", "c"], { columns: ["a", "b", "c"], keep: "last" })).toContain(
      'in the key column "a", "b" or "c". Check the column names.',
    );
  });
});

describe("the columns to name", () => {
  const key = { columns: ["shop", "order"], keep: "last" as const };

  it("are the listed ones that are in the present key", () => {
    expect(columnsWithoutValue(["shpo", "order"], key)).toEqual(["order"]);
  });

  it("are none without a list or without a key", () => {
    expect(columnsWithoutValue(undefined, key)).toEqual([]);
    expect(columnsWithoutValue(["shop"], undefined)).toEqual([]);
  });
});
