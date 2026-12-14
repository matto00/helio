import { lazy, Suspense } from "react";

import { EMPTY_NAME_INDEX, type NameIndex } from "../../../shared/resourceNames";
import { nameKnownIdsInText } from "./remarkNameKnownIds";

// react-markdown is ESM-only and heavy: loaded on demand (HEL-512), like the markdown panel and the insight view.
const View = lazy(() =>
  import("./AssistantMarkdownView").then((m) => ({ default: m.AssistantMarkdownView })),
);

/** HEL-2040 -- an assistant reply as markdown; the raw text shows (same font, pre-wrap) until the view has loaded.
 *  HEL-2041: known ids are named in both (the fallback is plain text, so a string replace is safe there). */
export function AssistantMarkdown({
  text,
  index = EMPTY_NAME_INDEX,
}: {
  text: string;
  index?: NameIndex;
}) {
  return (
    <Suspense
      fallback={<div className="message-turn__plain">{nameKnownIdsInText(text, index)}</div>}
    >
      <View text={text} index={index} />
    </Suspense>
  );
}
