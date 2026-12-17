import { useLayoutEffect } from "react";

/**
 * Sets `<meta name="referrer" content="no-referrer">` while a token page is mounted and restores the previous value after.
 * `app.html` carries `strict-origin` (HEL-1010), and a meta replaces the header's policy once parsed, so the header alone does
 * not give `no-referrer`. A layout effect, so it precedes every request effect of the page and its children (HEL-1859 D4).
 */
export function useNoReferrer(): void {
  useLayoutEffect(() => {
    let meta = document.head.querySelector<HTMLMetaElement>('meta[name="referrer"]');
    const created = meta === null;
    const previous = meta?.content ?? null;
    if (meta === null) {
      meta = document.createElement("meta");
      meta.name = "referrer";
      document.head.append(meta);
    }
    meta.content = "no-referrer";
    return () => {
      if (created) meta.remove();
      else if (previous !== null) meta.content = previous;
    };
  }, []);
}
