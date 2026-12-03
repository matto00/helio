import { test } from "@playwright/test";
import { glassNavTabsTests } from "./tabs";
import { glassNavIconTests } from "./icon";
import { glassNavMenuTests } from "./menus";

// The per-theme block of the original spec, registered once per part (C18).
export function describeGlassNav(theme: "light" | "dark") {
  test.describe(`HEL-1583 glass nav, ${theme} theme`, () => {
    glassNavTabsTests(theme);
    glassNavIconTests(theme);
    glassNavMenuTests(theme);
  });
}
