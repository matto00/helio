// The branch name picks the suites (D2); a `full-test` pull request says why (D13). Node built-ins only.

export const SUITES = ["frontend", "backend", "full-test"];
const TYPES = ["feature", "task", "bug"];
const TICKET = /^HEL-\d+$/i;
const VERSION = /^\d+\.\d+\.\d+$/;

export const VALID_FORMS = [
  "Valid branch names:",
  "  [feature|task|bug]/frontend/<description>/HEL-N",
  "  [feature|task|bug]/backend/<description>/HEL-N",
  "  [feature|task|bug]/full-test/<description>/HEL-N",
  "  [feature|task|bug]/<description>/HEL-N        (frontend and backend)",
  "  docs/<description>/HEL-N                      (documentation only)",
  "  rc/<x.y.z>/HEL-N                              (release candidate)",
].join("\n");

const refuse = (name, why) => new Error(`branch "${name}": ${why}\n${VALID_FORMS}`);

/** {kind, version?} of a pull request's head branch. Names outside the rule run frontend and backend. */
export function classifyBranch(name) {
  if (!name) throw new Error("no branch name");
  const [type, ...rest] = name.split("/");
  if (type === "docs" && rest.length > 0) {
    const [description, ticket] = rest;
    if (rest.length !== 2 || !description || !TICKET.test(ticket))
      throw refuse(name, "a docs branch is docs/<description>/HEL-N");
    return { kind: "docs" };
  }
  if (type === "rc" && rest.length > 0) {
    const [version, ticket] = rest;
    if (rest.length !== 2 || !VERSION.test(version) || !TICKET.test(ticket))
      throw refuse(name, "a release candidate branch is rc/<x.y.z>/HEL-N");
    return { kind: "rc", version };
  }
  if (!TYPES.includes(type)) return { kind: "both" };
  return { kind: featureKind(name, rest) };
}

function featureKind(name, rest) {
  const [first, second, third] = rest;
  if (rest.length > 3) throw refuse(name, "one part too many");
  if (rest.length === 3) {
    if (!SUITES.includes(first)) throw refuse(name, `unknown suite "${first}"`);
    if (!second || !TICKET.test(third)) throw refuse(name, "a suite needs a description and HEL-N");
    return first;
  }
  if (rest.length === 2 && SUITES.includes(first))
    throw refuse(name, `the suite "${first}" needs both a description and HEL-N`);
  return "both";
}

const NOT_REASONS = ["", "none", "n/a", "na", "to be safe", "tbd"];
// An unclosed comment hides the rest of the body on GitHub too.
const COMMENT = /<!--[\s\S]*?(-->|$)/g;

/** The text of the first `Full-test reason:` line that gives one, or null. */
export function fullTestReason(body) {
  for (const line of String(body ?? "")
    .replace(COMMENT, "")
    .split(/\r?\n/)) {
    const text = /^\s*full-test reason:(.*)$/i.exec(line)?.[1].trim();
    if (text === undefined || /^<.*>$/.test(text)) continue;
    if (!NOT_REASONS.includes(text.replace(/[.!\s]+$/, "").toLowerCase())) return text;
  }
  return null;
}
