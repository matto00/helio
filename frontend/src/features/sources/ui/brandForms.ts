// HEL-514 D4: forms a BRAND brings, keyed by brand id and read by `AddSourceModal` before its by-kind chain. A brand that is just a
// kind (every generic one) has no entry and gets the kind's form. `ownsFooter` says the form renders its own create action, so the
// modal withholds its "Preview schema" footer: the modal checks this entry, never a brand id. An entry with no `Form` only names the
// brand's feature flag (HEL-2252, `bigquery`): the brand keeps its kind's form.

import type { ComponentType } from "react";

import { GcsSourceForm } from "./forms/GcsSourceForm";
import { S3SourceForm } from "./forms/S3SourceForm";
import { TwitchSourceForm } from "../twitch/TwitchSourceForm";
import { SnowflakeForm } from "./forms/SnowflakeForm";
import { WebhookSourceForm } from "./forms/WebhookSourceForm";
import {
  GoogleSheetsSourceForm,
  type GoogleSheetsSourceFormProps,
} from "../googleSheets/GoogleSheetsSourceForm";

/** What the modal hands a brand form (the Sheets form's props; its `initial` carries any sign-in form's restored values). */
export type BrandFormProps = GoogleSheetsSourceFormProps;

export interface BrandFormEntry {
  Form?: ComponentType<BrandFormProps>;
  ownsFooter?: boolean;
  /** The example shown in the modal's name field for this brand (HEL-564); the modal falls back to its own example. */
  namePlaceholder?: string;
  /** HEL-2216 D7: the feature flag this brand's tile and form need; the client shows neither while the user's answer is not `true`. */
  feature?: string;
}

export const BRAND_FORMS: Readonly<Record<string, BrandFormEntry>> = {
  google_sheets: { Form: GoogleSheetsSourceForm, ownsFooter: true, feature: "googleSheets" },
  bigquery: { feature: "bigquerySource" },
  gcs: {
    Form: GcsSourceForm,
    ownsFooter: true,
    feature: "gcsSource",
    namePlaceholder: "e.g. Orders export",
  },
  s3: {
    Form: S3SourceForm,
    ownsFooter: true,
    feature: "s3Source",
    namePlaceholder: "e.g. Orders export",
  },
  snowflake: {
    Form: SnowflakeForm,
    ownsFooter: true,
    feature: "snowflakeSource",
    namePlaceholder: "e.g. Orders from the warehouse",
  },
  webhook: {
    Form: WebhookSourceForm,
    ownsFooter: true,
    feature: "webhookSource",
    namePlaceholder: "e.g. Order events",
  },
  twitch: {
    Form: TwitchSourceForm,
    ownsFooter: true,
    feature: "twitchSource",
    namePlaceholder: "e.g. My channel",
  },
};
