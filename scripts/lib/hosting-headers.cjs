// HEL-1859 D6: the one reader of `firebase.json` response headers. Used by check-landing-build, check-hosting-headers, the
// `vite preview` / dev plugin (shellRoutingPlugin) and the jest tests, so no two places can disagree on which blocks match.
// CommonJS on purpose: jest (ts-jest, CJS) and the ESM scripts and Vite config can all load it.
"use strict";

/** Same matching as Firebase Hosting: a glob `source` (`**` any, `*` within a segment) or an RE2 `regex`. */
function headerRuleMatches(rule, path) {
  if (rule.regex !== undefined) return new RegExp(rule.regex).test(path);
  const body = rule.source
    .replace(/[.+?^${}()|[\]\\]/g, "\\$&")
    .replace(/\*\*/g, "__ANY__")
    .replace(/\*/g, "[^/]*")
    .replace(/__ANY__/g, ".*");
  return new RegExp(`^${body}$`).test(path);
}

/**
 * The headers a request for `path` ends up with. Firebase matches the REQUESTED path (before rewrites) against every
 * block in order; for one key the last value wins (superstatic `setHeader`, design.md D1). Keys are lower-cased.
 */
function effectiveHeaders(hosting, path) {
  const out = {};
  for (const rule of hosting.headers) {
    if (!headerRuleMatches(rule, path)) continue;
    for (const h of rule.headers) out[h.key.toLowerCase()] = h.value;
  }
  return out;
}

/**
 * The text of every inline script that runs: no `src`, not a JSON data block, not empty. The one extractor of the check, its
 * selftest, the jest test and the e2e spec. Tag names are case-insensitive and an end tag may carry whitespace or attributes
 * before `>` (`</script >`, `</SCRIPT foo>`): a browser ends the script there, so the hash check must too.
 */
function inlineScriptTexts(html) {
  const texts = [];
  for (const m of html.matchAll(/<script\b([^>]*)>([\s\S]*?)<\/script\b[^>]*>/gi)) {
    const [, attrs, text] = m;
    if (/\bsrc\s*=/i.test(attrs) || /type\s*=\s*["'][^"']*json/i.test(attrs) || text.trim() === "")
      continue;
    texts.push(text);
  }
  return texts;
}

module.exports = { headerRuleMatches, effectiveHeaders, inlineScriptTexts };
