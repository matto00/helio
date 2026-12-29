import { test } from "@playwright/test";
import { glassNavTabsTests } from "./tabs";
import { glassNavContrastTests, glassNavIconTests } from "./icon";
import { glassNavMenuTests } from "./menus";
import { cells, NIGHTLY } from "../nightly";

// The per-theme block of the original spec, registered once per part (C18). Layout and behaviour read no colour and run
// in light on pull requests and in dark nightly; the contrast tests read rendered pixels and run in both themes on pull
// requests, so the nightly run leaves them out.
export function describeGlassNav(theme: "light" | "dark") {
  const tag = NIGHTLY && theme === "dark" ? ["@nightly"] : [];
  test.describe(`HEL-1583 glass nav, ${theme} theme`, { tag }, () => {
    if (cells<string>(["light"], ["dark"]).includes(theme)) {
      glassNavTabsTests(theme);
      glassNavIconTests(theme);
      glassNavMenuTests(theme);
    }
    if (!NIGHTLY) glassNavContrastTests(theme);
  });
}
