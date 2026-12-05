#!/usr/bin/env python3
"""HEL-1936: tests for gen-test-suite-weights.py's --setup flag. Run: python3 -I backend/project/test_gen_test_suite_weights.py
Fixture JUnit dirs are built in a temp dir; the generator is run as a subprocess exactly like the documented command."""
import os
import subprocess
import sys
import tempfile
import unittest

GEN = os.path.join(os.path.dirname(os.path.abspath(__file__)), "gen-test-suite-weights.py")


def junit(d, suite, seconds):
    os.makedirs(d, exist_ok=True)
    with open(os.path.join(d, f"TEST-{suite}.xml"), "w") as f:
        f.write(f'<testsuite name="{suite}" time="{seconds}" tests="1"></testsuite>\n')


def rows(out):
    return {l.split("\t")[0]: l.split("\t")[1] for l in out.splitlines() if "\t" in l and not l.startswith("#")}


class GenSetup(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.r1 = os.path.join(self.tmp.name, "r1")
        self.r2 = os.path.join(self.tmp.name, "r2")
        for d in (self.r1, self.r2):
            junit(d, "com.x.AlphaSpec", 2.0 if d == self.r1 else 4.0)  # mean 3.0
            junit(d, "com.x.BetaSpec", 0.5)
            junit(d, "com.x.GammaSpec", 1.0)
        self.setup = os.path.join(self.tmp.name, "setup.tsv")
        with open(self.setup, "w") as f:
            f.write("# header\ncom.x.AlphaSpec\t2.8\ncom.x.BetaSpec\t0.4\ncom.x.GoneSpec\t9.9\n")

    def gen(self, *extra):
        r = subprocess.run(
            [sys.executable, "-I", GEN, f"a={self.r1}", f"b={self.r2}", *extra], capture_output=True, text=True
        )
        self.assertEqual(r.returncode, 0, r.stderr)
        return r.stdout

    def test_no_flag_keeps_flat_one_second(self):
        w = rows(self.gen())
        self.assertEqual(w, {"com.x.AlphaSpec": "4.000", "com.x.BetaSpec": "1.500", "com.x.GammaSpec": "2.000"})

    def test_flag_applies_max_of_one_and_setup(self):
        out = self.gen("--setup", self.setup)
        w = rows(out)
        self.assertEqual(w["com.x.AlphaSpec"], "5.800")  # 3.0 + 2.8
        self.assertEqual(w["com.x.BetaSpec"], "1.500")  # 0.5 + max(1.0, 0.4)
        self.assertEqual(w["com.x.GammaSpec"], "2.000")  # no setup row: 1.0

    def test_unknown_setup_suite_is_ignored(self):
        w = rows(self.gen("--setup", self.setup))
        self.assertNotIn("com.x.GoneSpec", w)

    def test_header_states_setup_file_and_rule(self):
        header = self.gen("--setup", self.setup).splitlines()[0]
        self.assertIn("setup.tsv", header)
        self.assertIn("max(1.0, setup)", header)

    def test_applied_count_reported_on_stderr(self):
        r = subprocess.run(
            [sys.executable, "-I", GEN, f"a={self.r1}", "--setup", self.setup], capture_output=True, text=True
        )
        self.assertIn("setup rows applied: 2 of 3", r.stderr)


if __name__ == "__main__":
    unittest.main()
