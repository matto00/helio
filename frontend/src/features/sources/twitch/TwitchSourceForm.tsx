// HEL-2257: the Twitch source form, inside AddSourceModal for the `twitch` brand tile (behind the `twitchSource` flag): connect the
// account, pick a dataset, create. The form owns its Create button. There is no preview step: each dataset's columns are fixed.

import { useEffect, useRef, useState, type FormEvent } from "react";
import { useLocation } from "react-router-dom";

import "./TwitchSourceForm.css";
import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { extractErrorMessage } from "../../../services/extractErrorMessage";
import { InlineError } from "../../../shared/chrome/InlineError";
import { FormField, Select } from "../../../shared/ui/index";
import { useFeature } from "../../featureFlags/useFeature";
import { useToast } from "../../toasts/hooks/useToast";
import { OAuthGrantPanel } from "../oauthGrant/OAuthGrantPanel";
import { useOAuthGrant } from "../oauthGrant/useOAuthGrant";
import { createTwitchSource } from "../services/dataSourceService";
import { fetchSources, setSelectedSourceId } from "../state/sourcesSlice";
import type { BrandFormProps } from "../ui/brandForms";
import { redirectToTwitch } from "./externalRedirect";
import { TWITCH_DATASETS } from "./twitchDatasets";
import {
  TwitchGrantStartError,
  disconnectTwitchGrant,
  getTwitchGrantStatus,
  startTwitchGrant,
  type TwitchGrantStatus,
} from "./twitchGrantService";
import { saveTwitchCreatedSourceRecord, saveTwitchValuesRecord } from "./twitchReturnState";

const START_FAILED_MESSAGE = "Could not start the Twitch connection. Try again.";
const DISCONNECT_FAILED_MESSAGE = "Could not disconnect Twitch. Try again.";

/** Said before connecting and beside Disconnect: the form shows it in every state. */
export const TWITCH_PRIVACY_NOTE =
  "Recent followers are other people's names. Anyone a dashboard is shared with can see them. Rows a pipeline has already saved stay until you delete the whole pipeline, or the dataset that holds them; history copies also expire on their own. Removing only a step, an Output or a source does not delete them, and neither does disconnecting.";

interface CreatedUnread {
  id: string;
  name: string;
  fetchError: string;
}

export function TwitchSourceForm({
  brand,
  name,
  formId,
  onSubmitStart,
  onNameMissing,
  initial,
  nested,
  onCreated,
  onClose,
}: BrandFormProps) {
  const dispatch = useAppDispatch();
  const { push: pushToast } = useToast();
  const location = useLocation();
  const twitchOn = useFeature("twitchSource");
  const grant = useOAuthGrant<TwitchGrantStatus>(
    {
      getStatus: getTwitchGrantStatus,
      start: startTwitchGrant,
      disconnect: disconnectTwitchGrant,
      redirect: redirectToTwitch,
      isUnavailable: (err) => err instanceof TwitchGrantStartError && err.reason === "unavailable",
      startFailedMessage: START_FAILED_MESSAGE,
      disconnectFailedMessage: DISCONNECT_FAILED_MESSAGE,
    },
    twitchOn,
  );

  const [dataset, setDataset] = useState(initial?.dataset ?? TWITCH_DATASETS[0].value);
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // The source exists but its first read failed: the form does not offer Create a second time.
  const [unread, setUnread] = useState<CreatedUnread | null>(null);
  const unreadRef = useRef<HTMLDivElement>(null);
  const errorRef = useRef<HTMLParagraphElement>(null);

  // Each replaces or disables the button that had focus, which would otherwise fall to the page.
  useEffect(() => {
    if (unread) unreadRef.current?.focus();
  }, [unread]);
  useEffect(() => {
    if (error) errorRef.current?.focus();
  }, [error]);

  const userId = useAppSelector((state) => state.auth.currentUser?.id ?? null);
  const returnPath = `${location.pathname}${location.search}`;

  function connect() {
    void grant.connect(() => {
      // The record names its user; without a signed-in user there is nothing safe to keep.
      if (userId === null) return;
      if (unread) {
        saveTwitchCreatedSourceRecord(userId, returnPath, { id: unread.id, name: unread.name });
      } else {
        saveTwitchValuesRecord(
          userId,
          returnPath,
          brand.id,
          { name: name.trim(), dataset },
          Date.now(),
          nested === true,
        );
      }
    });
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    // A submit from a portalled dialog bubbles up to this form: only its own submit counts.
    if (event.target !== event.currentTarget) return;
    if (creating || unread || grant.status !== "connected") return;
    onSubmitStart?.();
    setError(null);
    if (!name.trim()) {
      onNameMissing("Name is required.");
      return;
    }
    setCreating(true);
    try {
      const { source, fetchError } = await createTwitchSource(name.trim(), { dataset });
      void dispatch(fetchSources());
      dispatch(setSelectedSourceId(source.id));
      if (fetchError) {
        setUnread({ id: source.id, name: source.name, fetchError });
        onCreated(source.id);
      } else {
        pushToast({ variant: "success", message: `Data source "${source.name}" created.` });
        onCreated(source.id);
        onClose();
      }
    } catch (err) {
      setError(extractErrorMessage(err, "Failed to create source."));
    } finally {
      setCreating(false);
    }
  }

  // HEL-2216 D7: nothing is shown or asked while the backend's answer for this user is off.
  if (!twitchOn) return null;

  const login = grant.details?.login;
  const panel = (
    <OAuthGrantPanel
      grant={grant}
      classBase="twitch-grant"
      wording={{
        product: "Twitch",
        account: "Twitch",
        connectedText: `Connected to Twitch as ${login ?? "your channel"}.`,
        invitation: grant.details?.reconnectNeeded
          ? `Your Twitch access for ${login ?? "your channel"} was revoked or expired. Reconnect to keep reading it.`
          : "Connect your Twitch account so Helio can read your channel's stream and followers. Helio asks for read-only access.",
        connectLabel: grant.details?.reconnectNeeded ? "Reconnect Twitch" : undefined,
      }}
      onConnect={connect}
      showReconnect={unread !== null}
    />
  );

  if (unread) {
    return (
      <div
        ref={unreadRef}
        tabIndex={-1}
        role="group"
        aria-label="Source created, not yet read"
        className="twitch-source-form__unread"
      >
        <InlineError
          error={`Created, but Twitch could not be read yet: ${unread.fetchError}`}
          variant="banner"
        />
        {panel}
        <div className="add-source-modal__actions">
          <button
            type="button"
            className="add-source-modal__btn add-source-modal__btn--primary"
            onClick={onClose}
          >
            Close
          </button>
        </div>
      </div>
    );
  }

  const selected = TWITCH_DATASETS.find((d) => d.value === dataset) ?? TWITCH_DATASETS[0];

  return (
    <form id={formId} className="twitch-source-form" noValidate onSubmit={handleSubmit}>
      {panel}
      <FormField label="Data" htmlFor="twitch-dataset" hint={selected.description}>
        <Select
          id="twitch-dataset"
          value={selected.value}
          options={TWITCH_DATASETS.map(({ value, label }) => ({ value, label }))}
          onChange={setDataset}
        />
      </FormField>
      <p className="twitch-source-form__note" data-testid="twitch-privacy-note">
        {TWITCH_PRIVACY_NOTE}
      </p>
      {error && (
        <p ref={errorRef} tabIndex={-1} className="add-source-modal__error" role="alert">
          {error}
        </p>
      )}
      <div className="add-source-modal__actions add-source-modal__wrap">
        <button type="button" className="add-source-modal__btn" onClick={onClose}>
          Cancel
        </button>
        <button
          type="submit"
          className="add-source-modal__btn add-source-modal__btn--primary"
          disabled={creating || grant.status !== "connected"}
        >
          {creating ? "Creating…" : "Create source"}
        </button>
      </div>
    </form>
  );
}
