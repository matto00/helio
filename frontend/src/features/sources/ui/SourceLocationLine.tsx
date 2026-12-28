// Where a source reads from, under its name on the detail panel. Display only: nothing here may decide a read, which is why it
// is apart from the panel (`billedKindGuard.test.ts` exempts this file, not the panel, from the source-kind comparison guard).

import { twitchDatasetLabel } from "../twitch/twitchDatasets";
import type { DataSource } from "../types/dataSource";
import { objectLocationText } from "../utils/objectMatchText";

function locationText(source: DataSource): string | null {
  switch (source.type) {
    case "twitch":
      return `${source.config.channel} · ${twitchDatasetLabel(source.config.dataset)}`;
    case "s3": {
      const endpoint = source.config.endpoint ? ` · ${source.config.endpoint}` : "";
      return `${objectLocationText("s3", source.config)} · ${source.config.region}${endpoint}`;
    }
    case "snowflake":
      return `${source.config.account} · Warehouse: ${source.config.warehouse} · Role: ${source.config.role}`;
    case "gcs":
      return `${objectLocationText("gs", source.config)} · Service account: ${source.config.clientEmail}`;
    default:
      return null;
  }
}

export function SourceLocationLine({ source }: { source: DataSource }) {
  const text = locationText(source);
  if (text === null) return null;
  return (
    <span className="source-detail-panel__type source-detail-panel__type--location">{text}</span>
  );
}
