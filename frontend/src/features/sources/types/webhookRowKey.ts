// HEL-609 D12: the key columns as typed, one name per line (a name may hold a comma), under the server's limits.

import type { WebhookService } from "./webhookSourceConfig";

const MAX_COLUMNS = 10;
const MAX_NAME = 1000;

/** Where each sender's example id sits in the body it sends. */
const EXAMPLE_IDS: Record<"own" | WebhookService, string> = {
  own: "id",
  github: "issue.id",
  stripe: "data.object.id",
};

/** The example key column under a row path: what is left of the id's place inside that path, or `id` for rows taken from elsewhere. */
export function exampleKeyColumn(sender: "own" | WebhookService, rowPath = ""): string {
  const place = EXAMPLE_IDS[sender];
  if (rowPath === "") return place;
  return place.startsWith(`${rowPath}.`) ? place.slice(rowPath.length + 1) : "id";
}

export function parseKeyColumns(text: string): { columns: string[]; problem: string | null } {
  const columns = text
    .split("\n")
    .map((line) => line.trim())
    .filter((line) => line !== "");
  const problem =
    columns.length > MAX_COLUMNS
      ? `A row key has at most ${MAX_COLUMNS} columns.`
      : new Set(columns).size !== columns.length
        ? "Each key column can be named once."
        : columns.some((name) => name.length > MAX_NAME)
          ? `A column name can be at most ${MAX_NAME.toLocaleString("en-US")} characters.`
          : null;
  return { columns, problem };
}
