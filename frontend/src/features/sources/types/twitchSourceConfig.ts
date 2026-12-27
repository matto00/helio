// HEL-2257: the `twitch` source's config (schemas/sources/twitch-source-response.schema.json). A create sends only `dataset`; the server
// records the channel from the user's own grant.

export interface TwitchSourceConfigBody {
  dataset: string;
}

export interface TwitchSourceConfig {
  dataset: string;
  broadcasterId: string;
  channel: string;
}
