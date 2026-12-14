import { lazy, Suspense } from "react";

// react-markdown is ESM-only and heavy: loaded on demand (HEL-512), like the markdown panel and the insight view.
const View = lazy(() =>
  import("./AssistantMarkdownView").then((m) => ({ default: m.AssistantMarkdownView })),
);

/** HEL-2040 -- an assistant reply as markdown; the raw text shows (same font, pre-wrap) until the view has loaded. */
export function AssistantMarkdown({ text }: { text: string }) {
  return (
    <Suspense fallback={<div className="message-turn__plain">{text}</div>}>
      <View text={text} />
    </Suspense>
  );
}
