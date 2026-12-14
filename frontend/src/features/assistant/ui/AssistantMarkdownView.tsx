import { useMemo } from "react";
import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";

import "./AssistantMarkdown.css";
import { resolveMarkdownUrl } from "../../panels/ui/markdownUrls";
import { EMPTY_NAME_INDEX, type NameIndex } from "../../../shared/resourceNames";
import { assistantMarkdownComponents } from "./assistantMarkdownComponents";
import { remarkNameKnownIds } from "./remarkNameKnownIds";
import { remarkSoftBreaks } from "./remarkSoftBreaks";

/** HEL-2040 -- an assistant reply as sanitised GFM. No rehype-raw: a raw HTML node is shown as literal text (D5, probed in
 *  e2e). Loaded lazily by `AssistantMarkdown`, so react-markdown stays out of the entry chunk (HEL-512). HEL-2041: known
 *  ids in the reply are named in the tree. */
export function AssistantMarkdownView({
  text,
  index = EMPTY_NAME_INDEX,
}: {
  text: string;
  index?: NameIndex;
}) {
  // Memoised per index so react-markdown does not rebuild its processor on every render.
  const plugins = useMemo(
    () => [
      remarkGfm,
      remarkSoftBreaks,
      [remarkNameKnownIds, index] as [typeof remarkNameKnownIds, NameIndex],
    ],
    [index],
  );
  return (
    <div className="message-turn__markdown">
      <ReactMarkdown
        remarkPlugins={plugins}
        urlTransform={resolveMarkdownUrl}
        components={assistantMarkdownComponents}
      >
        {text}
      </ReactMarkdown>
    </div>
  );
}
