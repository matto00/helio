// Rule 1: a new browser test carries a label that says why it needs a browser (design D5).

export function checkLabels({ added }, labels) {
  return added
    .filter(
      ({ file, test }) => file.kind === "browser" && !test.tags.some((t) => labels.includes(t)),
    )
    .map(({ file, test }) => ({
      rule: "label",
      file: file.path,
      line: test.line,
      title: test.title,
      message:
        `${file.path}:${test.line} new browser test "${test.title}" has no label. Add why it needs a browser, ` +
        `e.g. { tag: "${labels[0]}" }, one of: ${labels.join(", ")}`,
    }));
}
