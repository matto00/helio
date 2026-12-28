// `test-rules.json`, and its agreement with the `## Test rules` section of CONTRIBUTING.md (design D2). Both are read
// from the judged tree. Comparing two old commits, which may not have them, reads the working tree instead.
import { readFileSync } from "node:fs";
import { join } from "node:path";

import { git, Unreadable } from "./git.mjs";

export const SETTINGS_FILE = "test-rules.json";
export const DOC_FILE = "CONTRIBUTING.md";

const fail = (message) => {
  throw new Unreadable("settings", message);
};

function reader(ctx, trees) {
  return (path) => {
    try {
      if (trees.mode === "two-commits") {
        const root = git(ctx, ["rev-parse", "--show-toplevel"]).trim();
        return readFileSync(join(root, path), "utf8");
      }
      return trees.readHead([path]).get(path);
    } catch (error) {
      return fail(`can't read ${path}: ${error.message}`);
    }
  };
}

function parse(text) {
  let settings;
  try {
    settings = JSON.parse(text);
  } catch (error) {
    fail(`${SETTINGS_FILE} is not JSON: ${error.message}`);
  }
  for (const key of ["browserSecondsPerTicket", "ciRunnerMinutes"]) {
    if (!(typeof settings?.[key] === "number" && settings[key] > 0)) {
      fail(`${SETTINGS_FILE}: "${key}" must be a positive number`);
    }
  }
  const labels = Object.entries(settings.browserTestLabels ?? {});
  if (labels.length === 0 || labels.some(([name, why]) => !name.startsWith("@") || !why)) {
    fail(`${SETTINGS_FILE}: "browserTestLabels" must map at least one "@name" to what it means`);
  }
  return settings;
}

function sectionOf(doc) {
  const found = /^## Test rules\n([\s\S]*?)(?=^## |(?![\s\S]))/m.exec(doc);
  if (!found) fail(`${DOC_FILE} has no "## Test rules" section`);
  return found[1].replace(/\s+/g, " ");
}

function checkNumber(section, value, unit) {
  const stated = [...section.matchAll(new RegExp(`(\\d+) ${unit}`, "g"))].map((m) => Number(m[1]));
  const where = `${SETTINGS_FILE} and the "## Test rules" section of ${DOC_FILE} disagree`;
  if (!stated.includes(value)) fail(`${where}: the section does not say "${value} ${unit}"`);
  const other = stated.find((n) => n !== value);
  if (other !== undefined) {
    fail(`${where}: the section says "${other} ${unit}", the file says ${value}`);
  }
}

export function readSettings(ctx, trees) {
  const read = reader(ctx, trees);
  const settings = parse(read(SETTINGS_FILE));
  const section = sectionOf(read(DOC_FILE));
  checkNumber(section, settings.browserSecondsPerTicket, "seconds");
  checkNumber(section, settings.ciRunnerMinutes, "runner minutes");
  for (const label of Object.keys(settings.browserTestLabels)) {
    if (!section.includes(`\`${label}\``)) {
      fail(`the "## Test rules" section of ${DOC_FILE} does not state the label \`${label}\``);
    }
  }
  return { labels: Object.keys(settings.browserTestLabels) };
}
