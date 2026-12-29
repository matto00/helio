// HEL-609 D11: what a repeated delivery does, in the sender's own words, under the row key and the skip setting.

import type { WebhookRowKeep, WebhookService } from "./webhookSourceConfig";

export type WebhookSender = "own" | WebhookService;

const LEADS: Record<WebhookSender, string> = {
  own: "If a sender repeats a delivery, for example after a timeout, ",
  github: "If you redeliver an event from GitHub that was already stored, ",
  stripe: "If Stripe retries an event that was already stored, for example after a timeout, ",
};

const REMEMBERED = "The last 10,000 deliveries are remembered.";

function outcome(sender: WebhookSender, keep: WebhookRowKeep | undefined, skip: boolean): string {
  if (skip) {
    return sender === "own"
      ? `it is skipped if both carry the same Idempotency-Key header. ${REMEMBERED} A delivery without that header is treated as new.`
      : `it is skipped. ${REMEMBERED}`;
  }
  if (keep === "first") return "its rows are left out if their keys are still stored.";
  if (keep === "last") {
    return "its rows replace the ones with the same key, which can put an older state back. To prevent that, turn on Skip repeated deliveries.";
  }
  return "its rows are added twice.";
}

export function repeatText(
  sender: WebhookSender,
  keep: WebhookRowKeep | undefined,
  skip: boolean,
): string {
  const sentences = [LEADS[sender] + outcome(sender, keep, skip)];
  if (keep !== undefined && !skip) sentences.push("Rows without a key are added twice.");
  if (keep === "last") {
    sentences.push(
      "The newest row is the last to arrive: an event that arrives late can put an older state back.",
    );
  }
  return sentences.join(" ");
}
