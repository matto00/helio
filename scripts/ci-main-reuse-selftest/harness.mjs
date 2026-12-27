// Minimal case runner for the ci-main-reuse selftest: every case is named, counted and reported.
const cases = [];

export function test(name, fn) {
  cases.push({ name, fn });
}

export async function run(label) {
  let failed = 0;
  for (const { name, fn } of cases) {
    try {
      await fn();
      console.log(`ok   ${name}`);
    } catch (e) {
      failed += 1;
      console.log(`FAIL ${name}: ${String(e?.message ?? e).split("\n")[0]}`);
    }
  }
  console.log(`${label}: ${cases.length - failed} passed, ${failed} failed, ${cases.length} total`);
  return failed;
}
