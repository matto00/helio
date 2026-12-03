/**
 * HEL-1561 -- whether an entry module is the process's main module.
 *
 * `npx helio-mcp` runs `node_modules/.bin/helio-mcp`, a symlink to `dist/index.js`. Node puts the REAL path in
 * `import.meta.url` but leaves `process.argv[1]` as the symlink, so comparing the two textually is false and the
 * server would exit silently. Resolving `argv[1]` with `realpathSync` makes the comparison symlink-safe (and
 * handles paths with spaces, which a `file://${argv1}` template does not percent-encode).
 */

import { realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";

/** True when `metaUrl` (an entry's `import.meta.url`) is the script `argv1` names; false when `argv1` is
 *  missing or cannot be resolved, or names another module (the entry was merely imported). */
export function isDirectInvocation(metaUrl: string, argv1: string | undefined): boolean {
  if (!argv1) return false;
  try {
    return metaUrl === pathToFileURL(realpathSync(argv1)).href;
  } catch {
    return false;
  }
}
