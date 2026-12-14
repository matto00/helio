// HEL-2041 D5 -- naming known ids in a reply is done in the markdown tree: text and inlineCode only, never code blocks or
// URLs. Pure mdast transform (react-markdown is mocked in jest), like remarkSoftBreaks.test.ts.
import { createNameIndex } from "../../../shared/resourceNames";
import { nameKnownIdsInText, remarkNameKnownIds } from "./remarkNameKnownIds";

type N = { type: string; value?: string; url?: string; children?: N[] };

const ID = "3f2b8c1e-9d4a-4e7b-8a21-5c6d7e8f9a0b";
const index = createNameIndex([
  { id: ID, kind: "dashboard", name: "Sales overview" },
  { id: "dt_a1b2c3", kind: "output" },
]);

function run(children: N[], idx = index): N[] {
  const root = { type: "root", children } as unknown as Parameters<
    ReturnType<typeof remarkNameKnownIds>
  >[0];
  remarkNameKnownIds(idx)(root);
  return (root as unknown as N).children ?? [];
}
const p = (...kids: N[]): N => ({ type: "paragraph", children: kids });
const text = (value: string): N => ({ type: "text", value });

describe("remarkNameKnownIds", () => {
  it("replaces a known id in prose by its name", () => {
    const [para] = run([p(text(`I changed ${ID} for you`))]);
    expect(para.children).toEqual([text("I changed Sales overview for you")]);
  });

  it("inserts the bare name, so the model's own article and noun are not doubled", () => {
    const [para] = run([p(text(`The ${ID} board and the dashboard ${ID} feed dt_a1b2c3.`))]);
    expect(para.children).toEqual([
      text("The Sales overview board and the dashboard Sales overview feed an Output."),
    ]);
  });

  it("falls back to the type phrase for a known id without a name", () => {
    const [para] = run([p(text("see dt_a1b2c3."))]);
    expect(para.children).toEqual([text("see an Output.")]);
  });

  it("turns an inline code that is wholly a known id into plain text", () => {
    const [para] = run([p({ type: "inlineCode", value: ID })]);
    expect(para.children).toEqual([text("Sales overview")]);
  });

  it("keeps inline code that merely contains other text", () => {
    const code: N = { type: "inlineCode", value: "select 1" };
    expect(run([p(code)])[0].children).toEqual([code]);
  });

  it("leaves a fenced code block untouched", () => {
    const block: N = { type: "code", value: `id = ${ID}` };
    expect(run([block])[0]).toEqual(block);
  });

  it("keeps a link href while naming its visible text", () => {
    const link: N = { type: "link", url: `/dashboards/${ID}`, children: [text(`open ${ID}`)] };
    const [para] = run([p(link)]);
    const out = para.children?.[0];
    expect(out?.url).toBe(`/dashboards/${ID}`);
    expect(out?.children).toEqual([text("open Sales overview")]);
  });

  it("keeps definition and image urls", () => {
    const def: N = { type: "definition", url: `/x/${ID}` };
    const img: N = { type: "image", url: `/i/${ID}` };
    const out = run([def, p(img)]);
    expect(out[0].url).toBe(`/x/${ID}`);
    expect(out[1].children?.[0].url).toBe(`/i/${ID}`);
  });

  it("skips the text of an autolink whose text equals its url", () => {
    const url = `https://x.example/${ID}`;
    const link: N = { type: "link", url, children: [text(url)] };
    expect(run([p(link)])[0].children?.[0].children).toEqual([text(url)]);
  });

  it("leaves an unknown id as it is", () => {
    const [para] = run([p(text("3a1b2c3d-0000-4000-8000-000000000000 stays"))]);
    expect(para.children).toEqual([text("3a1b2c3d-0000-4000-8000-000000000000 stays")]);
  });

  it("does not replace an id that is only part of a longer token", () => {
    const [para] = run([p(text(`x${ID}y`))]);
    expect(para.children).toEqual([text(`x${ID}y`)]);
  });

  it("inserts names as text values, so a name cannot inject markdown", () => {
    const evil = createNameIndex([{ id: ID, kind: "dashboard", name: "**bold** [x](y)" }]);
    const [para] = run([p(text(ID))], evil);
    expect(para.children).toEqual([text("**bold** [x](y)")]);
  });
});

describe("nameKnownIdsInText", () => {
  it("names known ids in a plain string (the Suspense fallback)", () => {
    expect(nameKnownIdsInText(`Edited ${ID}.`, index)).toBe("Edited Sales overview.");
    expect(nameKnownIdsInText("nothing here", index)).toBe("nothing here");
  });
});
