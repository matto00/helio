// The files under test are loaded from NIGHTLY_ROOT (default: this repository), so `--mutate` can point the same cases
// at a scratch copy with one rule edited out.
import { createRequire } from "node:module";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

export const REPO_ROOT = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
export const ROOT = process.env.NIGHTLY_ROOT || REPO_ROOT;
export const at = (path) => join(ROOT, path);

// Resolved, not assumed to be in the checkout: a worktree inside the main checkout takes its packages from there.
const fromRepo = createRequire(join(REPO_ROOT, "package.json"));
export const resolvePackage = (name) => fromRepo.resolve(name);
export const NODE_MODULES = dirname(dirname(resolvePackage("js-yaml/package.json")));
export const load = (path) => import(pathToFileURL(at(path)).href);
