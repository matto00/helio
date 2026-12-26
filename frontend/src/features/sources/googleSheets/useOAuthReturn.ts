// HEL-514 D6: the landing a provider's consent callback redirects the browser to, `/home?googleSheets=<status>` (HEL-2257: or
// `/home?twitch=<status>`), and the life of the Add source reopen it may set. One hook, called once from the authenticated shell.
//
// The landing is consumed ONCE per page load (a ref guard, as `OAuthCallbackPage`'s `calledRef`): StrictMode's second effect run must not
// take the "nothing saved" path. It is consumed only once the signed-in user is known (the saved record names its user), so a valid
// record is not lost while auth loads; `ProtectedRoute` mounts the shell only after the session check resolved, and the hook also waits
// on `userId` itself. Nothing opens the modal by watching a flag flip: this only stores the reopen, and both redux hosts derive the open.

import { useEffect, useRef } from "react";
import { useLocation, useNavigate } from "react-router-dom";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { useFeature } from "../../featureFlags/useFeature";
import { useToast } from "../../toasts/hooks/useToast";
import { RETURN_MAX_AGE_MS, type ReturnNotice } from "../oauthGrant/returnRecord";
import { reopenFor, reopenPathname } from "../state/addSourceReopen";
import { clearAddSourceReopen, setAddSourceReopen } from "../state/sourcesSlice";
import { takeTwitchReturnRecord, twitchReturnNotice } from "../twitch/twitchReturnState";
import { returnNotice, takeReturnRecord } from "./googleSheetsReturnState";

export function useOAuthReturn(): void {
  const dispatch = useAppDispatch();
  const navigate = useNavigate();
  const location = useLocation();
  const { push } = useToast();
  const userId = useAppSelector((state) => state.auth.currentUser?.id ?? null);
  const sheetsOn = useFeature("googleSheets");
  const twitchOn = useFeature("twitchSource");
  const reopen = useAppSelector((state) => state.sources.addSourceReopen ?? null);
  const consumed = useRef(false);
  const reached = useRef(false);

  // Consume the landing.
  useEffect(() => {
    const params = new URLSearchParams(location.search);
    const provider = params.has("googleSheets") ? "googleSheets" : "twitch";
    const status = params.get(provider);
    if (status === null || userId === null || consumed.current) return;
    consumed.current = true;
    params.delete(provider);
    const rest = params.toString();
    const clear = () =>
      navigate({ pathname: location.pathname, search: rest ? `?${rest}` : "" }, { replace: true });
    const landing =
      provider === "twitch"
        ? { on: twitchOn, record: takeTwitchReturnRecord(userId), notice: twitchReturnNotice }
        : { on: sheetsOn, record: takeReturnRecord(userId), notice: returnNotice };
    // HEL-2216 D7: with the flag off for this user a landing is stale (a bookmark, an old tab): spend the saved record, clear the
    // parameter, and say or open nothing.
    if (!landing.on) {
      clear();
      return;
    }
    const { record } = landing;
    // Each provider's notice reads only the record's kind and created source, which both providers' records share.
    const notice: ReturnNotice = (
      landing.notice as (status: string, saved: typeof record) => ReturnNotice
    )(status, record);
    push({ variant: notice.tone, message: notice.message });
    if (record === null) {
      clear();
      return;
    }
    if (record.kind === "values") {
      dispatch(
        setAddSourceReopen({
          brandId: record.brandId,
          values: record.values,
          returnPath: record.returnPath,
          nested: record.nested,
          savedAt: record.savedAt,
        }),
      );
    }
    navigate(record.returnPath, { replace: true });
  }, [location.pathname, location.search, userId, sheetsOn, twitchOn, dispatch, navigate, push]);

  // Leaving the saved route after reaching it ends the reopen (pathnames only: a search change on the same page is not leaving). The
  // clearing is tracked here, in the shell, and not in `SourcesPage`'s unmount cleanup, which StrictMode runs at mount.
  useEffect(() => {
    if (reopen === null) {
      reached.current = false;
      return;
    }
    if (location.pathname === reopenPathname(reopen)) reached.current = true;
    else if (reached.current) dispatch(clearAddSourceReopen());
  }, [reopen, location.pathname, dispatch]);

  // A reopen that never matched its route (a saved route that redirects elsewhere) expires after 15 minutes; one that is showing never does.
  useEffect(() => {
    if (reopen === null || reopenFor(reopen, location.pathname) !== null) return undefined;
    const remaining = Math.max(reopen.savedAt + RETURN_MAX_AGE_MS - Date.now(), 0);
    const timer = setTimeout(() => dispatch(clearAddSourceReopen()), remaining);
    return () => clearTimeout(timer);
  }, [reopen, location.pathname, dispatch]);
}
