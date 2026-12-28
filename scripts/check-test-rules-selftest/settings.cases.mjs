import { test } from "node:test";

import { assertFails, judge, RULES_DOC, SETTINGS } from "./fixture.mjs";

const withSettings = (patch) => ({ "test-rules.json": JSON.stringify({ ...SETTINGS, ...patch }) });

const bad = [
  ["missing settings file", { "test-rules.json": null }, /test-rules\.json/],
  ["settings that are not JSON", { "test-rules.json": "{" }, /test-rules\.json/],
  ["a number that is not positive", withSettings({ ciRunnerMinutes: 0 }), /ciRunnerMinutes/],
  ["an empty label list", withSettings({ browserTestLabels: {} }), /browserTestLabels/],
  ["no Test rules section", { "CONTRIBUTING.md": "# Doc\n" }, /## Test rules/],
  [
    "a number the section doesn't state",
    withSettings({ browserSecondsPerTicket: 60 }),
    /60 seconds/,
  ],
  [
    "a second, different number in the section",
    { "CONTRIBUTING.md": RULES_DOC.replace("Labels:", "Or 90 seconds. Labels:") },
    /90 seconds/,
  ],
  [
    "a label the section doesn't state",
    { "CONTRIBUTING.md": RULES_DOC.replace("`@focus`, ", "") },
    /@focus/,
  ],
];

for (const [name, changes, pattern] of bad) {
  test(`settings: ${name} fails`, () => {
    assertFails(judge({}, changes), "settings", pattern);
  });
}
