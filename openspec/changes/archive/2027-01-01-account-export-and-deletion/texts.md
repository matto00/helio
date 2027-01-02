# Texts on the page

All texts on this page are approved by the owner word for word (2027-01-01, relayed by the driver).

Section "Delete account", description: "Delete your account and everything in it."

Button: "Delete account". Dialog title: "Delete your account?" The dialog names the signed-in email address.

- **Deleted:** your dashboards, pipelines, sources, connectors, files, conversations with the assistant, alerts, settings and access tokens. This runs in the background and is finished within 30 days.
- **You are signed out everywhere at once.** Access tokens, connected apps, share links and webhook addresses stop working.
- **Other people:** dashboards and pipelines you shared disappear for them, with everything others added or entered there, and so do panels and alerts of theirs that use results of your pipelines. Panels and Outputs you added to their dashboards and pipelines stay with them, without pictures you uploaded, except panels that show results of your pipelines. What you entered or uploaded in their forms stays too. Their pipelines lose the sources you added and stop updating; results they already saved stay with them, without your files.
- **Kept:** the log of changes and sign-ins keeps its entries. They hold your user ID, and older records of failed sign-ins can hold your email address. Your data leaves our backups 7 days after it is removed.
- **Connected accounts:** If you connected Google Sheets or Twitch, Helio asks them to end its access. If you sign in with Google, remove Helio in your Google account yourself. For other services that your connectors sign in to, end the access there yourself.
- **Want a copy of your data?** Email support@helioapp.dev before you delete your account.
- **This cannot be undone.**

Fields: "Password"; "Code from your authenticator app, or a backup code".
Without a recent sign-in: "To confirm it is you, sign in with Google again. Then come back here within 10 minutes." Button: the existing Google button.
Confirm button: "Delete my account" / "Deleting…". Cancel: "Cancel".

- Wrong password or code: "That password or code is not right."  (only the fields shown are named)
- Last owner: "This is the only owner account, so it cannot be deleted."
- Failed request: "Your account was not deleted. Try again."
- No answer came back from Helio (network error, time-out, or a 502 or 504 that the hosting writes when the server did not answer): "We could not confirm that your account was deleted. Try again."
- On the sign-in page afterwards: "Your account is deleted. Your data is being removed."

New records of failed sign-ins hold no address any more (ticket.md, ruling 3). The page must not say that the security log entries go after 1 year (HEL-2021 is not built).

# Privacy policy (`frontend/privacy.html`), approved by the owner word for word on 2027-01-01 (relayed by the driver)

- Section 7: "To delete your account, open Settings in the app and choose Delete account. To get a copy of your data, email support@helioapp.dev before you delete your account and we'll send it within 30 days."
- Section 6, after the sentence on deletion and backups: "Two things stay in Helio. Our log of changes and sign-ins keeps its entries: they hold your user ID, and older records of failed sign-ins can hold your email address. What you added to other people's dashboards, pipelines and forms, and results they saved from your sources, stays with them, except your sources themselves and panels that show results of your pipelines. Emails you sent us stay in our mailbox."
- Section 5, the local storage item: "... unsaved drafts, product events waiting to be sent, your number of unread alerts and when we last checked it, and a note that you are signed in so the home page can take you straight to the app." Only the words about the unread alerts are new (HEL-2348 stores them until sign-out).
- The "Effective" date stays December 8, 2026.
- Terms of Service (`frontend/terms.html`), section 9: "You can stop using Helio at any time and delete your account as described in the Privacy Policy." Only "ask us to" goes; the date stays December 8, 2026.
