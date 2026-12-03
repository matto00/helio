// Shared helpers and counter for e2e-shard.selftest.mjs (moved verbatim from the entry; the case
// counter became one exported object because ES module bindings cannot be assigned from another
// module, and `here` still resolves to the scripts/ directory, one level up from this module).
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";

export const here = join(dirname(fileURLToPath(import.meta.url)), "..");
export const counts = { n: 0 };
export function test(name, fn) {
  fn();
  counts.n += 1;
  console.log(`ok - ${name}`);
}
export function throwsNaming(fn, ...names) {
  let err;
  try {
    fn();
  } catch (e) {
    err = e;
  }
  assert.ok(err, "expected a throw");
  for (const name of names)
    assert.ok(err.message.includes(name), `error must name ${name}: ${err.message}`);
}
