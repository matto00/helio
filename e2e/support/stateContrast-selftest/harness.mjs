// Shared counters and helpers for the stateContrast selftest case groups.

export const counts = { passed: 0, failed: 0 };

export function record(name, ok, detail) {
  if (ok) {
    counts.passed++;
    console.log(`  ok - ${name}`);
  } else {
    counts.failed++;
    console.error(`  FAIL - ${name}${detail ? `: ${detail}` : ""}`);
  }
}

export function assertClose(actual, expected, epsilon, name) {
  const ok = Math.abs(actual - expected) <= epsilon;
  record(name, ok, `expected ~${expected}, got ${actual}`);
}
