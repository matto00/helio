#!/usr/bin/env node
// Self-test of scripts/check-test-rules.mjs: each case builds a throwaway git repository (HEL-2305).
import "./check-test-rules-selftest/trees.cases.mjs";
import "./check-test-rules-selftest/settings.cases.mjs";
import "./check-test-rules-selftest/labels-names.cases.mjs";
import "./check-test-rules-selftest/loops.cases.mjs";
import "./check-test-rules-selftest/removals.cases.mjs";
import "./check-test-rules-selftest/note.cases.mjs";
import "./check-test-rules-selftest/edited.cases.mjs";
import "./check-test-rules-selftest/gaps.cases.mjs";
import "./check-test-rules-selftest/readers.cases.mjs";
