import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";

import "./AssistantMarkdown.css";
import { resolveMarkdownUrl } from "../../panels/ui/markdownUrls";
import { assistantMarkdownComponents } from "./assistantMarkdownComponents";
import { remarkSoftBreaks } from "./remarkSoftBreaks";

const REMARK_PLUGINS = [remarkGfm, remarkSoftBreaks];

/** HEL-2040 -- an assistant reply as sanitised GFM. No rehype-raw: a raw HTML node is shown as literal text (D5, probed in
 *  e2e). Loaded lazily by `AssistantMarkdown`, so react-markdown stays out of the entry chunk (HEL-512). */
export function AssistantMarkdownView({ text }: { text: string }) {
  return (
    <div className="message-turn__markdown">
      <ReactMarkdown
        remarkPlugins={REMARK_PLUGINS}
        urlTransform={resolveMarkdownUrl}
        components={assistantMarkdownComponents}
      >
        {text}
      </ReactMarkdown>
    </div>
  );
}
