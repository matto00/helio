// HEL-2271: the services that sign their deliveries, each in its own words. The server's scheme of the same id does the
// verifying; a new service is one entry here, one scheme object there and its id in the source schema.

import type { WebhookService } from "../../types/webhookSourceConfig";

export interface SigningService {
  label: string;
  /** `created`: Helio makes the secret and shows it once. `pasted`: the service shows it and the owner pastes it. */
  secret: "created" | "pasted";
  /** The add-source form: what opening the new source is for, ending "After creating it, open the source ...". */
  afterCreate: string;
  rowPathPlaceholder: string;
  rowPathHint: string;
  /** Set-up steps on the source's page, in the service's own words. */
  steps: readonly string[];
  /** What a `401` in the service's own log means. */
  rejected: string;
  /** The notice after the per-source limit refused a delivery: whether the events are lost, and what gets them back. */
  limited: { heading: string; outcome: string };
  /** What replacing the secret stops. */
  replaceWarning: string;
  /** What this service does that stores one event twice in `incremental` mode (HEL-606). */
  repeatNote: string;
}

export const SIGNING_SERVICES: Record<WebhookService, SigningService> = {
  github: {
    label: "GitHub",
    secret: "created",
    afterCreate: "to get its delivery URL, the set-up steps and the signing secret.",
    rowPathPlaceholder: "commits",
    rowPathHint:
      "Left empty, each event is one row. For push events, commits gives one row per commit.",
    steps: [
      "In your repository or organization on GitHub, open Settings, then Webhooks, then Add webhook.",
      "Payload URL: the delivery URL above. Content type: application/json.",
      "Secret: create one below and paste it into GitHub's Secret field.",
      "Choose “Let me select individual events”, pick one, then Add webhook. GitHub sends a ping, which shows here as a setup check.",
    ],
    rejected: "A 401 in GitHub's Recent Deliveries means the secret does not match.",
    limited: {
      heading: "Events were lost.",
      outcome:
        "GitHub does not send a refused delivery again by itself: open the webhook's Recent Deliveries and choose Redeliver.",
    },
    replaceWarning:
      "Replace the secret? The current one stops working at once: GitHub's deliveries are refused until you paste the new one into GitHub, and you can redeliver what failed.",
    repeatNote:
      "If you redeliver an event from GitHub that was already stored, its rows are added twice.",
  },
  stripe: {
    label: "Stripe",
    secret: "pasted",
    afterCreate:
      "to get its delivery URL and the set-up steps, and to paste the signing secret Stripe shows you.",
    rowPathPlaceholder: "data.object",
    rowPathHint:
      "Left empty, each event is one row. data.object gives the object the event is about.",
    steps: [
      "In Stripe's Dashboard, open Webhooks and add an endpoint with the delivery URL above.",
      "Choose the Snapshot payload style (Thin events hold only ids), and one event type.",
      "Reveal the endpoint's signing secret, which starts with whsec_, and paste it below. Test and live endpoints have different secrets.",
    ],
    rejected: "A 401 in Stripe's event delivery log means the secret does not match.",
    limited: {
      heading: "Delivery limit reached.",
      outcome: "Stripe sends it again by itself for up to 3 days.",
    },
    replaceWarning:
      "Replace the secret? Deliveries signed only with the current one are refused as soon as you save the new one.",
    repeatNote:
      "If Stripe retries an event that was already stored, for example after a timeout, its rows are added twice.",
  },
};
