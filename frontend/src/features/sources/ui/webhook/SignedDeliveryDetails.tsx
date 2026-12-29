// HEL-2271: the part of a signed source's page below the delivery URL: set-up steps, the secret and what became of
// the last verified delivery.

import type { WebhookTokenStatus } from "../../types/webhookSourceConfig";
import { SigningSecretControls } from "./SigningSecretControls";
import type { SigningService } from "./signingServices";

const when = (iso: string) => new Date(iso).toLocaleString();

const rows = (n: number) => `${n.toLocaleString()} ${n === 1 ? "row" : "rows"}`;

const LIMIT_NOTICE_MS = 7 * 24 * 60 * 60 * 1000;

/** The server keeps the last limit refusal until the secret is replaced; an old warning would read as current. */
const recent = (iso: string) => Date.now() - Date.parse(iso) < LIMIT_NOTICE_MS;

/** A stored result and the payload it stored carry the same time. An empty delivery in `incremental` mode stores none; one that added
 *  nothing because its rows or id were known carries the time of `lastUnchangedAt` (HEL-609). */
function resultText({ lastResult, lastDelivery, dedupe }: WebhookTokenStatus): string {
  if (!lastResult) return "No verified delivery yet.";
  const at = when(lastResult.at);
  switch (lastResult.result) {
    case "stored":
      if (dedupe?.lastUnchangedAt === lastResult.at) return `Received ${at}, nothing new to add.`;
      return lastDelivery?.receivedAt === lastResult.at
        ? `Stored, ${at}.`
        : `Received ${at}, no rows.`;
    case "setup_check":
      return `Setup check (ping) received ${at}. Nothing was stored.`;
    case "refused":
      return `Refused ${at}: ${lastResult.reason ?? "no reason was recorded"}`;
  }
}

interface SignedDeliveryDetailsProps {
  sourceId: string;
  service: SigningService;
  status: WebhookTokenStatus;
  onChange: (status: WebhookTokenStatus) => void;
  deliveriesOn: boolean;
  /** HEL-609: with a row key the stored number is the rows kept, not the rows received. */
  keyed: boolean;
}

export function SignedDeliveryDetails({
  sourceId,
  service,
  status,
  onChange,
  deliveriesOn,
  keyed,
}: SignedDeliveryDetailsProps) {
  const last = status.lastDelivery;
  return (
    <>
      <div role="group" aria-label={`Set up in ${service.label}`}>
        <h5 className="eyebrow webhook-delivery__label">Set up in {service.label}</h5>
        <ol className="webhook-delivery__steps">
          {service.steps.map((step) => (
            <li key={step}>{step}</li>
          ))}
        </ol>
      </div>

      <SigningSecretControls
        sourceId={sourceId}
        service={service}
        status={status}
        onChange={onChange}
        deliveriesOn={deliveriesOn}
      />

      <h5 className="eyebrow webhook-delivery__label">Last result</h5>
      <p className="webhook-delivery__text">{resultText(status)}</p>
      {status.lastLimitedAt && recent(status.lastLimitedAt) && (
        <div className="webhook-delivery__notice">
          <p className="webhook-delivery__text">
            <strong>{service.limited.heading}</strong> A delivery was refused{" "}
            {when(status.lastLimitedAt)} because too many arrived in a minute.{" "}
            {service.limited.outcome}
          </p>
        </div>
      )}
      <p className="webhook-delivery__text">
        {last
          ? `Last stored delivery: ${rows(last.rowCount)}${keyed ? " added" : ""}, received ${when(last.receivedAt)}`
          : "Nothing stored yet."}
      </p>
      <p className="webhook-delivery__text">
        {service.rejected} Helio records nothing about a request it cannot verify. A delivery holds
        up to 10,000 rows and 2 MiB.
      </p>
    </>
  );
}
