// HEL-2041 D5 -- names the ids a reply mentions. The model is told to refer to objects by name, but a prompt cannot be
// enforced, so the client also replaces every KNOWN id (one the conversation or the loaded workspace has seen) by its
// name. It works on the markdown tree, never on raw text: only `text` and `inlineCode` values change, so a fenced code
// block, a link / definition / image URL and the persisted text are untouched, and an inserted name is a plain text value
// that can never inject markdown. Pure mdast transform with no unist-util-visit import (ESM-only, jest would not load it),
// like remarkSoftBreaks.
import { resourceBareName, type NameIndex } from "../../../shared/resourceNames";

interface MdNode {
  type: string;
  value?: string;
  url?: string;
  children?: MdNode[];
}

const TOKEN = /(?<![A-Za-z0-9_-])[A-Za-z0-9_-]{4,}(?![A-Za-z0-9_-])/g;

/** Replaces every token-bounded known id in a plain string by its label; unknown ids stay as they are. */
export function nameKnownIdsInText(text: string, index: NameIndex): string {
  return text.replace(TOKEN, (token) => {
    const known = index.get(token);
    // The bare name: the model's own prose ("the dashboard <id>") already carries an article and a noun.
    return known === undefined ? token : resourceBareName({ kind: known.kind, id: token }, index);
  });
}

function walk(node: MdNode, index: NameIndex): void {
  if (!node.children) return;
  // A GFM autolink's text IS its url: renaming it would show a different address than the link goes to.
  if (node.type === "link" && node.children.length === 1 && node.children[0].value === node.url)
    return;
  node.children = node.children.map((child) => {
    if (child.type === "text") {
      return { ...child, value: nameKnownIdsInText(child.value ?? "", index) };
    }
    if (child.type === "inlineCode") {
      const value = child.value ?? "";
      const named = index.get(value) === undefined ? value : nameKnownIdsInText(value, index);
      return named === value ? child : { type: "text", value: named };
    }
    walk(child, index);
    return child;
  });
}

/** The remark plugin: `remarkPlugins={[[remarkNameKnownIds, index]]}`. */
export function remarkNameKnownIds(index: NameIndex) {
  return (tree: MdNode): void => walk(tree, index);
}
