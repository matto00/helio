// HEL-604: the token state and last delivery of one webhook source. It never holds a token value.

import { useCallback, useEffect, useState } from "react";

import { extractErrorMessage } from "../../../../services/extractErrorMessage";
import { fetchWebhookTokenStatus } from "../../services/dataSourceServiceWebhook";
import type { WebhookTokenStatus } from "../../types/webhookSourceConfig";

export function useWebhookTokenStatus(sourceId: string) {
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
        if (current) setLoadError(extractErrorMessage(err, "Failed to load the token status."));
      },
    );
    return () => {
      current = false;
    };
  }, [sourceId, attempt]);

  const retry = useCallback(() => {
    setLoadError(null);
    setAttempt((n) => n + 1);
  }, []);
  return { status, setStatus, loadError, retry };
}
