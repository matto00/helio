// HEL-2040 D7 -- a soft line break inside a paragraph or list item renders as a line break (chat readability, matching
// the pre-wrap text the bubble showed before markdown). Pure mdast transform with no unist-util-visit import: that package
// is ESM-only and jest would not load it. `inlineCode` and `code` carry their text in `value`, never in a `text` node,
// so they are left alone.

interface MdNode {
  type: string;
  value?: string;
  children?: MdNode[];
}

const NEWLINE = /\r\n|\r|\n/;

function splitText(node: MdNode): MdNode[] {
  const parts = (node.value ?? "").split(NEWLINE);
  const out: MdNode[] = [];
  parts.forEach((part, i) => {
    if (i > 0) out.push({ type: "break" });
    if (part !== "") out.push({ type: "text", value: part });
  });
  return out;
}

function walk(node: MdNode): void {
  if (!node.children) return;
  const next: MdNode[] = [];
  for (const child of node.children) {
    if (child.type === "text" && NEWLINE.test(child.value ?? "")) {
      next.push(...splitText(child));
    } else {
      walk(child);
      next.push(child);
    }
  }
  node.children = next;
}

/** The remark plugin: `remarkPlugins={[remarkSoftBreaks]}`. */
export function remarkSoftBreaks() {
  return (tree: MdNode): void => walk(tree);
}
