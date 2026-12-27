// Removes one rule at a time (by injection, no source edit) and runs every rule case: exactly that rule's cases must fail.
import { answer } from "./decide-cases.mjs";
import { RULE_CASES } from "./rule-cases.mjs";

export async function mutate(rules) {
  let bad = 0;
  for (const { id } of rules) {
    const without = rules.filter((r) => r.id !== id);
    const failed = [];
    for (const [caseId, title, change, reason] of RULE_CASES) {
      const r = await answer(change, without);
      if (r.reuse || r.rule !== caseId || !reason.test(r.reason)) {
        failed.push({ caseId, title, got: r.reuse ? "reuse" : r.reason });
      }
    }
    const own = RULE_CASES.filter((c) => c[0] === id).length;
    const exact = failed.length === own && own > 0 && failed.every((f) => f.caseId === id);
    if (!exact) bad += 1;
    console.log(`without ${id}: ${failed.length} of ${own} own case(s) fail${exact ? "" : " !!"}`);
    for (const f of failed) console.log(`  FAIL ${f.caseId}: ${f.title} (got ${f.got})`);
  }
  console.log(`mutation: ${rules.length - bad} of ${rules.length} rules are proven by their cases`);
  return bad ? 1 : 0;
}
