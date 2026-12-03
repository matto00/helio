#!/usr/bin/env node
// HEL-1561: proves the helio-mcp npm publish workflow's tag namespace (`helio-mcp-v*`) is disjoint from the app
// release tags (`v*`): the publish workflow must fire on a helio-mcp tag and never on an app tag, and no other
// workflow may fire on a helio-mcp tag. Every `.github/workflows/*.yml` is parsed with js-yaml and judged on the
// parsed tree. Anything this check cannot establish is an error (fail closed).
//
// What counts as a `push` trigger firing on a tag push:
//   - bare `on: push`, `on: [push]`, or `push:` with no filters fires on every tag;
//   - `tags` is matched against GitHub's filter patterns (`*`, `**`, `?`, `+`, `[...]`, leading `!` negation);
//   - `tags-ignore` fires unless one of its patterns excludes the tag;
//   - `branches`/`branches-ignore` only: a tag push never matches;
//   - `paths`/`paths-ignore` only (no tags filter): treated as firing (fail closed).
//
// Usage: node check-workflow-tag-namespaces.mjs [repoRoot]

import { readFileSync, readdirSync, realpathSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import { load } from "js-yaml";

export const PUBLISH_WORKFLOW = "publish-helio-mcp.yml";
export const PUBLISH_TAG = "helio-mcp-v0.1.0";
export const APP_TAGS = ["v0.10.0", "v1.0.0", "v0.7.4"];

/** A character as a literal in a RegExp: every regex metacharacter, backslash included, is escaped. */
function escapeLiteral(c) {
  return c.replace(/[\\^$.*+?()[\]{}|/]/g, "\\$&");
}

/** One GitHub tag-filter glob as a RegExp. Throws on a construct it does not model (fail closed). */
export function globToRegExp(glob) {
  let re = "";
  for (let i = 0; i < glob.length; i++) {
    const c = glob[i];
    if (c === "*") {
      if (glob[i + 1] === "*") {
        re += ".*";
        i++;
      } else re += "[^/]*";
    } else if (c === "?" || c === "+") {
      if (re === "") throw new Error(`pattern "${glob}": "${c}" with nothing before it`);
      // GitHub: `?` is zero or one of the preceding character, `+` one or more.
      re = re.replace(/((?:\\.|\[[^\]]*\]|[^\\\]])$)/, `(?:$1)${c}`);
    } else if (c === "[") {
      const end = glob.indexOf("]", i);
      if (end === -1) throw new Error(`pattern "${glob}": unterminated [`);
      if (glob[i + 1] === "^" || glob[i + 1] === "!")
        throw new Error(
          `pattern "${glob}": bracket negation ([^...] / [!...]) is not GitHub filter syntax`,
        );
      re += `[${glob.slice(i + 1, end).replace(/\\/g, "\\\\")}]`;
      i = end;
    } else if (c === "\\") {
      // GitHub: a backslash makes the next character literal.
      re += escapeLiteral(glob[i + 1] ?? "\\");
      i++;
    } else re += escapeLiteral(c);
  }
  return new RegExp(`^${re}$`);
}

/** GitHub applies the patterns in order; a `!` pattern that matches removes an earlier match. */
export function tagFilterMatches(patterns, tag) {
  if (!Array.isArray(patterns)) throw new Error("a tags filter must be a list of patterns");
  let matched = false;
  for (const p of patterns) {
    if (typeof p !== "string") throw new Error("a tags pattern must be a string");
    if (p.startsWith("!")) {
      if (globToRegExp(p.slice(1)).test(tag)) matched = false;
    } else if (globToRegExp(p).test(tag)) matched = true;
  }
  return matched;
}

const asList = (v) => (typeof v === "string" ? [v] : v);

/** The parsed `push` config of a workflow `on:` value: `undefined` when it has no push trigger, `{}` when unfiltered. */
export function pushConfig(on) {
  if (typeof on === "string") return on === "push" ? {} : undefined;
  if (Array.isArray(on)) return on.includes("push") ? {} : undefined;
  if (on && typeof on === "object") {
    if (!("push" in on)) return undefined;
    return on.push ?? {};
  }
  throw new Error("unrecognised `on:` shape");
}

/** True when a push of `tag` would trigger a workflow with this `on:` value. */
export function pushMatchesTag(on, tag) {
  const cfg = pushConfig(on);
  if (cfg === undefined) return false;
  if (typeof cfg !== "object" || Array.isArray(cfg)) throw new Error("unrecognised `push:` shape");
  if ("tags" in cfg) return tagFilterMatches(asList(cfg.tags), tag);
  if ("tags-ignore" in cfg) {
    const ignored = asList(cfg["tags-ignore"]);
    if (!Array.isArray(ignored)) throw new Error("tags-ignore must be a list");
    return !ignored.some((p) => globToRegExp(p).test(tag));
  }
  if ("branches" in cfg || "branches-ignore" in cfg) {
    const onlyBranchFilters = Object.keys(cfg).every(
      (k) => k === "branches" || k === "branches-ignore",
    );
    if (onlyBranchFilters) return false;
  }
  return true;
}

/** Event names present in an `on:` value. */
function eventNames(on) {
  if (typeof on === "string") return [on];
  if (Array.isArray(on)) return on;
  return Object.keys(on ?? {});
}

/** Judge a map of workflow file name -> parsed document. Returns a list of error strings. */
export function checkNamespaces(workflows) {
  const errors = [];
  const publish = workflows[PUBLISH_WORKFLOW];
  if (!publish) {
    errors.push(`${PUBLISH_WORKFLOW} does not exist`);
  } else {
    try {
      if (!pushMatchesTag(publish.on, PUBLISH_TAG))
        errors.push(`${PUBLISH_WORKFLOW} does not fire on ${PUBLISH_TAG}`);
      for (const t of APP_TAGS) {
        if (pushMatchesTag(publish.on, t))
          errors.push(`${PUBLISH_WORKFLOW} fires on app release tag ${t}`);
      }
      const events = eventNames(publish.on);
      if (events.length !== 1 || events[0] !== "push") {
        errors.push(
          `${PUBLISH_WORKFLOW} must trigger on push of tags only (found: ${events.join(", ")})`,
        );
      }
      const cfg = pushConfig(publish.on);
      if (cfg && typeof cfg === "object" && ("branches" in cfg || "branches-ignore" in cfg)) {
        errors.push(`${PUBLISH_WORKFLOW} must not carry a branches filter`);
      }
    } catch (e) {
      errors.push(`${PUBLISH_WORKFLOW}: ${e.message}`);
    }
  }
  for (const [name, doc] of Object.entries(workflows)) {
    if (name === PUBLISH_WORKFLOW) continue;
    try {
      if (pushMatchesTag(doc.on, PUBLISH_TAG))
        errors.push(`${name} fires on ${PUBLISH_TAG} (a publish tag)`);
    } catch (e) {
      errors.push(`${name}: ${e.message}`);
    }
  }
  return errors;
}

function main() {
  const repoRoot = process.argv[2] ?? join(dirname(fileURLToPath(import.meta.url)), "..");
  const dir = join(repoRoot, ".github", "workflows");
  const workflows = {};
  for (const f of readdirSync(dir).filter((n) => /\.ya?ml$/.test(n))) {
    workflows[f] = load(readFileSync(join(dir, f), "utf8"));
  }
  const errors = checkNamespaces(workflows);
  if (errors.length) {
    for (const e of errors) console.error(`check-workflow-tag-namespaces: ${e}`);
    process.exit(1);
  }
  console.log("check-workflow-tag-namespaces: OK (helio-mcp-v* and v* tag filters are disjoint)");
}

const argv1 = process.argv[1];
if (argv1 && import.meta.url === pathToFileURL(realpathSync(argv1)).href) main();
