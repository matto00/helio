# Brand check: Amazon S3 tile (owner ruling 2026-12-23)

Checked on 2026-12-23 by the HEL-568 orchestrator during Planning (pages fetched live). Quotes are verbatim; long
sentences were fetched as fragments, marked "...".

| URL requested | Result |
| --- | --- |
| https://aws.amazon.com/trademark-guidelines/ | 200, no redirect. "Last Updated: November 5, 2026". |
| https://aws.amazon.com/architecture/icons/ | 200, no redirect. Icon toolkit page. |
| https://aws.amazon.com/co-marketing/ | 200, no redirect (linked from the guidelines for the "Powered by AWS" logo). |

From the AWS Trademark Guidelines:

- Sec. 2 covers "all other names and logos associated with AWS products, services, events, programs, and initiatives".
- Sec. 3(d): "Any use of the AWS Marks or Program Content outside the scope of the foregoing licenses" ... "requires
  Licensor's prior written permission."
- Sec. 4: "You will only use the specific trademarks provided to you by AWS" ... "only in materials that have been
  approved in advance by AWS."
- Sec. 5: "You will not display the AWS Marks in any manner that implies sponsorship or endorsement by AWS"
- Sec. 10: "You will not imitate the trade dress or "look and feel" of any AWS website" ... "product icons, or other
  elements associated with AWS."
- Sec. 13: "AWS does not object to fair use of its marks by third parties, so long as the use would not be confusing
  for customers." / "Any such use should be in plain text only (no logos) and used to make true factual statements." /
  "Fair use does not permit you to state or imply affiliation, sponsorship, or endorsement by AWS."
- Sec. 17 lists "Amazon S3" and "Amazon Simple Storage Service" as AWS Marks.

From the Architecture Icons page: "We allow customers and partners to use these toolkits and assets to create
architecture diagrams." and "You can also put icons in materials like whitepapers, presentations, data sheets, and
posters." Nothing permits product or app UI.

The only logo licence (Sec. 3(a), "Powered by AWS") is for showing that an application runs on AWS; it does not cover
the S3 product icon, and Helio does not run on AWS.

## Decision

Generic icon, `LogoUsage.NoThirdPartyMark`: the S3 product icon and AWS logos need AWS's prior written permission,
which Helio does not have. The tile label is plain text "Amazon S3" (Sec. 13 fair use: plain text, a true factual
statement naming the service the user connects to, no logo, no AWS colours, no claim of affiliation). This matches
the Google Sheets and Cloud Storage brands. If permission is obtained later, switching to `BrandIcon.Logo` with a
checked usage record is a one-entry change.
