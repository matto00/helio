// HEL-604: how to send rows to a webhook source, on its detail page. The caller keys this by source id, so a token or
// secret shown for one source is dropped with that source's section.

import "./WebhookDeliverySection.css";
import { apiUrl } from "../../../../services/apiUrl";
import { InlineError } from "../../../../shared/chrome/InlineError";
import { useFeature } from "../../../featureFlags/useFeature";
import { Spinner } from "../../../../shared/ui/Spinner";
import { columnsWithoutValue } from "../../types/webhookKeyColumnNotice";
import { repeatText } from "../../types/webhookRepeatText";
import type {
  WebhookRowKey,
  WebhookService,
  WebhookSyncMode,
} from "../../types/webhookSourceConfig";
import { CopyButton } from "./CopyButton";
import { exampleRequest, TOKEN_PLACEHOLDER } from "./exampleRequest";
import { SignedDeliveryDetails } from "./SignedDeliveryDetails";
import { SIGNING_SERVICES } from "./signingServices";
import { useWebhookTokenStatus } from "./useWebhookTokenStatus";
import { WebhookDuplicatesPanel } from "./WebhookDuplicatesPanel";
import { removedSettings, WebhookStoredRowsPanel } from "./WebhookStoredRowsPanel";
import { WebhookTokenControls } from "./WebhookTokenControls";

interface WebhookDeliverySectionProps {
  sourceId: string;
  rootSelector?: string;
  syncMode?: WebhookSyncMode;
  /** HEL-2271: set for a source whose deliveries are signed by a service. */
  service?: WebhookService;
  /** HEL-609: the duplicate settings of a source that adds rows. */
  rowKey?: WebhookRowKey;
  skipRepeatedDeliveries?: boolean;
}

export function WebhookDeliverySection({
  sourceId,
  rootSelector,
  syncMode = "replace",
  service,
  rowKey,
  skipRepeatedDeliveries = false,
}: WebhookDeliverySectionProps) {
  const credential = service ? "signing secret" : "token";
  const { status, setStatus, loadError, retry } = useWebhookTokenStatus(sourceId, credential);
  // Off: the server refuses deliveries and new credentials; the source, its rows and any credential are kept.
  const deliveriesOn = useFeature("webhookSource");
  // The API's own origin when the app is served from another one (production); this page's origin otherwise.
  const url = new URL(apiUrl(`/api/ingest/webhook/${sourceId}`), window.location.origin).href;
  const last = status?.lastDelivery;
  const signing = service ? SIGNING_SERVICES[service] : undefined;
  const sender = service ?? "own";
  // HEL-2320: with a key column that has never had a value nothing is compared, so a repeat is told as for no key.
  const nothingCompared =
    columnsWithoutValue(status?.dedupe?.keyColumnsWithoutValue, rowKey).length > 0;
  const repeatKeep = nothingCompared ? undefined : rowKey?.keep;
  const unchanged = status?.dedupe?.lastUnchangedAt;
  // HEL-609 D11: a token source has no result, so a later delivery that added nothing is said beside the last stored one.
  const addedNothing = unchanged && (!last || Date.parse(unchanged) > Date.parse(last.receivedAt));

  return (
    <section className="webhook-delivery" aria-label="Incoming webhook">
      <h4 className="eyebrow source-detail-panel__section-title">Incoming webhook</h4>
      <p className="webhook-delivery__text">
        {signing ? signing.label : "Another system"} sends rows to this source with an HTTP POST,
        and each delivery{" "}
        {syncMode === "incremental" ? "adds its rows to the stored ones" : "replaces all of them"}
        {!signing
          ? ""
          : syncMode === "incremental"
            ? ". Choose one event type per source in the service"
            : ", so only the newest event is kept: choose one event type per source in the service, or add to the existing rows below"}
        . This is not the pipeline run hook, which starts a run and takes no data.
      </p>

      {!deliveriesOn && (
        <div className="webhook-delivery__notice">
          <p className="webhook-delivery__text">
            <strong>Deliveries are turned off for this account.</strong> Senders get 401. The source
            and its stored rows are kept.
          </p>
        </div>
      )}

      <h5 className="eyebrow webhook-delivery__label">Delivery URL</h5>
      <div className="webhook-delivery__row">
        <code className="webhook-delivery__url" data-testid="webhook-url">
          {url}
        </code>
        <CopyButton value={url} what="Delivery URL" label="Copy delivery URL" />
      </div>

      {loadError !== null ? (
        <InlineError error={loadError} variant="banner" onRetry={retry} />
      ) : status === null ? (
        <div role="status" aria-label={`Loading ${credential} status`}>
          <Spinner />
        </div>
      ) : signing ? (
        <SignedDeliveryDetails
          sourceId={sourceId}
          service={signing}
          status={status}
          onChange={setStatus}
          deliveriesOn={deliveriesOn}
          keyed={rowKey !== undefined}
        />
      ) : (
        <>
          <WebhookTokenControls
            sourceId={sourceId}
            status={status}
            onChange={setStatus}
            deliveriesOn={deliveriesOn}
          />
          <h5 className="eyebrow webhook-delivery__label">Last delivery</h5>
          <p className="webhook-delivery__text">
            {last
              ? // With a row key the stored number is the rows kept, which can be fewer than the rows received.
                `${last.rowCount.toLocaleString()} ${last.rowCount === 1 ? "row" : "rows"}${rowKey ? " added" : ""}, received ${new Date(last.receivedAt).toLocaleString()}`
              : "No deliveries yet."}
          </p>
          {addedNothing && (
            <p className="webhook-delivery__text">
              {last ? "A later delivery" : "A delivery"}, received{" "}
              {new Date(unchanged).toLocaleString()}, added nothing new.
            </p>
          )}
        </>
      )}
      {status?.stored && (
        <WebhookStoredRowsPanel
          sourceId={sourceId}
          syncMode={syncMode}
          repeatNote={repeatText(sender, repeatKeep, skipRepeatedDeliveries)}
          removed={removedSettings(rowKey !== undefined, skipRepeatedDeliveries)}
          stored={status.stored}
          canSwitch={deliveriesOn}
          onStatus={setStatus}
        />
      )}

      {status && syncMode === "incremental" && (
        <WebhookDuplicatesPanel
          sourceId={sourceId}
          sender={sender}
          rootSelector={rootSelector}
          rowKey={rowKey}
          skip={skipRepeatedDeliveries}
          status={status}
          canEdit={deliveriesOn}
          onStatus={setStatus}
        />
      )}

      {!signing && (
        <div role="group" aria-label="Example request">
          <h5 className="eyebrow webhook-delivery__label">Example request</h5>
          <pre className="webhook-delivery__example">
            {exampleRequest(url, rootSelector, skipRepeatedDeliveries)}
          </pre>
          <p className="webhook-delivery__text">
            Replace {TOKEN_PLACEHOLDER} with the token. The sender must be able to set an
            Authorization header. For GitHub or Stripe, which sign their requests instead, create a
            source for that service; other senders that only sign (HMAC) are not supported. A
            delivery holds up to 10,000 rows and 2 MiB, and too many in a minute are refused with
            429.
          </p>
        </div>
      )}
    </section>
  );
}
