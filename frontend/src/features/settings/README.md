# Settings

Account settings: `state/settingsSlice.ts`, services for preferences/API
tokens (`settingsService.ts`, `apiTokenService.ts`), `types/` (preferences,
API token, agent-memory wire shapes), and `ui/` — the settings page and its
sections (`ApiTokensSection`, `MfaSecuritySection` + enrollment modal/backup
codes, `PreferencesEditor`, `AgentMemoryList`, `BetaAccessSection`,
`ConnectedAccountsSection` ("Connected accounts": one `ConnectedAccountRow` per provider, Twitch and Google Sheets; disconnect
only, shown with a grant whatever the provider's flag; a provider's texts are in `connectedAccountProviders.ts`).

**Belongs here:** user-account configuration — preferences, MFA, PATs, agent
memory, beta access, connected accounts.
**Does not belong here:** the sign-in/sign-up flow itself, which lives in
`auth`.
