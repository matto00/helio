// The per-file checks and their dispatcher (moved verbatim from the entry).
import { readFileSync, statSync } from "node:fs";
import { dirname, join, relative, resolve } from "node:path";

import {
  ALLOWED_BCRYPT_HASHES,
  ALLOWED_CREDENTIAL_PROPS,
  ALLOWED_EMAIL_DOMAINS,
  BANNED_MODULES,
  BCRYPT_HASH_REGEX,
  CREDENTIAL_PROP_REGEX,
  EMAIL_REGEX,
  HIGH_ENTROPY_NAMED_SECRET_REGEX,
  NAMED_SECRET_LITERAL_REGEX,
  VENDOR_PREFIX_SECRET_REGEX,
  frontendSrc,
  isSyntheticSecretLiteral,
  repoRoot,
} from "./constants.mjs";

/** Scans one fixture/mcp file's text for a real-shaped bcrypt hash (outside
 *  the allow-listed dummy value) or an email address on a non-placeholder,
 *  non-reserved domain, appending any findings to `errors`. */
function checkFixtureFile(file, text, errors) {
  BCRYPT_HASH_REGEX.lastIndex = 0;
  let bcryptMatch;
  while ((bcryptMatch = BCRYPT_HASH_REGEX.exec(text)) !== null) {
    if (ALLOWED_BCRYPT_HASHES.has(bcryptMatch[0])) continue;
    const line = text.slice(0, bcryptMatch.index).split("\n").length;
    errors.push(
      `${relative(repoRoot, file)}:${line}: contains a real-shaped bcrypt hash — ` +
        "fixture data must use the repo's dummy bcrypt value, not a real-looking hash",
    );
  }

  EMAIL_REGEX.lastIndex = 0;
  let emailMatch;
  while ((emailMatch = EMAIL_REGEX.exec(text)) !== null) {
    const domain = emailMatch[1].toLowerCase();
    if (ALLOWED_EMAIL_DOMAINS.has(domain)) continue;
    if (domain.endsWith(".test")) continue; // RFC 2606 reserved TLD (design.md Decision 4.1)
    const line = text.slice(0, emailMatch.index).split("\n").length;
    errors.push(
      `${relative(repoRoot, file)}:${line}: contains an email address on a non-placeholder domain ` +
        `("${domain}") — fixture data must use an allow-listed placeholder domain ` +
        `(${[...ALLOWED_EMAIL_DOMAINS].join(", ")}, or any .test domain)`,
    );
  }
}

/** Scans one `mcp`-surface file's text for a hardcoded credential-shaped
 *  string literal (design.md Decision 4a), appending findings to `errors`.
 *  A synthetic-marker-carrying value is exempted (design.md Decision 4). */
function checkSecretLiterals(file, text, errors) {
  VENDOR_PREFIX_SECRET_REGEX.lastIndex = 0;
  let vendorMatch;
  while ((vendorMatch = VENDOR_PREFIX_SECRET_REGEX.exec(text)) !== null) {
    const value = vendorMatch[0];
    if (isSyntheticSecretLiteral(value)) continue;
    const line = text.slice(0, vendorMatch.index).split("\n").length;
    errors.push(
      `${relative(repoRoot, file)}:${line}: contains a hardcoded vendor-prefixed credential-shaped ` +
        `literal — carry a synthetic marker (e.g. "should-never", "dummy") if this is a test fixture`,
    );
  }

  NAMED_SECRET_LITERAL_REGEX.lastIndex = 0;
  let namedMatch;
  while ((namedMatch = NAMED_SECRET_LITERAL_REGEX.exec(text)) !== null) {
    const value = namedMatch[2];
    if (isSyntheticSecretLiteral(value)) continue;
    const line = text.slice(0, namedMatch.index).split("\n").length;
    errors.push(
      `${relative(repoRoot, file)}:${line}: identifier "${namedMatch[1]}" is assigned a hardcoded ` +
        `credential-shaped literal — carry a synthetic marker (e.g. "should-never", "dummy") if this ` +
        "is a test fixture",
    );
  }
}

/** Scans one delivery-evidence/docs/notes-surface file's text for a
 *  credential-shaped string (HEL-846 design.md Decision 2/4), appending
 *  findings to `errors`. Reuses `VENDOR_PREFIX_SECRET_REGEX` unchanged and
 *  adds the new high-entropy named-literal rule; both are exempted only via
 *  `isSyntheticSecretLiteral`. Deliberately does NOT reuse
 *  `NAMED_SECRET_LITERAL_REGEX` — measured to produce ~15 false positives
 *  against already-committed, immutable archived evidence (design.md
 *  Decision 2). The failure message never echoes the matched value — only
 *  file, line, and the convention hint — which is what makes this check's
 *  own transcripts safe to paste into committed evidence (design.md
 *  Decision 2a). For the delivery-evidence surfaces, eliding the value is
 *  explicitly as acceptable as marking it synthetic. */
function checkDeliverySecrets(file, text, errors) {
  VENDOR_PREFIX_SECRET_REGEX.lastIndex = 0;
  let vendorMatch;
  while ((vendorMatch = VENDOR_PREFIX_SECRET_REGEX.exec(text)) !== null) {
    const value = vendorMatch[0];
    if (isSyntheticSecretLiteral(value)) continue;
    const line = text.slice(0, vendorMatch.index).split("\n").length;
    errors.push(
      `${relative(repoRoot, file)}:${line}: contains a hardcoded vendor-prefixed credential-shaped ` +
        'literal — carry a synthetic marker (e.g. "should-never", "dummy") or elide the value ' +
        "before committing",
    );
  }

  HIGH_ENTROPY_NAMED_SECRET_REGEX.lastIndex = 0;
  let namedMatch;
  while ((namedMatch = HIGH_ENTROPY_NAMED_SECRET_REGEX.exec(text)) !== null) {
    const value = namedMatch[2];
    if (isSyntheticSecretLiteral(value)) continue;
    const line = text.slice(0, namedMatch.index).split("\n").length;
    errors.push(
      `${relative(repoRoot, file)}:${line}: identifier "${namedMatch[1]}" is assigned a ` +
        'high-entropy credential-shaped value — carry a synthetic marker (e.g. "should-never", ' +
        '"dummy") or elide the value before committing',
    );
  }
}

/** Extracts every relative-import specifier from a source file's text —
 *  both the static forms (`from "./x"`/`import "../y/z"`) AND the call
 *  forms (`await import("./x")`, `require("./x")`), so a component pulled
 *  in via `React.lazy(() => import("./x"))` or a dynamic `import()` is
 *  walked exactly like a static import (skeptic-final-1.md CR1 — the
 *  original `from|import\s+` regex required whitespace immediately after
 *  `import`, which a call-form `import(` never has, so it silently never
 *  matched the call form at all). Deliberately regex-based (mirrors
 *  `check-scala-quality.mjs`'s own text-pattern approach) — no TS compiler
 *  dependency needed for this scope. */
function extractRelativeImports(text) {
  const specifiers = [];
  const importRegex = /(?:from|import|require)\s*\(?\s*["']([^"']+)["']/g;
  let match;
  while ((match = importRegex.exec(text)) !== null) {
    const specifier = match[1];
    if (specifier.startsWith(".")) specifiers.push(specifier);
  }
  return specifiers;
}

/** Resolves a relative import specifier from `fromFile` to an actual file on
 *  disk, trying the extensions/`index` conventions this repo's Vite/TS setup
 *  supports. Returns `null` for a specifier that can't be resolved to a real
 *  file (e.g. a CSS import) — never thrown, since this is a best-effort
 *  structural walk, not a full module resolver. */
function resolveImport(fromFile, specifier) {
  const base = resolve(dirname(fromFile), specifier);
  const candidates = [
    base,
    `${base}.ts`,
    `${base}.tsx`,
    join(base, "index.ts"),
    join(base, "index.tsx"),
  ];
  for (const candidate of candidates) {
    try {
      if (statSync(candidate).isFile()) return candidate;
    } catch {
      // not a file at this candidate path — try the next one
    }
  }
  return null;
}

function moduleBasename(filePath) {
  const name = filePath.split("/").pop() ?? filePath;
  return name.replace(/\.(tsx|ts)$/, "").replace(/\/index$/, "");
}

/** BFS over the relative-import graph rooted at `rootFile`, restricted to
 *  files under `frontend/src` (never follows into node_modules — those
 *  specifiers are never relative). Returns the first banned module reached,
 *  along with the import chain that reached it, or `null` if none. A file
 *  reached through the walk that cannot be read is appended to
 *  `accessErrors` naming it and the underlying error, then skipped (HEL-993
 *  design.md Decision 2): the walk past that node is now incomplete, so "no
 *  banned import found" would be unproven, not a genuine clean result. This
 *  is an independent catch site from `readSurfaceFiles` above — a mutation
 *  of one leaves the other green, so each needs its own self-test case. */
function findBannedImport(rootFile, accessErrors) {
  const visited = new Set([rootFile]);
  const queue = [{ file: rootFile, chain: [rootFile] }];

  while (queue.length > 0) {
    const { file, chain } = queue.shift();
    let text;
    try {
      text = readFileSync(file, "utf8");
    } catch (err) {
      accessErrors.push(
        `${relative(repoRoot, file)}: cannot read file reached through the import-graph walk from ` +
          `${relative(repoRoot, rootFile)} (${err.code ?? err.message}) — the walk is incomplete and proves nothing`,
      );
      continue;
    }

    for (const specifier of extractRelativeImports(text)) {
      const resolved = resolveImport(file, specifier);
      if (!resolved) continue;
      if (BANNED_MODULES.has(moduleBasename(resolved))) {
        return { bannedModule: relative(repoRoot, resolved), chain: [...chain, resolved] };
      }
      if (!resolved.startsWith(frontendSrc)) continue;
      if (visited.has(resolved)) continue;
      visited.add(resolved);
      queue.push({ file: resolved, chain: [...chain, resolved] });
    }
  }
  return null;
}

function checkTextPatterns(file, text, errors) {
  CREDENTIAL_PROP_REGEX.lastIndex = 0;
  let match;
  while ((match = CREDENTIAL_PROP_REGEX.exec(text)) !== null) {
    const key = `${relative(repoRoot, file)}:${match.index}`;
    if (ALLOWED_CREDENTIAL_PROPS.has(key)) continue;
    const line = text.slice(0, match.index).split("\n").length;
    errors.push(
      `${relative(repoRoot, file)}:${line}: declares a property literally named "credential" — ` +
        "the agent/chat surface must never carry a credential-shaped field",
    );
  }
}

/** Runs every check named in `surface.checks` over `files`, appending
 *  findings to `errors`. This is the ONLY place checks are dispatched —
 *  driven entirely by the `SURFACES` table entry, never by a surface's `id`
 *  string matched elsewhere (see the entry's header "the table is load-bearing"
 *  note). `textByFile` holds each file's text read once up front by
 *  `readSurfaceFiles` (HEL-993 design.md Decision 1) — `files` here is
 *  ALREADY filtered to files that were readable, so a lookup miss can never
 *  happen; a text-needing check never re-reads. `accessErrors` is threaded
 *  through only for `findBannedImport`'s independent BFS read failures. */
export function runChecksForSurface(surface, files, textByFile, accessErrors, errors) {
  for (const file of files) {
    if (surface.checks.includes("importGraph")) {
      const found = findBannedImport(file, accessErrors);
      if (found) {
        const chainStr = found.chain.map((f) => relative(repoRoot, f)).join(" -> ");
        errors.push(
          `${relative(repoRoot, file)}: transitively imports banned module "${found.bannedModule}" (${chainStr})`,
        );
      }
    }

    const needsText =
      surface.checks.includes("credentialProp") ||
      surface.checks.includes("bcrypt") ||
      surface.checks.includes("email") ||
      surface.checks.includes("secretLiteral") ||
      surface.checks.includes("deliverySecret");
    if (!needsText) continue;

    const text = textByFile.get(file);

    if (surface.checks.includes("credentialProp")) checkTextPatterns(file, text, errors);
    // bcrypt and email are always checked together by `checkFixtureFile` —
    // every surface that declares one declares both today (design.md
    // Decision 3's fixture-style checks are a pair, not independent knobs).
    if (surface.checks.includes("bcrypt") || surface.checks.includes("email")) {
      checkFixtureFile(file, text, errors);
    }
    if (surface.checks.includes("secretLiteral")) checkSecretLiterals(file, text, errors);
    if (surface.checks.includes("deliverySecret")) checkDeliverySecrets(file, text, errors);
  }
}
