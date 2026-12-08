// Entry for the static legal pages (`privacy.html`, `terms.html`). Like landing.ts it imports nothing from the app
// (React, Redux, axios), so the pages load fast, read without JavaScript, and pass `scripts/check-landing-build.mjs`.
// They reuse the landing stylesheet for the nav, buttons and footer, so they look like the marketing page.
import "../theme/theme.css";
import "../shared/ui/tapTarget.css";
import "./landing.css";
import "./legal.css";
