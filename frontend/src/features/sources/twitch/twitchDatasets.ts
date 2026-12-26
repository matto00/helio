// HEL-2257: the datasets of a Twitch source (the backend's `TwitchDataset`; pinned by shared-test-fixtures/twitch/wire.json).

export interface TwitchDatasetOption {
  value: string;
  label: string;
  /** What the dataset returns. */
  description: string;
}

export const TWITCH_DATASETS: readonly TwitchDatasetOption[] = [
  {
    value: "current_stream",
    label: "Current stream",
    description:
      "One row: whether you are live, your viewer count, the title, the category and when the stream started. Offline is a row with no viewers.",
  },
  {
    value: "channel_totals",
    label: "Channel totals",
    description: "One row: your follower count.",
  },
  {
    value: "recent_followers",
    label: "Recent followers",
    description: "Your newest followers, up to 100: display name and when they followed.",
  },
];

export function twitchDatasetLabel(value: string): string {
  return TWITCH_DATASETS.find((d) => d.value === value)?.label ?? value;
}
