// HEL-514 D4: forms a BRAND brings, keyed by brand id and read by `AddSourceModal` before its by-kind chain. A brand that is just a
// kind (every generic one) has no entry and gets the kind's form. `ownsFooter` says the form renders its own create action, so the
// modal withholds its "Preview schema" footer: the modal checks this entry, never a brand id.

import type { ComponentType } from "react";

import {
  GoogleSheetsSourceForm,
  type GoogleSheetsSourceFormProps,
} from "../googleSheets/GoogleSheetsSourceForm";

/** What the modal hands a brand form (today the Sheets form's props; a second brand form would share or widen this). */
export type BrandFormProps = GoogleSheetsSourceFormProps;

export interface BrandFormEntry {
  Form: ComponentType<BrandFormProps>;
  ownsFooter: boolean;
  /** HEL-2216 D7: the feature flag this brand's tile and form need; the client shows neither while the user's answer is not `true`. */
  feature?: string;
}

export const BRAND_FORMS: Readonly<Record<string, BrandFormEntry>> = {
  google_sheets: { Form: GoogleSheetsSourceForm, ownsFooter: true, feature: "googleSheets" },
};
