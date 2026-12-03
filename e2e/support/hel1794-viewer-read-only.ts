export interface Found {
  tag: string;
  role: string;
  name: string;
}

/** The in-page scan body: every visible, enabled interactive element inside the main region and any open dialog/menu, with its
 *  accessible name. A plain function (no closure over this module) so `scan` runs it with `page.evaluate` and the self-test
 *  below runs the very same source in the same evaluate that plants its elements (`scanInPage.toString()`). */
export function scanInPage(): Found[] {
  const SELECTOR =
    "button, a[href], summary, input, select, textarea, [role=button], [role=menuitem], [role=combobox], [role=switch], [draggable=true], [contenteditable=true]";
  const roots = Array.from(
    document.querySelectorAll("main, dialog[open], [role=menu], [role=listbox]"),
  );
  const seen = new Set<Element>();
  const out: { tag: string; role: string; name: string }[] = [];
  const nameOf = (el: Element): string => {
    const aria = el.getAttribute("aria-label");
    if (aria) return aria.trim();
    const by = el.getAttribute("aria-labelledby");
    if (by) {
      const t = by
        .split(/\s+/)
        .map((id) => document.getElementById(id)?.textContent?.trim() ?? "")
        .join(" ")
        .trim();
      if (t) return t;
    }
    if (el.id) {
      const l = document.querySelector(`label[for="${CSS.escape(el.id)}"]`);
      if (l?.textContent?.trim()) return l.textContent.trim();
    }
    const wrap = el.closest("label");
    if (wrap?.textContent?.trim()) return wrap.textContent.trim();
    const txt = (el.textContent ?? "").trim();
    if (txt) return txt;
    return el.getAttribute("title") ?? el.getAttribute("placeholder") ?? "";
  };
  for (const root of roots) {
    for (const el of Array.from(root.querySelectorAll(SELECTOR))) {
      if (seen.has(el)) continue;
      seen.add(el);
      const style = getComputedStyle(el);
      if (el.getClientRects().length === 0 || style.visibility === "hidden") continue;
      if (el.closest("[hidden], [inert]")) continue;
      // HEL-1839: skip only what the browser itself reports disabled. A disabled fieldset disables its form controls but not a
      // link, a `<summary>`, a `[role=button]`, a draggable or a contenteditable, so none of those is skipped by ancestry.
      if (el.matches(":disabled")) continue;
      if (el.getAttribute("aria-disabled") === "true") continue;
      if (el.getAttribute("type") === "hidden") continue;
      out.push({
        tag: el.tagName.toLowerCase(),
        role: el.getAttribute("role") ?? "",
        name: nameOf(el),
      });
    }
  }
  return out;
}
