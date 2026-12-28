// Rule 4: name browser files by feature, not by ticket (design D6).

const TICKET = /hel-?\d+/i;

export function checkNames(changes) {
  return changes
    .filter((c) => c.headPath?.startsWith("e2e/") && c.headPath !== c.basePath)
    .filter((c) => c.headPath.split("/").some((part) => TICKET.test(part)))
    .map(({ headPath }) => ({
      rule: "name",
      file: headPath,
      message: `${headPath}: a new browser file named after a ticket. Name it by the feature it tests`,
    }));
}
