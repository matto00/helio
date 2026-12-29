// The one annotation that carries failed browser test names (HEL-2306): written by
// e2e/support/failedTestsReporter.ts, read by flaky.mjs and gather.mjs. Names only, never error text. CommonJS so the
// Playwright reporter and the node scripts load the same code.
const TITLE = "helio-e2e-failed";
// GitHub cuts a message at 4,096 characters; names are added while the whole command stays under this.
const MAX_COMMAND = 3500;
const TITLE_CAP = 300;
const PREFIX = `::error title=${TITLE}::`;

/** A test's name: its describe titles and its own title, without the empty ones. */
const testName = (titles) => titles.filter(Boolean).join(" › ").slice(0, TITLE_CAP);

const escapeData = (s) => s.replaceAll("%", "%25").replaceAll("\r", "%0D").replaceAll("\n", "%0A");

/** `{"failed":<true count>,"tests":[...]}`, with as many names as fit. */
function messageFor(tests) {
  const named = [];
  for (const { file, title } of tests) {
    const next = [...named, { file, title }];
    const command = PREFIX + escapeData(JSON.stringify({ failed: tests.length, tests: next }));
    if (Buffer.byteLength(command) >= MAX_COMMAND) break;
    named.push(next.at(-1));
  }
  return JSON.stringify({ failed: tests.length, tests: named });
}

const commandFor = (tests) => (tests.length ? PREFIX + escapeData(messageFor(tests)) : "");

const isName = (t) => typeof t?.file === "string" && typeof t?.title === "string";

/** The failed tests of one job's annotations; `null` when it has none of ours. Throws on one it cannot read. */
function parseAnnotations(annotations) {
  if (!Array.isArray(annotations)) throw new Error("annotations are not a list");
  const ours = annotations.filter((a) => a?.title === TITLE);
  if (ours.length === 0) return null;
  let failed = 0;
  const tests = [];
  for (const { message } of ours) {
    const data = JSON.parse(message);
    if (!Number.isInteger(data?.failed) || !Array.isArray(data.tests) || !data.tests.every(isName))
      throw new Error(`unknown shape of a ${TITLE} annotation`);
    failed += data.failed;
    tests.push(...data.tests.map(({ file, title }) => ({ file, title })));
  }
  return { failed, tests };
}

module.exports = { TITLE, testName, messageFor, commandFor, parseAnnotations };
