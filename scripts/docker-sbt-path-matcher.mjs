// Path patterns for scripts/docker-sbt-fake-repo.mjs (HEL-2142). A pattern is literal text, not a regular expression:
// a leading ^ anchors the start, a trailing $ the end, and a backslash makes the next character literal (so the
// spelling `\.jar$` still means ".jar" at the end of the path).
export function pathMatcher(spec) {
  let text = "";
  let anchoredStart = false;
  let anchoredEnd = false;
  for (let i = 0; i < spec.length; i++) {
    const c = spec[i];
    if (c === "\\" && i + 1 < spec.length) text += spec[++i];
    else if (c === "^" && i === 0) anchoredStart = true;
    else if (c === "$" && i === spec.length - 1) anchoredEnd = true;
    else text += c;
  }
  if (anchoredStart && anchoredEnd) return (path) => path === text;
  if (anchoredStart) return (path) => path.startsWith(text);
  if (anchoredEnd) return (path) => path.endsWith(text);
  return (path) => path.includes(text);
}
