import type { Plugin } from "vite";

/** Where each HTML entry (index, app, privacy, terms) asks for the script; it sits right after the `media="print"` font link. */
export const FONT_PROMOTE_PLACEHOLDER = "<!-- @font-promote -->";

/**
 * HEL-1859: promotes the non-blocking font stylesheet (`media="print"`) to `all` once it has loaded, so an unreachable font
 * host never stalls first paint. It stays an INLINE script (no extra request, no flash of the wrong font), and its text is
 * the one thing the Report-Only policy's script hash covers, so every page must carry exactly these bytes: the text below
 * (indentation included) is hashed as is, and `scripts/check-hosting-headers.mjs` recomputes the hash from the built pages.
 */
export const FONT_PROMOTE_SCRIPT = `
      (function () {
        var l = document.querySelector('link[rel="stylesheet"][media="print"]');
        if (!l) return;
        function promote() {
          l.media = "all";
        }
        if (l.sheet) promote();
        else l.addEventListener("load", promote, { once: true });
      })();
    `;

/** Replaces the placeholder with the inline script. A missing, misspelt or repeated placeholder is an error, never a silent drop. */
export function insertFontPromote(html: string, page: string): string {
  const parts = html.split(FONT_PROMOTE_PLACEHOLDER);
  if (parts.length !== 2)
    throw new Error(
      `${page}: expected exactly one ${FONT_PROMOTE_PLACEHOLDER} placeholder, found ${parts.length - 1}`,
    );
  return `${parts[0]}<script>${FONT_PROMOTE_SCRIPT}</script>${parts[1]}`;
}

/** Inserts the font script into every HTML entry, in `vite build` and in the dev server (preview serves the built pages). */
export function fontPromotePlugin(): Plugin {
  return {
    name: "helio-font-promote",
    transformIndexHtml: {
      order: "pre",
      handler: (html, ctx) => insertFontPromote(html, ctx.path),
    },
  };
}
