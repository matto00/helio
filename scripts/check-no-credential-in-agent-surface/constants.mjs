// Constants, the SURFACES table and the synthetic-marker rule of
// scripts/check-no-credential-in-agent-surface.mjs (moved verbatim; the entry's header comment
// documents the design). Nothing in this directory imports the entry.
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

// Recomputed one directory deeper than the entry (this module sits in scripts/<stem>/).
export const repoRoot = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
export const frontendSrc = join(repoRoot, "frontend/src");
const assistantRoot = join(frontendSrc, "features/assistant");
const mcpRoot = join(repoRoot, "helio-mcp");
const fixtureRoot = join(repoRoot, "backend/src/test/resources");
const openspecRoot = join(repoRoot, "openspec");
const docsRoot = join(repoRoot, "docs");
const notesRoot = join(repoRoot, "notes");

// ── Surface table (coverage source of truth — see the entry's header comment) ─────────
export const SURFACES = [
  {
    id: "assistant-surface",
    root: assistantRoot,
    include: "sourceNonTest",
    checks: ["importGraph", "credentialProp"],
  },
  { id: "fixture", root: fixtureRoot, include: "allNonBinary", checks: ["bcrypt", "email"] },
  {
    id: "mcp",
    root: mcpRoot,
    include: "allNonBinary",
    checks: ["secretLiteral", "bcrypt", "email"],
  },
  {
    id: "delivery-evidence",
    root: openspecRoot,
    include: "allNonBinary",
    checks: ["deliverySecret"],
  },
  { id: "docs", root: docsRoot, include: "allNonBinary", checks: ["deliverySecret"] },
  { id: "notes", root: notesRoot, include: "allNonBinary", checks: ["deliverySecret"] },
];

// Every valid value a `SURFACES` entry's `checks` array may contain — see
// `runChecksForSurface` for what each name dispatches to. `assertSurfacesValid`
// (below `collectFiles`) rejects any `checks` entry outside this set, and
// rejects an empty `checks` array, mirroring `collectFiles`'s existing
// unrecognized-`include` throw (skeptic-final-1.md CR1).
export const KNOWN_CHECKS = new Set([
  "importGraph",
  "credentialProp",
  "bcrypt",
  "email",
  "secretLiteral",
  "deliverySecret",
]);

// The repo's established dummy bcrypt value (see HEL-904's scrub of
// `hel904-real-dump.sql`) — a fixed, obviously-synthetic all-zero hash that
// a legitimately-scrubbed fixture is allowed to carry.
export const ALLOWED_BCRYPT_HASHES = new Set([
  "$2a$12$0000000000000000000000000000000000000000000000000000",
]);

// Email domains a fixture/mcp file is allowed to use for placeholder
// addresses (see HEL-904's scrub, which standardized on `example.invalid`).
// Any `.test` TLD is also reserved (RFC 2606) and accepted structurally
// below without needing an entry here (design.md Decision 4.1).
export const ALLOWED_EMAIL_DOMAINS = new Set([
  "example.com",
  "example.org",
  "example.net",
  "example.invalid",
]);

export const BCRYPT_HASH_REGEX = /\$2[aby]\$\d{2}\$[A-Za-z0-9./]{53}/g;
export const EMAIL_REGEX = /[A-Za-z0-9._%+-]+@([A-Za-z0-9.-]+\.[A-Za-z]{2,})/g;

// File extensions the `allNonBinary` walk skips outright — binary formats
// where a naive utf8 read would either throw or produce false-positive
// garbage matches.
export const BINARY_FIXTURE_EXTENSIONS = new Set([
  ".png",
  ".jpg",
  ".jpeg",
  ".gif",
  ".pdf",
  ".zip",
  ".gz",
  ".jar",
  ".class",
]);

// Directory names pruned while walking ANY surface (currently only `mcp`
// has such subdirectories, but this applies uniformly).
export const PRUNED_SUBDIR_NAMES = new Set(["node_modules", "dist"]);

// Module basenames (no extension) that must never be transitively imported
// by anything under `frontend/src/features/assistant/**`.
export const BANNED_MODULES = new Set(["ConnectorCredentialField", "InlineConnectorSetup"]);

// Exact-word (case-insensitive) property names that would fail the
// text-pattern scan if found — explicitly none allow-listed today. A future
// legitimate use (if one is ever needed) must be added here with a comment
// explaining why it's safe, never worked around by renaming the pattern.
export const ALLOWED_CREDENTIAL_PROPS = new Set();

export const CREDENTIAL_PROP_REGEX = /\bcredential\b\s*\??\s*:/gi;

// ── Secret-literal check (mcp surface only) — design.md Decision 4a ────────
//
// Entropy-gated, NOT prefix-gated. A bare-prefix rule was measured to be
// wrong: it would fire on `helio-mcp/src/config.ts`'s `PAT_PREFIX` constant,
// on a short test value (`"helio_pat_test"`), and on README/e2e
// documentation placeholders (`helio_pat_xxxxxxxx`, `helio_pat_…`) — forcing
// a rename of production code to appease the gate, which is the exact
// failure mode this ticket exists to eliminate.
//
// A vendor-prefixed literal matches only when the prefix is followed by AT
// LEAST 20 characters of [A-Za-z0-9_-]. Ground truth for the bound:
// `ApiTokenService.scala` documents the real credential as `helio_pat_` +
// a 64-character hex string; Anthropic `sk-ant-` keys are longer still. So a
// real credential always matches, while every measured legitimate value is
// structurally excluded:
//   "helio_pat_"                (config.ts PAT_PREFIX, 0 suffix chars) - no
//   "helio_pat_test"                            (4 suffix chars)       - no
//   "helio_pat_xxxxxxxx"                (README placeholder, 8 chars)  - no
//   "helio_pat_…"                    (README, ellipsis not in class)   - no
//   real helio_pat_ + 64 hex                                          - YES
export const VENDOR_PREFIX_SECRET_REGEX = /\b(helio_pat_|sk-ant-)[A-Za-z0-9_-]{20,}/g;

// ── Delivery-secret check (delivery-evidence/docs/notes surfaces) —
//    HEL-846 design.md Decision 2/4 ────────────────────────────────────────
//
// High-entropy named-literal rule: an identifier ending KEY/SECRET/TOKEN/
// PASSWORD (case-insensitive), followed by `:`/`=`, an OPTIONAL quote, then
// a run of >= 32 characters from the base64/hex alphabet
// (`[A-Za-z0-9+/=_-]`). The quote is deliberately OPTIONAL here — unlike
// `NAMED_SECRET_LITERAL_REGEX` below, which requires one — because these
// three surfaces are markdown delivery transcripts, where a leaked value
// overwhelmingly appears as pasted shell/CI output (`TOKEN=abc...`,
// `export API_KEY=abc...`) rather than as a quoted source-code literal;
// requiring a quote here would silently miss exactly the shape this check
// exists to catch.
//
// Bound, measured against ground truth (design.md Decision 2): a 32-byte
// base64 key is 44 characters; the real PAT shape (`helio_pat_` + 64 hex) is
// 74. >= 32 sits below both while structurally excluding every measured
// legitimate value on these surfaces, none of which is both alphabet-pure
// AND that long: `bindingKey = "outputId"`, `key = "dashboard"`,
// `password: "correct horse battery staple 1!"` (spaces/punctuation outside
// the class), `apiKey = "YOUR_NVD_API_KEY"`, `idempotencyKey:
// "skeptic-live-key-1"`, `token = "sekret-token"`.
export const HIGH_ENTROPY_NAMED_SECRET_REGEX =
  /\b(\w*(?:key|secret|token|password))\s*[:=]\s*["']?([A-Za-z0-9+/=_-]{32,})["']?/gi;

// Identifier-name rule: a string literal of at least 8 characters assigned
// to (or used as an object-literal value for) an identifier/key whose name
// ends in KEY/SECRET/TOKEN/PASSWORD (case-insensitive). Matches both
// `const FOO_KEY = "..."` / `this.apiToken = "..."` style assignment and
// object-literal property shorthand (`token: "...", secret: "..."`).
// Anything shorter than 8 characters is not a credential worth leaking.
export const NAMED_SECRET_LITERAL_REGEX =
  /\b(\w*(?:key|secret|token|password))\s*[:=]\s*["']([^"']{8,})["']/gi;

// Synthetic-marker convention (design.md Decision 4, widened by HEL-846
// Decision 2) — the SOLE exemption path for the secret-literal and
// delivery-secret checks. A credential-shaped literal passes when it is the
// empty string, is all zeros, or contains one of these markers
// (case-insensitively), AFTER normalizing `_` to `-` first. Normalization
// matters: it's what makes `re_test_key_should_never_be_logged`-style
// underscore-separated fixture names recognized identically to their
// hyphenated form (measured live against `CONNECTOR_MASTER_KEY =
// REPLACE_WITH_OUTPUT_OF_openssl_rand_dash_base64_32` in
// docs/cloud-dev-setup.md — see design.md Decision 2). This is what lets
// `"sk-should-never-be-accepted"`-style test fixtures pass unchanged: "make
// your fake secret look fake" is a rule a future author can follow without
// ever touching this script.
const SYNTHETIC_SECRET_MARKERS = [
  "not-a-real",
  "should-never",
  "should-not",
  "dummy",
  "placeholder",
  "fake",
  "example",
  "redacted",
  "replace-with",
  "synthetic",
  "xxxx",
];

export function isSyntheticSecretLiteral(value) {
  if (value === "") return true;
  if (/^0+$/.test(value)) return true;
  const normalized = value.toLowerCase().replaceAll("_", "-");
  return SYNTHETIC_SECRET_MARKERS.some((marker) => normalized.includes(marker));
}
