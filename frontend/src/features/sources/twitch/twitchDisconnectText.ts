// HEL-2283: what disconnecting Twitch does, said before the button: in Settings (all of it) and in Add source (the first two sentences).

export const TWITCH_DISCONNECT_SUMMARY =
  "Disconnecting removes Helio's access to your Twitch account. Your Twitch sources stay, but they can't be read until you connect Twitch again.";

export const TWITCH_DISCONNECT_EFFECT = `${TWITCH_DISCONNECT_SUMMARY} Rows already saved stay until you delete the pipeline or dataset that holds them.`;
