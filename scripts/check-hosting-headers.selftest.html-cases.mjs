// HEL-1859: the HTML forms the header check's selftest feeds it, one markup fragment appended before `</body>` of a built
// page whose real scripts all have their hashes. Each form was compared with real Chromium under the real policy (the table
// is in the archived change's mutation-evidence.txt): `red` forms run in the browser (or are stricter on purpose, noted),
// `green` forms do not.
//
// EVIL stands for a script that would run; it is never hashed in the synthetic policy.
const EVIL = "window.__evil=1";

/** [name, fragment, mention]: the check must FAIL, and its message mention `mention`. */
export const RED_FORMS = [
  // The six forms skeptic-final-3 found green while Chromium ran them.
  ["a data-src attribute is not src", `<script data-src="/x.js">${EVIL}</script>`, "no hash"],
  ["a data-type attribute is not type", `<script data-type="json">${EVIL}</script>`, "no hash"],
  [
    "`src=` inside another attribute's value",
    `<script title="a src=b">${EVIL}</script>`,
    "no hash",
  ],
  [
    "a script after a comment that names `<script src>`",
    `<!-- replaces the old <script src="/x.js"> tag --><script>${EVIL}</script>`,
    "no hash",
  ],
  ["a handler after a slash", `<img/onerror="${EVIL}" src="data:,x">`, "event handler"],
  [
    "a handler after `>` in an attribute",
    `<img title="a>b" onerror="${EVIL}" src="data:,x">`,
    "event handler",
  ],
  // Forms of the executor's own list.
  ["upper-case <SCRIPT>", `<SCRIPT>${EVIL}</SCRIPT>`, "no hash"],
  ["an end tag with whitespace and attributes", `<script>${EVIL}</script\n foo="x">`, "no hash"],
  ["an end tag with a slash", `<script>${EVIL}</script/>`, "no hash"],
  ["a module script", `<script type="module">${EVIL}</script>`, "no hash"],
  ["a slash before the first attribute", `<script/async>${EVIL}</script>`, "no hash"],
  ["`>` inside an attribute value", `<script title="a>b">${EVIL}</script>`, "no hash"],
  ["a script inside an svg", `<svg><script>${EVIL}</script></svg>`, "no hash"],
  // An unknown type does not run in a browser; the check demands a hash anyway (stricter on purpose: only JSON data is skipped).
  ["an unknown script type", `<script type="text/plain">${EVIL}</script>`, "no hash"],
  ["a type that only contains json", `<script type="text/json-evil">${EVIL}</script>`, "no hash"],
  ["a script inside a template", `<template><script>${EVIL}</script></template>`, "no hash"],
  ["a script inside a noscript", `<noscript><script>${EVIL}</script></noscript>`, "no hash"],
  // Ambiguous: the browser does not run it, nobody meant it; the check fails.
  ["an unclosed script", `<script>${EVIL}`, "unclosed"],
  [
    "a script inside an iframe srcdoc",
    `<iframe srcdoc="<script>${EVIL}</script>"></iframe>`,
    "no hash",
  ],
  [
    "a handler inside an iframe srcdoc",
    `<iframe srcdoc="<img onerror='${EVIL}' src='data:,x'>"></iframe>`,
    "event handler",
  ],
  ["an upper-case handler", `<img ONERROR="${EVIL}" src="data:,x">`, "event handler"],
  ["a handler on an svg element", `<svg onload="${EVIL}"></svg>`, "event handler"],
  ["a handler in a template", `<template><img onerror="${EVIL}"></template>`, "event handler"],
  ["a javascript: URL", `<a href="javascript:${EVIL}">x</a>`, "javascript:"],
  ["a javascript: URL in upper case", `<a href="JavaScript:${EVIL}">x</a>`, "javascript:"],
  [
    "a javascript: URL written with entities",
    `<a href="&#106;avascript:${EVIL}">x</a>`,
    "javascript:",
  ],
  [
    "a javascript: URL with a tab and a newline",
    `<a href="java\tscr\nipt:${EVIL}">x</a>`,
    "javascript:",
  ],
  [
    "a javascript: URL after control characters",
    `<a href="\u0001 javascript:${EVIL}">x</a>`,
    "javascript:",
  ],
  [
    "a javascript: URL in a form action",
    `<form action="javascript:${EVIL}"></form>`,
    "javascript:",
  ],
  [
    "a javascript: URL in a button formaction",
    `<button formaction="javascript:${EVIL}">x</button>`,
    "javascript:",
  ],
  [
    "a javascript: URL in an svg link",
    `<svg><a href="javascript:${EVIL}"><text>x</text></a></svg>`,
    "javascript:",
  ],
  [
    "a javascript: URL in an svg xlink:href",
    `<svg xmlns:xlink="http://www.w3.org/1999/xlink"><a xlink:href="javascript:${EVIL}"><text>x</text></a></svg>`,
    "javascript:",
  ],
];

/** [name, fragment]: the check must PASS (nothing here runs under the policy, or it is external and governed by 'self'). */
export const GREEN_FORMS = [
  ["a JSON data block", `<script type="application/json">{"a":1}</script>`],
  ["a JSON-LD data block", `<script type="application/ld+json">{"@context":"x"}</script>`],
  ["an external script", `<script src="/assets/other.js"></script>`],
  ["an external module script", `<script type="module" src="/assets/other.js"></script>`],
  // The first of two duplicate attributes wins in the HTML parser and in browsers.
  [
    "a duplicate type attribute, the first is JSON",
    `<script type="application/json" type="text/javascript">{}</script>`,
  ],
  ["an empty inline script", `<script></script>`],
  [
    "a comment naming a script and a handler",
    `<!-- <script>${EVIL}</script> <img onerror="${EVIL}"> -->`,
  ],
  ["markup inside a textarea", `<textarea><script>${EVIL}</script></textarea>`],
  [
    "a harmless link",
    `<a href="/terms">terms</a><a href="https://example.com/?q=javascript:x">x</a>`,
  ],
  [
    "an attribute that merely starts with on-less text",
    `<div data-onerror="${EVIL}" title="onerror=${EVIL}"></div>`,
  ],
];
