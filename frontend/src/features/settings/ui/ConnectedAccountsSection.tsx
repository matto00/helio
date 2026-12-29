// HEL-2283/2293: Settings > Connected accounts, a row per provider the user has a grant of (or whose grant could not be read). With neither
// there is no section at all.

import { ConnectedAccountRow } from "./ConnectedAccountRow";
import { GOOGLE_SHEETS_ACCOUNT, TWITCH_ACCOUNT } from "./connectedAccountProviders";
import { SettingsSection } from "./SettingsLayout";
import { useConnectedAccount } from "./useConnectedAccount";
import { useScrollToHashSection } from "./useScrollToHashSection";
import "./ConnectedAccountsSection.css";

interface ConnectedAccountsSectionProps {
  /** The page's own loading flags: the sections above move this one as they settle. */
  settledFlags: readonly boolean[];
}

export function ConnectedAccountsSection({ settledFlags }: ConnectedAccountsSectionProps) {
  const twitch = useConnectedAccount(TWITCH_ACCOUNT);
  const sheets = useConnectedAccount(GOOGLE_SHEETS_ACCOUNT);
  const shown = twitch.shown || sheets.shown;

  useScrollToHashSection("connected-accounts", [shown, ...settledFlags]);

  if (!shown) return null;

  return (
    <SettingsSection
      id="connected-accounts"
      title="Connected accounts"
      headingId="settings-connected-accounts-heading"
      description="Accounts on other services that Helio reads for you."
    >
      {twitch.shown && <ConnectedAccountRow provider={TWITCH_ACCOUNT} account={twitch} />}
      {sheets.shown && <ConnectedAccountRow provider={GOOGLE_SHEETS_ACCOUNT} account={sheets} />}
    </SettingsSection>
  );
}
