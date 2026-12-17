/** The server words a patch-set refusal as "edit 0: panel not found", counting edits from zero. The card shows the same
 *  text counting from one, the way the review rows number them ("edit 1"). Only how it is shown changes; the stored
 *  reason and the server message are untouched. */
export function readableReason(reason: string): string {
  return reason.replace(/\bedit (\d+):/g, (_all, n: string) => `edit ${Number(n) + 1}:`);
}
