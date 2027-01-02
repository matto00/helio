// HEL-562: what deleting an account does. The page must not say when log entries are removed.

const CONSEQUENCES: ReadonlyArray<{ lead: string; text?: string }> = [
  {
    lead: "Deleted:",
    text: "your dashboards, pipelines, sources, connectors, files, conversations with the assistant, alerts, settings and access tokens. This runs in the background and is finished within 30 days.",
  },
  {
    lead: "You are signed out everywhere at once.",
    text: "Access tokens, connected apps, share links and webhook addresses stop working.",
  },
  {
    lead: "Other people:",
    text: "dashboards and pipelines you shared disappear for them, with everything others added or entered there, and so do panels and alerts of theirs that use results of your pipelines. Panels and Outputs you added to their dashboards and pipelines stay with them, without pictures you uploaded, except panels that show results of your pipelines. What you entered or uploaded in their forms stays too. Their pipelines lose the sources you added and stop updating; results they already saved stay with them, without your files.",
  },
  {
    lead: "Kept:",
    text: "the log of changes and sign-ins keeps its entries. They hold your user ID, and older records of failed sign-ins can hold your email address. Your data leaves our backups 7 days after it is removed.",
  },
  {
    lead: "Connected accounts:",
    text: "If you connected Google Sheets or Twitch, Helio asks them to end its access. If you sign in with Google, remove Helio in your Google account yourself. For other services that your connectors sign in to, end the access there yourself.",
  },
  {
    lead: "Want a copy of your data?",
    text: "Email support@helioapp.dev before you delete your account.",
  },
  { lead: "This cannot be undone." },
];

export function DeleteAccountConsequences() {
  return (
    <ul className="delete-account__consequences">
      {CONSEQUENCES.map(({ lead, text }) => (
        <li key={lead}>
          <strong>{lead}</strong>
          {text === undefined ? null : ` ${text}`}
        </li>
      ))}
    </ul>
  );
}
