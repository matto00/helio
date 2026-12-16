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

// ---- What in a built page runs under the script-src policy ------------------------------------------------------------
// ONE parse (parse5, the HTML spec's tree builder: the same decisions a browser takes about tags, attributes, comments,
// entities and duplicate attributes) answers every question. No regex runs over HTML here: a regex cannot tell a real
// attribute from the text of another one, or a tag from a comment that names it (skeptic-final-3).
//
// parse5 is a devDependency of `frontend/` only (one declaration, no second copy at the root), loaded lazily from there so
// a caller that only needs `effectiveHeaders` never needs it, and `npm --prefix frontend ci` (cd-frontend.yml) is enough.
let parse5Module;
function parse5() {
  if (!parse5Module) {
    const { createRequire } = require("node:module");
    const { join } = require("node:path");
    parse5Module = createRequire(join(__dirname, "../../frontend/package.json"))("parse5");
  }
  return parse5Module;
}

// Attributes that hold a URL a click, a load or a submit navigates to.
const URL_ATTRIBUTES = new Set([
  "href",
  "src",
  "action",
  "formaction",
  "data",
  "poster",
  "cite",
  "background",
  "codebase",
  "longdesc",
  "ping",
  "usemap",
  "manifest",
]);
// A data block (`application/json`, `application/ld+json`, `text/json`...) is never executed.
const JSON_TYPE = /^[a-z]+\/([a-z0-9.+-]*\+)?json$/;

/** What a URL parser sees: leading/trailing C0 controls and spaces go, tab and newlines are removed anywhere. */
function normalisedUrl(value) {
  // eslint-disable-next-line no-control-regex
  return value.replace(/^[\u0000- ]+|[\u0000- ]+$/g, "").replace(/[\t\n\r]/g, "");
}

const textOf = (el) =>
  el.childNodes
    .filter((c) => c.nodeName === "#text")
    .map((c) => c.value)
    .join("");

function walk(node, out, parse, depth) {
  if (node.nodeName === "script") {
    const attrs = node.attrs;
    // External: an HTML script's `src`, an SVG script's `href` / `xlink:href`. Matched by the attribute NAME, never by a
    // substring of the markup (`data-src` and `title="a src=b"` are not `src`).
    const external = attrs.some(
      (a) => a.name === (node.namespaceURI?.endsWith("/svg") ? "href" : "src"),
    );
    const type = attrs.find((a) => a.name === "type");
    const isData = type !== undefined && JSON_TYPE.test(type.value.trim().toLowerCase());
    const text = textOf(node);
    if (!external && !isData && text.trim() !== "") {
      out.scripts.push(text);
      // A script with no end tag runs to the end of the file and the browser does not run it; the tree cannot say what
      // the author meant. Ambiguous, so the check fails rather than passes silently.
      if (!node.sourceCodeLocation?.endTag)
        out.ambiguous.push(
          "an unclosed <script> (it has no end tag; browsers do not run it, so it is certainly a mistake)",
        );
    }
  }
  for (const a of node.attrs ?? []) {
    // Any `on*` attribute, any element, any namespace: a hash cannot allow it (only 'unsafe-hashes' could).
    if (/^on./.test(a.name)) out.handlers.push(`${a.name} on <${node.nodeName}>`);
    if (URL_ATTRIBUTES.has(a.name) && /^javascript:/i.test(normalisedUrl(a.value)))
      out.javascriptUrls.push(`${a.name} on <${node.nodeName}>`);
    if (
      node.nodeName === "meta" &&
      a.name === "content" &&
      /javascript:/i.test(a.value.replace(/\s/g, ""))
    )
      out.javascriptUrls.push("content on <meta> (a refresh to javascript:)");
    // An iframe srcdoc is a whole document that inherits this policy: inspect it like a page.
    if (a.name === "srcdoc" && depth < 4) merge(out, inspect(a.value, parse, depth + 1));
  }
  // `<template>` content is inert until cloned into the page, where its scripts would need a hash: counted.
  for (const child of [...(node.childNodes ?? []), ...(node.content ? [node.content] : [])])
    walk(child, out, parse, depth);
}

const merge = (into, from) => {
  for (const k of Object.keys(into)) into[k].push(...from[k]);
};

function inspect(html, parse, depth = 0) {
  const out = { scripts: [], handlers: [], javascriptUrls: [], ambiguous: [] };
  walk(parse(html, { sourceCodeLocationInfo: true }), out, parse, depth);
  return out;
}

/**
 * Everything in `html` the script-src policy has to account for: `scripts` (the text of every inline script that runs: not
 * external, not a JSON data block, not empty; each needs its hash), `handlers` (`on*` attributes), `javascriptUrls`, and
 * `ambiguous` (forms whose behaviour the tree cannot settle). The page is parsed twice, with scripting on (`<noscript>`
 * content is text) and off (it is markup), and what only the second finds is added: whichever way a browser is
 * configured, a script hiding in a `<noscript>` must carry a hash. Fail-safe by construction.
 */
function inspectHtml(html) {
  const { parse } = parse5();
  const on = inspect(html, (h, o) => parse(h, { ...o, scriptingEnabled: true }));
  const off = inspect(html, (h, o) => parse(h, { ...o, scriptingEnabled: false }));
  for (const key of Object.keys(on)) {
    const seen = [...on[key]];
    for (const item of off[key]) {
      const i = seen.indexOf(item);
      if (i >= 0) seen.splice(i, 1);
      else on[key].push(item);
    }
  }
  return on;
}

/** The text of every inline script that runs (see `inspectHtml`). The one reader of the check, jest and the e2e spec. */
function inlineScriptTexts(html) {
  return inspectHtml(html).scripts;
}

module.exports = { headerRuleMatches, effectiveHeaders, inlineScriptTexts, inspectHtml };
