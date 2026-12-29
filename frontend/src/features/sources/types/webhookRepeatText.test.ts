// HEL-609 D11: every row of the repeat-text table, for the three senders.

import { repeatText } from "./webhookRepeatText";

const OWN = "If a sender repeats a delivery, for example after a timeout, ";
const GITHUB = "If you redeliver an event from GitHub that was already stored, ";
const STRIPE = "If Stripe retries an event that was already stored, for example after a timeout, ";

const ADDED = "its rows are added twice.";
const LEFT_OUT = "its rows are left out if their keys are still stored.";
const REPLACED = "its rows replace the ones with the same key, which can put an older state back.";
const POINT = " To prevent that, turn on Skip repeated deliveries.";
const SKIPPED = "it is skipped. The last 10,000 deliveries are remembered.";
const SKIPPED_OWN =
  "it is skipped if both carry the same Idempotency-Key header. The last 10,000 deliveries are remembered. A delivery without that header is treated as new.";
const NO_KEY = " Rows without a key are added twice.";
const NEWEST =
  " The newest row is the last to arrive: an event that arrives late can put an older state back.";

describe("what a repeated delivery does", () => {
  it.each([
    ["own", undefined, false, OWN + ADDED],
    ["own", "first", false, OWN + LEFT_OUT + NO_KEY],
    ["own", "last", false, OWN + REPLACED + POINT + NO_KEY + NEWEST],
    ["own", undefined, true, OWN + SKIPPED_OWN],
    ["own", "first", true, OWN + SKIPPED_OWN],
    ["own", "last", true, OWN + SKIPPED_OWN + NEWEST],
    ["github", undefined, false, GITHUB + ADDED],
    ["github", "first", false, GITHUB + LEFT_OUT + NO_KEY],
    ["github", "last", false, GITHUB + REPLACED + POINT + NO_KEY + NEWEST],
    ["github", undefined, true, GITHUB + SKIPPED],
    ["github", "first", true, GITHUB + SKIPPED],
    ["github", "last", true, GITHUB + SKIPPED + NEWEST],
    ["stripe", undefined, false, STRIPE + ADDED],
    ["stripe", "first", false, STRIPE + LEFT_OUT + NO_KEY],
    ["stripe", "last", false, STRIPE + REPLACED + POINT + NO_KEY + NEWEST],
    ["stripe", undefined, true, STRIPE + SKIPPED],
    ["stripe", "first", true, STRIPE + SKIPPED],
    ["stripe", "last", true, STRIPE + SKIPPED + NEWEST],
  ] as const)("%s, key %s, skip %s", (sender, keep, skip, expected) => {
    expect(repeatText(sender, keep, skip)).toBe(expected);
  });
});
