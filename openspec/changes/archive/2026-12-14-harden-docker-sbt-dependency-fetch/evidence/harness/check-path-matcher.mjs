// Network-free check of scripts/docker-sbt-path-matcher.mjs against the exact --match patterns every recorded
// simulation passed (evidence/*.txt "args:" lines) and the request paths those simulations produced.
import { pathMatcher } from "../../../../../../scripts/docker-sbt-path-matcher.mjs";

const cases = [
  // [pattern as passed on the command line, path, expected]
  ["\\.jar$", "/maven2/org/scala-sbt/sbt/2.0.9/sbt-2.0.9.jar", true],
  ["\\.jar$", "/maven2/org/scala-sbt/sbt/2.0.9/sbt-2.0.9.pom", false],
  ["\\.jar$", "/maven2/org/scala-sbt/sbt/2.0.9/sbt-2.0.9.jar.sha1", false],
  ["\\.jar$", "/maven2/a/b/xjar", false],
  ["^/maven2", "/maven2/org/scala-sbt/sbt/2.0.9/sbt-2.0.9.pom", true],
  ["^/maven2", "/other/maven2/x", false],
  ["sbt-2\\.0\\.9\\.pom", "/maven2/org/scala-sbt/sbt/2.0.9/sbt-2.0.9.pom", true],
  ["sbt-2\\.0\\.9\\.pom", "/maven2/org/scala-sbt/sbt/2.0.9/sbt-2.0.9.pom.sha1", true],
  ["sbt-2\\.0\\.9\\.pom", "/maven2/org/scala-sbt/sbt/2.0.9/sbt-2x0y9.pom", false],
  ["sbt-2\\.0\\.9\\.pom", "/maven2/org/scala-sbt/sbt/2.0.9/sbt-2.0.9.jar", false],
  // regex syntax is now plain text, never interpreted
  [".*", "/maven2/x", false],
  ["(a+)+$", "/maven2/aaaa", false],
  ["^/maven2/x$", "/maven2/x", true],
  ["^/maven2/x$", "/maven2/xy", false],
];

let bad = 0;
for (const [pattern, path, expected] of cases) {
  const got = pathMatcher(pattern)(path);
  const ok = got === expected;
  if (!ok) bad++;
  console.log(`${ok ? "ok  " : "FAIL"} ${JSON.stringify(pattern)} ${JSON.stringify(path)} -> ${got} (expected ${expected})`);
}
console.log(bad === 0 ? `all ${cases.length} checks passed` : `${bad} of ${cases.length} checks FAILED`);
process.exit(bad === 0 ? 0 : 1);
