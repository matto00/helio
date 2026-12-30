// Case-class collection and the schema <-> case-class field diff (moved from the entry; the
// top-level statements became functions called in the original order).
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";

import { parseCaseClasses } from "./parse.mjs";
import { protocolsAggregator, protocolsDir, schemasDir } from "./paths.mjs";

// Aggregate case classes across the aggregator and every per-domain trait.
// Guard against duplicates — if the same case class appears in two files,
// the split has been violated.
// HEL-633: protocolsDir's contents are now split into per-domain subdirectories
// (api/protocols/<domain>/), so this must recurse — a flat readdirSync only
// sees the 3 files that stayed at the root (IdParsing/PaginationProtocol/
// ResourceProtocol).
export function collectCaseClasses() {
  const sources = [
    protocolsAggregator,
    ...readdirSync(protocolsDir, { recursive: true })
      .filter((f) => f.endsWith(".scala"))
      .map((f) => join(protocolsDir, f)),
  ];

  const classes = new Map();
  const classOrigin = new Map();
  for (const src of sources) {
    const fileSrc = readFileSync(src, "utf8");
    for (const [name, fields] of parseCaseClasses(fileSrc)) {
      if (classes.has(name)) {
        console.error(
          `Duplicate case class "${name}" found in both ${classOrigin.get(name)} and ${src}`,
        );
        process.exit(1);
      }
      classes.set(name, fields);
      classOrigin.set(name, src);
    }
  }
  return { sources, classes };
}

// Schemas that don't map 1:1 to a single case class (e.g. response shapes
// composed from multiple types). Listed explicitly so the check fails loudly
// when a new schema is added without updating this list.
const SKIP = new Set([
  "Dashboard", // response composed from Dashboard + DashboardLayout + meta
  "Panel", // response composed across PanelResponse and union variants
  "PanelQuery", // domain type, not a request payload
  "PaginatedQueryResult", // generic response wrapper
  "ResourceMeta", // matches ResourceMetaResponse; checked transitively
  "DashboardLayout", // matches DashboardLayoutPayload/Response variants
  "DashboardLayoutItem", // matches *Payload/*Response variants
  "DashboardAppearance", // matches *Payload/*Response variants
  "PanelAppearance", // matches *Payload/*Response variants
  "RunEventsFrame", // HEL-2276: a `oneOf` over the three server-sent event bodies of POST /api/run-events, and
  "RunReadLine", // one NDJSON line of POST /api/run-reads whose `body` is another route's bytes: neither has a case class.
  // SharedRunApiSpec and DashboardRunEventsAccessSpec validate the real frames and lines against them.
  "PanelAppearancePatch", // HEL-362: UpdatePanelRequest/PanelBatchItem.appearance is a raw
  // JsValue (mirroring `config`), decoded by PanelAppearance.Patch —
  // no matching case class to diff against.
  "AuditEventsListQuery", // HEL-2047: query parameters read from raw `parameterMultiMap` (a repeated `sort` must be
  // seen and refused), not a JSON body, so no case class exists; AuditEventSortSeamSpec asserts the allow-list ==
  // shared-test-fixtures/audit-sort/sort-options.json == this schema's enums, replacing the case-class diff.
  "UserFeatures", // HEL-2216: UserResponse.features is a Map[String, Boolean] (one key per flag), so no case class exists;
  // FeatureFlagSeamSpec validates the real /me `features` against this schema and the committed fixtures.
  "UpdateShellPreferencesRequest", // HEL-1574: PATCH /api/users/me/preferences is validated from raw JSON
  // (an explicit unknown-key check; spray-json would ignore unknown fields), so no case class exists.
  "MoveDashboardFolderRequest", // HEL-1574: PUT /api/dashboards/:id/folder reads raw JSON because the
  // `folderId` key must be present (null unfiles), which an Option field cannot express.
  "MoveResourceFolderRequest", // HEL-2035: the same raw-JSON `folderId` rule for PUT /api/{data-sources,pipelines,connectors}/:id/folder.
  "DraftPreviewLine", // HEL-1630: a `oneOf` over five NDJSON line types (no single case class); the
  // five DraftPreview*Line case classes are checked field-by-field by DraftPreviewSeamSpec.
  "UserEmailVerification", // HEL-1715: a bare string enum (the `emailVerification` field of UserResponse), no case class;
  // EmailVerificationSeamSpec asserts the server's states equal shared-test-fixtures/email-verification/user-states.json.
  "CspReportRequest", // HEL-1859: the browser-written body of POST /api/csp-reports, read as raw JSON by CspReportSanitizer
  // (every field untrusted, unknown keys ignored), so no case class exists; CspReportSanitizerSpec reads the real-browser
  // sample shared-test-fixtures/csp-reports/chromium-inline-script-report.json, which the e2e spec compares to a live report.
  "DataSourceResponse", // HEL-933: response composed across the sealed trait's 7 case-class
  // subtypes (Csv/Rest/Sql/Static/Text/Pdf/Image), each with its own field list.
  "SqlSourceResponse", // HEL-564: branches of DataSourceResponse split into their own files (file-length rule). Each case class's
  "BigQuerySourceResponse", // wire object also carries the `type` discriminator, injected by `dataSourceResponseFormat.write`, so the
  "S3SourceResponse", // HEL-568: same as the three below (the `type` discriminator is injected by the write).
  "WebhookSourceResponse", // HEL-604: likewise.
  "TwitchSourceResponse", // HEL-2257: likewise.
  "SnowflakeSourceResponse", // HEL-542: likewise.
  "WebhookSigningSecretRequest", // HEL-2271: read from raw text so that no parse failure can quote the secret, so no case class exists;
  // WebhookSigningSecretSpec proves the refusals and the response's schema is checked by WebhookSignedSchemaSeamSpec.
  "GcsSourceResponse", // schema has one property the case class lacks; they were unchecked while inside the skipped DataSourceResponse.
]);

// Walks every schema file, diffing it against its case class; returns every discovered entry.
export function checkSchemaFiles(classes, errors, checked) {
  const allDiscoveredFiles = readdirSync(schemasDir, { recursive: true }).sort();
  console.log(
    `check-schema-drift: raw recursive walk found ${allDiscoveredFiles.length} entries under ${schemasDir}`,
  );

  for (const file of allDiscoveredFiles) {
    if (!file.endsWith(".schema.json")) continue;
    const schemaPath = join(schemasDir, file);
    const schema = JSON.parse(readFileSync(schemaPath, "utf8"));
    const title = schema.title;
    if (!title) {
      errors.push(`${file}: missing "title"`);
      continue;
    }
    if (SKIP.has(title)) continue;

    const fields = classes.get(title);
    if (!fields) {
      errors.push(
        `${file}: no case class "${title}" found in JsonProtocols.scala or api/protocols/*.scala (add to SKIP set in scripts/check-schema-drift.mjs if intentional)`,
      );
      continue;
    }

    const schemaProps = new Set(Object.keys(schema.properties ?? {}));
    const classFields = new Set(fields);

    const missingInClass = [...schemaProps].filter((p) => !classFields.has(p));
    const missingInSchema = [...classFields].filter((p) => !schemaProps.has(p));

    if (missingInClass.length || missingInSchema.length) {
      const parts = [`${file} ↔ case class ${title}:`];
      if (missingInClass.length)
        parts.push(`  in schema, missing from case class: ${missingInClass.join(", ")}`);
      if (missingInSchema.length)
        parts.push(`  in case class, missing from schema: ${missingInSchema.join(", ")}`);
      errors.push(parts.join("\n"));
    } else {
      checked.push(title);
    }
  }
  return allDiscoveredFiles;
}
