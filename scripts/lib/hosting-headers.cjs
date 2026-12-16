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

// The elements the four static pages (index, app, privacy, terms .html, as BUILT) are made of, by namespace, sorted. FIXED and
// committed: derived once from the built pages (28 HTML + 3 SVG), never computed at check time, so a new element in a page is a
// visible decision in a diff, not something the check learns. An element that only shares an HTML name with an SVG or MathML
// one is NOT listed (decided by name AND namespace). Add one only if it cannot run script, or review how the check covers it.
//
// The boundary (design.md D6a): this check protects against MISTAKES in Helio's own four static pages. It is not a sanitizer
// for hostile HTML. It covers: listed elements only, on* handlers, javascript: URLs, inline script hashes, script origins.
// `<base>` is not listed on purpose: it would change what every relative path (and so every script path) means.
// prettier-ignore
const ALLOWED_ELEMENTS = {
  html: [
    "a", "article", "body", "button", "code", "div", "footer", "h1", "h2", "h3", "head", "header", "html", "img", "li", "link",
    "main", "meta", "nav", "noscript", "ol", "p", "script", "section", "span", "strong", "title", "ul",
  ],
  svg: ["circle", "path", "svg"],
};
const ALLOWED = {
  html: new Set(ALLOWED_ELEMENTS.html),
  svg: new Set(ALLOWED_ELEMENTS.svg),
};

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
// `<link as=...>` values that load script (with rel=preload / prefetch); rel=modulepreload always does.
const SCRIPT_AS = new Set(["script", "worker", "sharedworker", "audioworklet", "paintworklet"]);

/** What a URL parser sees: leading/trailing C0 controls and spaces go, tab and newlines are removed anywhere. */
function normalisedUrl(value) {
  // eslint-disable-next-line no-control-regex
  return value.replace(/^[\u0000- ]+|[\u0000- ]+$/g, "").replace(/[\t\n\r]/g, "");
}

/**
 * A path on our own site: one leading "/" and then NOT "/" or "\\" (browsers read a backslash as a slash in these URLs, so
 * `\\evil.example` and `/\\evil.example` are protocol-relative too). `data:`, `blob:`, `//host`, every other absolute URL
 * (helioapp.dev included: the pages load their scripts from themselves) and a relative path are all refused.
 */
const isOwnPath = (value) => /^\/(?![/\\])/.test(normalisedUrl(value));

const textOf = (el) =>
  el.childNodes
    .filter((c) => c.nodeName === "#text")
    .map((c) => c.value)
    .join("");

const nsOf = (node) => {
  const ns = node.namespaceURI ?? "";
  return ns.endsWith("/xhtml") ? "html" : ns.endsWith("/svg") ? "svg" : ns.split("/").pop();
};
const displayName = (node) =>
  nsOf(node) === "html" ? `<${node.tagName}>` : `<${node.tagName}> (in ${nsOf(node)})`;

const shown = (value) => JSON.stringify(value.length > 40 ? `${value.slice(0, 40)}...` : value);

function walk(node, out, startOffsets) {
  if (node.tagName) {
    if (node.sourceCodeLocation) startOffsets.add(node.sourceCodeLocation.startOffset);
    const ns = nsOf(node);
    if (!(ALLOWED[ns]?.has(node.tagName) ?? false)) out.unlisted.push(displayName(node));
  }
  if (node.nodeName === "script") {
    const attrs = node.attrs;
    // External: an HTML script's `src`, an SVG script's `href` / `xlink:href`. Matched by the attribute NAME, never by a
    // substring of the markup (`data-src` and `title="a src=b"` are not `src`). Its origin must be our own site.
    const sources = attrs.filter((a) => a.name === (nsOf(node) === "svg" ? "href" : "src"));
    for (const a of sources)
      if (!isOwnPath(a.value)) out.foreignSources.push(`<script> ${shown(a.value)}`);
    const type = attrs.find((a) => a.name === "type");
    const isData = type !== undefined && JSON_TYPE.test(type.value.trim().toLowerCase());
    const text = textOf(node);
    if (sources.length === 0 && !isData && text.trim() !== "") {
      out.scripts.push(text);
      // A script with no end tag runs to the end of the file and the browser does not run it; the tree cannot say what
      // the author meant. Ambiguous, so the check fails rather than passes silently.
      if (!node.sourceCodeLocation?.endTag)
        out.ambiguous.push(
          "an unclosed <script> (it has no end tag; browsers do not run it, so it is certainly a mistake)",
        );
    }
  }
  if (node.nodeName === "link") {
    const rel = (node.attrs.find((a) => a.name === "rel")?.value ?? "").toLowerCase().split(/\s+/);
    const as = (node.attrs.find((a) => a.name === "as")?.value ?? "").trim().toLowerCase();
    const loadsScript =
      rel.includes("modulepreload") ||
      ((rel.includes("preload") || rel.includes("prefetch")) && SCRIPT_AS.has(as));
    const href = node.attrs.find((a) => a.name === "href");
    if (loadsScript && href && !isOwnPath(href.value))
      out.foreignSources.push(`<link> ${shown(href.value)}`);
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
    // A srcdoc is a whole document; no listed element has one, and no frame is listed. Refused wherever it appears.
    if (a.name === "srcdoc") out.ambiguous.push(`a srcdoc attribute on <${node.nodeName}>`);
  }
  // `<template>` content (not in childNodes) is counted too: an allowed element in it would still run once cloned in.
  for (const child of [...(node.childNodes ?? []), ...(node.content ? [node.content] : [])])
    walk(child, out, startOffsets);
}

/**
 * One parse, with a tracking subclass that records every START TAG TOKEN the tokenizer emitted. The tree builder silently
 * drops some start tags (inside `<select>`, a second `<body>`...) where browsers keep them, so a tag the source has and the
 * tree lacks is refused: each token's source offset must be the offset of an element in the tree. (`<select>` itself is not
 * listed either.) The tokenizer is driven by the tree builder, so script/style/textarea text and comments never count as tags.
 */
function inspect(html, scriptingEnabled) {
  const { Parser } = parse5();
  class Tracking extends Parser {
    starts = [];
    onStartTag(token) {
      this.starts.push([token.tagName, token.location?.startOffset]);
      super.onStartTag(token);
    }
  }
  const parser = new Tracking({ sourceCodeLocationInfo: true, scriptingEnabled });
  parser.tokenizer.write(html, true);
  const out = {
    scripts: [],
    handlers: [],
    javascriptUrls: [],
    unlisted: [],
    foreignSources: [],
    ambiguous: [],
  };
  const offsets = new Set();
  walk(parser.document, out, offsets);
  for (const [name, offset] of parser.starts)
    if (!offsets.has(offset))
      out.ambiguous.push(
        `a <${name}> start tag that the HTML parser dropped (browsers may keep it, e.g. inside <select>)`,
      );
  return out;
}

/**
 * Everything in `html` the script-src policy has to account for: `scripts` (the text of every inline script that runs: not
 * external, not a JSON data block, not empty; each needs its hash), `handlers` (`on*` attributes), `javascriptUrls`,
 * `unlisted` (elements not in ALLOWED_ELEMENTS), `foreignSources` (script / modulepreload sources that are not a path on
 * our own site) and `ambiguous` (forms whose behaviour the tree cannot settle). The page is parsed twice, with scripting
 * on (`<noscript>` content is text) and off (it is markup), and what only the second finds is added: whichever way a browser
 * is configured, an allowed element hiding in a `<noscript>` is still counted. Fail-safe by construction.
 */
function inspectHtml(html) {
  const on = inspect(html, true);
  const off = inspect(html, false);
  for (const key of Object.keys(on)) {
    const seen = [...on[key]];
    for (const item of off[key]) {
      const i = seen.indexOf(item);
      if (i >= 0) seen.splice(i, 1);
      else on[key].push(item);
    }
  }
  on.unlisted = [...new Set(on.unlisted)];
  return on;
}

/** The text of every inline script that runs (see `inspectHtml`). The one reader of the check, jest and the e2e spec. */
function inlineScriptTexts(html) {
  return inspectHtml(html).scripts;
}

module.exports = {
  headerRuleMatches,
  effectiveHeaders,
  inlineScriptTexts,
  inspectHtml,
  ALLOWED_ELEMENTS,
};
