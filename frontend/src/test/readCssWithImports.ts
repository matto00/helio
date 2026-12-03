import { readFileSync } from "fs";
import { dirname, join } from "path";

/** The text of a stylesheet with every `@import "./part.css";` line replaced by that part's own text, in import
 *  order: what a text-reading guard must scan for a stylesheet that is an import-only entry over ordered parts
 *  (`PanelContent.css`, `grid/PanelGrid.css`). Reading the entry alone would see no rule at all. */
export function readCssWithImports(entryPath: string): string {
  const entry = readFileSync(entryPath, "utf8");
  return entry.replace(/^@import\s+"([^"]+)";[ \t]*\r?\n?/gm, (_match, rel: string) =>
    readCssWithImports(join(dirname(entryPath), rel)),
  );
}
