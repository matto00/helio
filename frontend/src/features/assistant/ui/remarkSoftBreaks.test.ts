// HEL-2040 D7 -- the soft-break plugin as a pure mdast transform (react-markdown itself is mocked in jest; the rendered
// rows are asserted in e2e), like remarkCitationChips.test.ts.
import { remarkSoftBreaks } from "./remarkSoftBreaks";

type N = { type: string; value?: string; children?: N[] };

function run(children: N[]): N[] {
  const root = { type: "root", children } as unknown as Parameters<
    ReturnType<typeof remarkSoftBreaks>
  >[0];
  remarkSoftBreaks()(root);
  return (root as unknown as N).children ?? [];
}
const p = (...kids: N[]): N => ({ type: "paragraph", children: kids });
const text = (value: string): N => ({ type: "text", value });

describe("remarkSoftBreaks", () => {
  it("splits a newline inside a text node into text, break, text", () => {
    const [para] = run([p(text("a\nb"))]);
    expect(para.children).toEqual([text("a"), { type: "break" }, text("b")]);
  });

  it("treats CRLF and a lone CR as one break each", () => {
    const [para] = run([p(text("a\r\nb\rc"))]);
    expect(para.children).toEqual([
      text("a"),
      { type: "break" },
      text("b"),
      { type: "break" },
      text("c"),
    ]);
  });

  it("reaches text nested in a list item and in emphasis", () => {
    const [list] = run([
      {
        type: "list",
        children: [
          { type: "listItem", children: [p({ type: "emphasis", children: [text("x\ny")] })] },
        ],
      },
    ]);
    const emphasis = list.children?.[0].children?.[0].children?.[0];
    expect(emphasis?.children).toEqual([text("x"), { type: "break" }, text("y")]);
  });

  it("leaves inline code and code blocks untouched", () => {
    const inline: N = { type: "inlineCode", value: "a\nb" };
    const block: N = { type: "code", value: "l1\nl2" };
    const out = run([p(inline), block]);
    expect(out[0].children).toEqual([inline]);
    expect(out[1]).toEqual({ type: "code", value: "l1\nl2" });
  });

  it("leaves a text node without a newline as it is", () => {
    const [para] = run([p(text("plain"))]);
    expect(para.children).toEqual([text("plain")]);
  });
});
