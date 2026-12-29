// The ticket texts (HEL-2306). Test names and commit titles are untrusted: cleaned, cut and put in code spans, so no
// mention or link is made from them.
import { createHash } from "node:crypto";

export const RED_MARKER = "helio-nightly-red";
export const FLAKY_PREFIX = "helio-flaky-";
export const RED_TITLE = "Nightly browser checks are failing";
const CAP = 200;
const RULE =
  "The repair must name the cause. A longer wait or a retry without a cause is not a repair. The test keeps running " +
  "on pull requests until then.";

/** Without control and format characters, backticks, backslashes and markdown brackets. */
export const cleanText = (value) =>
  String(value ?? "")
    .replace(/[\p{Cc}\u2028\u2029]+/gu, " ")
    .replace(/[\p{Cf}`\\[\]()<>]/gu, "")
    .replace(/\s+/g, " ")
    .trim();
export const clean = (value) => cleanText(value).slice(0, CAP);
const span = (value) => `\`${clean(value)}\``;
// A workflow's own job name, `sweep (3)`, keeps its parentheses; anything else is cleaned like the rest.
const jobSpan = (name) => (/^[\w ()-]{1,40}$/.test(name) ? `\`${name}\`` : span(name));

export const markerFor = (file, title) =>
  FLAKY_PREFIX + createHash("sha256").update(`${file}${title}`).digest("hex").slice(0, 12);
export const nightMark = (night) => `helio-night-${night}`;
/** Whether `text` has the `Run:` line of `redText` for exactly this run. Linear may rewrite the link as `<url>` or
 *  `[url](url)`; a longer run number is another run. */
export const holdsRun = (text, runUrl) =>
  new RegExp(`^Run: [<\\[]?${runUrl.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}(?![0-9])`, "m").test(
    String(text ?? ""),
  );
export const ownTitle = (title) => title.split(" › ").at(-1);

const short = (sha) => span(String(sha).slice(0, 8));

/** The body of the red-night ticket or comment. `red.detailsMissing`: only the run and the night are known. */
export function redText(red) {
  const lines = ["The nightly browser checks failed.", "", `Run: ${red.runUrl}`, ""];
  if (red.detailsMissing) {
    lines.push("The details could not be read. Open the run.", "");
  } else {
    lines.push("Failed tests:", "");
    for (const t of red.tests) lines.push(`- ${span(t.file)} ${span(t.title)}`);
    if (red.failed > red.tests.length) lines.push(`- and ${red.failed - red.tests.length} more`);
    if (red.failed === 0 && red.tests.length === 0) lines.push("- none was named");
    lines.push("");
    if (red.unnamed.length)
      lines.push(`Stopped without naming a test: ${red.unnamed.map(jobSpan).join(", ")}`, "");
    if (!red.lastGreen) {
      lines.push("No green night on record, so no commits are listed.", "");
    } else {
      lines.push(`Last green commit: ${short(red.lastGreen.sha)} (${red.lastGreen.runUrl})`, "");
      lines.push("Commits since:", "");
      for (const c of red.commits) lines.push(`- ${short(c.sha)} ${span(c.subject)}`);
      if (red.commitsMore > 0) lines.push(`- and ${red.commitsMore} more`);
      lines.push("", `Compare: ${red.compareUrl}`, "");
    }
  }
  lines.push(nightMark(red.night));
  return lines.join("\n");
}

export const flakyTitle = (finding) =>
  `Browser test fails and then passes: ${clean(ownTitle(finding.title)).slice(0, 120)}`;

export function flakyText(finding) {
  return [
    "This browser test failed and then passed on a rerun of the same commit, more than once in 14 days.",
    "",
    `Test: ${span(finding.file)} ${span(finding.title)}`,
    "",
    "Runs:",
    "",
    ...finding.events.map((e) => `- ${e.runUrl} at ${short(e.sha)}, job ${jobSpan(e.job)}`),
    "",
    RULE,
    "",
    markerFor(finding.file, finding.title),
  ].join("\n");
}
