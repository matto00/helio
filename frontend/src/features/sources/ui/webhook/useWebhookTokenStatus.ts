// HEL-604: the credential state and last delivery of one webhook source. It never holds a token or secret value.

import { useCallback, useEffect, useState } from "react";

import { extractErrorMessage } from "../../../../services/extractErrorMessage";
import { fetchWebhookTokenStatus } from "../../services/dataSourceServiceWebhook";
import type { WebhookTokenStatus } from "../../types/webhookSourceConfig";

/** `credential` is what the source takes, as the load failure names it ("token" or "signing secret", HEL-2271). */
export function useWebhookTokenStatus(sourceId: string, credential: string) {
  const [status, setStatus] = useState<WebhookTokenStatus | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let current = true;
    fetchWebhookTokenStatus(sourceId).then(
      (loaded) => {
        if (current) setStatus(loaded);
      },
      (err: unknown) => {
        if (current) {
          setLoadError(extractErrorMessage(err, `Failed to load the ${credential} status.`));
        }
      },
    );
    return () => {
      current = false;
    };
  }, [sourceId, credential, attempt]);

  const retry = useCallback(() => {
    setLoadError(null);
    setAttempt((n) => n + 1);
  }, []);
  return { status, setStatus, loadError, retry };
}
