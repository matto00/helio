// HEL-604: how to send rows to a webhook source, on its detail page. The caller keys this by source id, so a token shown for one source
// is dropped with that source's section.

import "./WebhookDeliverySection.css";
import { apiUrl } from "../../../../services/apiUrl";
import { InlineError } from "../../../../shared/chrome/InlineError";
import { useFeature } from "../../../featureFlags/useFeature";
import { Spinner } from "../../../../shared/ui/Spinner";
import { CopyButton } from "./CopyButton";
import type { WebhookSyncMode } from "../../types/webhookSourceConfig";
import { exampleRequest, TOKEN_PLACEHOLDER } from "./exampleRequest";
import { useWebhookTokenStatus } from "./useWebhookTokenStatus";
import { WebhookStoredRowsPanel } from "./WebhookStoredRowsPanel";
import { WebhookTokenControls } from "./WebhookTokenControls";

interface WebhookDeliverySectionProps {
  sourceId: string;
  rootSelector?: string;
  syncMode?: WebhookSyncMode;
}

export function WebhookDeliverySection({
  sourceId,
  rootSelector,
  syncMode = "replace",
}: WebhookDeliverySectionProps) {
  const { status, setStatus, loadError, retry } = useWebhookTokenStatus(sourceId);
  // Off: the server refuses deliveries and token creation; the source, its rows and any token are kept.
  const deliveriesOn = useFeature("webhookSource");
  // The API's own origin when the app is served from another one (production); this page's origin otherwise.
  const url = new URL(apiUrl(`/api/ingest/webhook/${sourceId}`), window.location.origin).href;
  const last = status?.lastDelivery;

  return (
    <section className="webhook-delivery" aria-label="Incoming webhook">
      <h4 className="eyebrow source-detail-panel__section-title">Incoming webhook</h4>
      <p className="webhook-delivery__text">
        Another system sends rows to this source with an HTTP POST, and each delivery{" "}
        {syncMode === "incremental" ? "adds its rows to the stored ones" : "replaces all of them"}.
        This is not the pipeline run hook, which starts a run and takes no data.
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
        <div role="status" aria-label="Loading token status">
          <Spinner />
        </div>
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
              ? `${last.rowCount.toLocaleString()} ${last.rowCount === 1 ? "row" : "rows"}, received ${new Date(last.receivedAt).toLocaleString()}`
              : "No deliveries yet."}
          </p>
          {status.stored && (
            <WebhookStoredRowsPanel
              sourceId={sourceId}
              syncMode={syncMode}
              stored={status.stored}
              canSwitch={deliveriesOn}
              onStatus={setStatus}
            />
          )}
        </>
      )}

      <div role="group" aria-label="Example request">
        <h5 className="eyebrow webhook-delivery__label">Example request</h5>
        <pre className="webhook-delivery__example">{exampleRequest(url, rootSelector)}</pre>
        <p className="webhook-delivery__text">
          Replace {TOKEN_PLACEHOLDER} with the token. The sender must be able to set an
          Authorization header; senders that only sign their requests (HMAC) are not supported. A
          delivery holds up to 10,000 rows and 2 MiB, and too many in a minute are refused with 429.
        </p>
      </div>
    </section>
  );
}
