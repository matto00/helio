// Settings page (`/settings`, HEL-525 / 420-D task 3.1) — the app's first
// settings surface. Fetch-on-mount for both preferences and agent memory.
//
// F-047 (UI sweep): each section gates on its OWN loading/error state rather
// than a page-wide combined one. Beta access depends on neither fetch (it
// reads `state.auth.currentUser`) and always renders regardless of the other
// two sections' status. Previously a single failing fetch blanked the entire
// page, including sections with no dependency on it at all.

import { useEffect } from "react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { AuditHistorySection } from "../../audit/ui/AuditHistorySection";
import { fetchAgentMemory, fetchApiTokens, fetchPreferences } from "../state/settingsSlice";
import { AppearanceSection } from "./AppearanceSection";
import { AssistantModelSection } from "./AssistantModelSection";
import { AgentMemoryList } from "./AgentMemoryList";
import { ApiTokensSection } from "./ApiTokensSection";
import { BetaAccessSection } from "./BetaAccessSection";
import { DeleteAccountSection } from "./DeleteAccountSection";
import { useScrollToHashSection } from "./useScrollToHashSection";
import { MfaSecuritySection } from "./MfaSecuritySection";
import { PreferencesEditor } from "./PreferencesEditor";
import { SettingsSection } from "./SettingsLayout";
import { ConnectedAccountsSection } from "./ConnectedAccountsSection";
import { PageHeader } from "../../../shared/ui/PageHeader";
import { PageShell } from "../../../shared/ui/PageShell";
import { PageStatus } from "../../../shared/ui/PageStatus";
import "./SettingsPage.css";

export function SettingsPage() {
  const dispatch = useAppDispatch();
  const preferences = useAppSelector((state) => state.settings.preferences);
  const agentMemory = useAppSelector((state) => state.settings.agentMemory);
  const apiTokens = useAppSelector((state) => state.settings.apiTokens);

  useEffect(() => {
    void dispatch(fetchPreferences());
    void dispatch(fetchAgentMemory());
    void dispatch(fetchApiTokens());
  }, [dispatch]);

  const preferencesLoading = preferences.status === "idle" || preferences.status === "loading";
  const agentMemoryLoading = agentMemory.status === "idle" || agentMemory.status === "loading";
  const apiTokensLoading = apiTokens.status === "idle" || apiTokens.status === "loading";

  useScrollToHashSection("beta-access", [preferencesLoading, agentMemoryLoading, apiTokensLoading]);
  // HEL-562: the way back from confirming with Google. The audit history above it shifts the layout too.
  const auditStatus = useAppSelector((state) => state.auditEvents.status);
  useScrollToHashSection("delete-account", [
    preferencesLoading,
    agentMemoryLoading,
    apiTokensLoading,
    auditStatus === "succeeded",
  ]);

  return (
    <PageShell className="settings-page">
      <PageHeader title="Settings" />

      <div className="settings-page__sections">
        {/* HEL-728/HEL-745: accent and the light/dark mode live here, immediate-apply with no Save button;
            HEL-1572 adds type style, density and motion (see AppearanceSection). */}
        <AppearanceSection />

        {/* HEL-1755: owner/beta only (renders nothing for free). */}
        <AssistantModelSection />

        <SettingsSection
          title="Preferences"
          headingId="settings-preferences-heading"
          description="Defaults the assistant applies when it builds charts and panels for you."
        >
          {preferencesLoading && (
            <PageStatus status="loading" size="section" loadingLabel="Loading preferences" />
          )}
          {!preferencesLoading && preferences.error && (
            <PageStatus status="failed" size="section" message={preferences.error} />
          )}
          {!preferencesLoading && !preferences.error && preferences.data !== null && (
            <PreferencesEditor preferences={preferences.data} />
          )}
        </SettingsSection>

        <SettingsSection
          title="Agent memory"
          headingId="settings-agent-memory-heading"
          description="Facts, goals and notes the assistant has stored about you."
        >
          {agentMemoryLoading && (
            <PageStatus status="loading" size="section" loadingLabel="Loading agent memory" />
          )}
          {!agentMemoryLoading && agentMemory.error && (
            <PageStatus status="failed" size="section" message={agentMemory.error} />
          )}
          {!agentMemoryLoading && !agentMemory.error && (
            <AgentMemoryList entries={agentMemory.items} />
          )}
        </SettingsSection>

        {/* HEL-702 design.md D7: `MfaSecuritySection` owns its own
            fetch/loading/error state independently of the F-047 per-section
            gates above -- no reason to block rendering Security on the
            unrelated preferences/agent-memory fetches. */}
        <SettingsSection
          title="Security"
          headingId="settings-security-heading"
          description="Protect your account with a second sign-in step."
        >
          <MfaSecuritySection />
        </SettingsSection>

        {/* HEL-727: `apiTokens` follows the F-047 own-loading/error-gate
            pattern (Preferences/Agent memory above), fetched from this
            page's own useEffect -- unlike `MfaSecuritySection`, which owns
            its fetch internally. */}
        <SettingsSection
          title="Personal access tokens"
          headingId="settings-api-tokens-heading"
          description="Tokens let an agent (like helio-mcp) act as you through the API."
        >
          {apiTokensLoading && (
            <PageStatus
              status="loading"
              size="section"
              loadingLabel="Loading personal access tokens"
            />
          )}
          {!apiTokensLoading && apiTokens.error && (
            <PageStatus status="failed" size="section" message={apiTokens.error} />
          )}
          {!apiTokensLoading && !apiTokens.error && <ApiTokensSection tokens={apiTokens.items} />}
        </SettingsSection>

        {/* HEL-2283/2293: only for a user with a provider's grant (or when one could not be read). */}
        <ConnectedAccountsSection
          settledFlags={[preferencesLoading, agentMemoryLoading, apiTokensLoading]}
        />

        <SettingsSection
          id="beta-access"
          title="Beta access"
          headingId="settings-beta-access-heading"
          description="Ask for access to Beta features, or redeem an invite code."
        >
          <BetaAccessSection />
        </SettingsSection>

        {/* HEL-488: read-only audit history -- own fetch/loading/error state,
            same F-047 pattern as MfaSecuritySection above. */}
        <SettingsSection
          title="Audit history"
          headingId="settings-audit-history-heading"
          description="Changes made by you and your tokens, newest first by default."
        >
          <AuditHistorySection />
        </SettingsSection>

        {/* HEL-562: last on the page. */}
        <DeleteAccountSection />
      </div>
    </PageShell>
  );
}
