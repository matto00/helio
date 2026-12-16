import { useEffect } from "react";

/** Sets `<meta name="referrer" content="no-referrer">` while the page is mounted; restores the previous value after. */
export function useNoReferrer(): void {
  useEffect(() => {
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
