// Bodies of the `jest.mock` factories of `AskPanel*.test.tsx`, moved verbatim; each part keeps its own one-line
// `jest.mock(<path>, () => require(<this file>).xMock())` call.
export function httpClientMock() {
  return {
    httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
  };
}

export function provenanceTelemetryMock() {
  return { onProvenanceOpened: jest.fn() };
}

export function insightMarkdownMock() {
  return {
    InsightMarkdown: ({
      markdown,
      citations,
      renderCitation,
    }: {
      markdown: string;
      citations: string[];
      renderCitation: (id: string) => import("react").ReactNode;
    }) => (
      <p>
        {markdown.split(/(\[c\d+\])/).map((part, i) => {
          const id = /^\[(c\d+)\]$/.exec(part)?.[1];
          return id && citations.includes(id) ? <span key={i}>{renderCitation(id)}</span> : part;
        })}
      </p>
    ),
  };
}
