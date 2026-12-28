import { test } from "@playwright/test";
import { glassNavTabsTests } from "./tabs";
import { glassNavContrastTests, glassNavIconTests } from "./icon";
import { glassNavMenuTests } from "./menus";

// The per-theme block of the original spec, registered once per part (C18). Layout and behaviour read no colour and run
// in light only; the contrast tests read rendered pixels and run in both themes.
export function describeGlassNav(theme: "light" | "dark") {
  test.describe(`HEL-1583 glass nav, ${theme} theme`, () => {
    if (theme === "light") {
      glassNavTabsTests(theme);
      glassNavIconTests(theme);
      glassNavMenuTests(theme);
    }
    glassNavContrastTests(theme);
  });
}
