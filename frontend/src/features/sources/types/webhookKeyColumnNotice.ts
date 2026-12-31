// HEL-2320: what the page says of a row key's columns that have never had a value.

import type { WebhookRowKeep, WebhookRowKey } from "./webhookSourceConfig";

/** The columns to name: those the API lists that are in the present key, so a status read before the key changed names none. */
export function columnsWithoutValue(
  listed: string[] | undefined,
  rowKey: WebhookRowKey | undefined,
): string[] {
  return (listed ?? []).filter((column) => rowKey?.columns.includes(column));
}

/** `"a"`, `"a" or "b"`, `"a", "b" or "c"`. */
function either(names: string[]): string {
  const quoted = names.map((name) => `"${name}"`);
  const last = quoted.pop() ?? "";
  return quoted.length > 0 ? `${quoted.join(", ")} or ${last}` : last;
}

/** What happens to new rows until the missing columns have a value. */
function meanwhile(missing: number, keep: WebhookRowKeep): string {
  const replaced = keep === "last" ? " and none is replaced" : "";
  return `Until ${missing === 1 ? "it" : "each of them"} has a value, every new row is added${replaced}.`;
}

/** `missing` is not empty. */
export function keyColumnNotice(missing: string[], rowKey: WebhookRowKey): string {
  const noun = missing.length === 1 ? "name" : "names";
  return `None of the stored rows has a value in the key column ${either(missing)}. Check the column ${noun}. ${meanwhile(missing.length, rowKey.keep)}`;
}
