# Brand check: Google Cloud Storage tile (owner ruling 2026-12-23)

Checked on 2026-12-23 by the HEL-564 orchestrator during Planning (pages fetched live; quotes verbatim).

| URL requested | Result |
| --- | --- |
| https://cloud.google.com/icons | 200. Icon download library (overview PDF, icon ZIPs). No permitted-use or restriction text found on the page. |
| https://about.google/brand-resource-center/ | 301 to https://partnermarketinghub.withgoogle.com/brands/google/overview/ (200): points to logo/icon guidance; "Please complete your application to access brand resources." |
| https://about.google/brand-resource-center/brand-elements/ | 301 to https://partnermarketinghub.withgoogle.com/brands/google/branding-guidelines/how-to-show-googles-brand/ (200) |

From "How to show Google's brand":

- "To use a Google product icon in your work, create a Partner Marketing Hub account to find assets and request
  permission through our approval form."
- "Don't give any reason to believe that Google is partnering with or endorsing your brand when we're not."
- "Don't use Google's brand colors in your work. This includes websites and apps"
- "Don't use the Google logo in marketing materials for a business or to imply endorsement from Google."

Not confirmed: the Google Cloud product terms (https://cloud.google.com/product-terms) were not read; the pages carry a
"due for an audit" banner.

## Decision

Generic icon, `LogoUsage.NoThirdPartyMark`. The Cloud Storage product icon needs an approval-form request, which Helio
has not made, and no page permits it without one. This matches the Google Sheets brand (HEL-514), which reached the
same conclusion. The tile uses a plain lucide icon in Helio's own colours (no Google brand colours) and the text label
"Google Cloud Storage" (naming the service a user connects to; no mark). If the owner obtains approval later, switching
to `BrandIcon.Logo` with `LogoUsage.Checked(...)` is a one-entry change.
