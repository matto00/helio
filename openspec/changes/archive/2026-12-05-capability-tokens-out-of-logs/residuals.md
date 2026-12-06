# HEL-1861 PR residuals

What this change does not (and cannot, in-repo) close. For the PR description; none is filed as a follow-up.

- **Page-URL `?token=`.** The share link keeps `/dashboards/:id/panels?token=<value>`. It reaches the frontend host's
  request logs and browser history. Changing the link format is out of scope (no hosting access to verify host logging).
- **Cloud Run request logs.** Callers that still use the `?token=` query fallback (embeds, old links, cached old
  bundles) put the token in API request URLs that platform request logs may record. The share viewer no longer does.
- **Server-level request-line logging.** Pekko logging of an unparseable request line, or any proxy/CDN logging, happens
  outside route evaluation; the guard (a `ScalatestRouteTest`, no socket) cannot reach it.
- **Slick `LOG_LEVEL=DEBUG`.** Slick's DEBUG/TRACE statement tracing (`slick.jdbc.JdbcBackend.statement*`) prints bound
  parameters, including the single-use OAuth `state` (the callback's `DELETE FROM oauth_states WHERE state = ...`, and
  the start route's INSERT, which the guard does not drive). Not emitted at the default `LOG_LEVEL` (INFO); setting
  `LOG_LEVEL=DEBUG` for triage would emit it. The OAuth `code` never appears in any event. Storing a hash of `state` in
  `OAuthStateRepository` would remove this; not done here.
- **Paths the guard does not drive.** A capability inside an exception raised on a path the guard does not force is not
  proven absent; the guard scans throwable text only for the paths it drives.
