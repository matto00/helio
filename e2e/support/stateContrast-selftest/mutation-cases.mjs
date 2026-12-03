import { parseColor, contrastRatio, classifyState } from "../stateContrast.mjs";
import { record, assertClose } from "./harness.mjs";

// --- 3.2: mutation case A, the light defect: #ffffff on #ffffff ---
{
  const backdrop = parseColor("rgb(255, 255, 255)");
  const stateColor = parseColor("rgb(255, 255, 255)");
  const ratio = contrastRatio(backdrop, stateColor);
  assertClose(ratio, 1.0, 0.001, "3.2 light defect (#ffffff on #ffffff) ratio == 1.000");
  const { verdict } = classifyState({
    backgroundChanged: true,
    otherChannelChanged: false,
    backdrop,
    stateColor,
  });
  record("3.2 light defect classifies FAIL", verdict === "fail", `got ${verdict}`);
}

// --- 3.3: mutation case B, the dark defect: #232019 on #262320 (1.040) ---
// THE SINGLE MOST IMPORTANT CASE IN THE FILE: proves the guard tests
// CONTRAST, not inequality -- a guard written as `!==` would pass this pair
// (the two colours are not identical) but this must still go red.
{
  const backdrop = parseColor("rgb(38, 35, 32)"); // #262320
  const stateColor = parseColor("rgb(35, 32, 25)"); // #232019
  const ratio = contrastRatio(backdrop, stateColor);
  assertClose(ratio, 1.04, 0.01, "3.3 dark defect (#232019 on #262320) ratio ~= 1.040");
  record(
    "3.3 dark defect is NOT identical (proves !== would wrongly pass)",
    backdrop.r !== stateColor.r || backdrop.g !== stateColor.g || backdrop.b !== stateColor.b,
  );
  const { verdict } = classifyState({
    backgroundChanged: true,
    otherChannelChanged: false,
    backdrop,
    stateColor,
  });
  record(
    "3.3 dark defect classifies FAIL despite being non-identical",
    verdict === "fail",
    `got ${verdict}, ratio ${ratio}`,
  );
}

// --- 3.4: must-pass case: soft on strong (1.179 / 1.167) goes green ---
{
  // light: soft #efece6 on strong #ffffff
  const lightBackdrop = parseColor("rgb(255, 255, 255)");
  const lightState = parseColor("rgb(239, 236, 230)");
  const lightRatio = contrastRatio(lightBackdrop, lightState);
  assertClose(lightRatio, 1.179, 0.01, "3.4 light soft-on-strong ratio ~= 1.179");
  const lightVerdict = classifyState({
    backgroundChanged: true,
    otherChannelChanged: false,
    backdrop: lightBackdrop,
    stateColor: lightState,
  });
  record("3.4 light soft-on-strong classifies PASS", lightVerdict.verdict === "pass");

  // dark: soft #161514 on strong #262320
  const darkBackdrop = parseColor("rgb(38, 35, 32)");
  const darkState = parseColor("rgb(22, 21, 20)");
  const darkRatio = contrastRatio(darkBackdrop, darkState);
  assertClose(darkRatio, 1.167, 0.01, "3.4 dark soft-on-strong ratio ~= 1.167");
  const darkVerdict = classifyState({
    backgroundChanged: true,
    otherChannelChanged: false,
    backdrop: darkBackdrop,
    stateColor: darkState,
  });
  record("3.4 dark soft-on-strong classifies PASS", darkVerdict.verdict === "pass");
  record(
    "3.4 threshold not merely 'fails everything' (both themes pass here)",
    lightVerdict.verdict === "pass" && darkVerdict.verdict === "pass",
  );
}

// --- 3.5: per-theme case: a pair clearing threshold in one theme, failing
// in the other, goes red and NAMES the failing theme ---
{
  const cases = {
    light: {
      backdrop: parseColor("rgb(255, 255, 255)"),
      stateColor: parseColor("rgb(200, 200, 200)"),
    },
    // dark: contrived pair that fails (ratio ~1.02)
    dark: { backdrop: parseColor("rgb(38, 35, 32)"), stateColor: parseColor("rgb(40, 37, 34)") },
  };
  const results = {};
  for (const [theme, { backdrop, stateColor }] of Object.entries(cases)) {
    results[theme] = classifyState({
      backgroundChanged: true,
      otherChannelChanged: false,
      backdrop,
      stateColor,
    });
  }
  record(
    "3.5 light theme passes",
    results.light.verdict === "pass",
    `got ${results.light.verdict}`,
  );
  record(
    "3.5 dark theme fails and is distinguishable by name from light",
    results.dark.verdict === "fail",
    `got ${results.dark.verdict}, ratio ${results.dark.ratio}`,
  );
}

// --- 3.6: absence case ---
{
  // nothing changed at all -> FAIL
  const nothing = classifyState({
    backgroundChanged: false,
    otherChannelChanged: false,
    backdrop: parseColor("rgb(38, 35, 32)"),
    stateColor: parseColor("rgb(38, 35, 32)"),
  });
  record(
    "3.6 nothing-changed element classifies FAIL",
    nothing.verdict === "fail",
    `got ${nothing.verdict}`,
  );

  // only box-shadow changed -> ADVISORY, not FAIL
  const shadowOnly = classifyState({
    backgroundChanged: false,
    otherChannelChanged: true,
    backdrop: parseColor("rgb(38, 35, 32)"),
    stateColor: parseColor("rgb(38, 35, 32)"),
  });
  record(
    "3.6 shadow-only element classifies ADVISORY, not FAIL",
    shadowOnly.verdict === "advisory",
    `got ${shadowOnly.verdict}`,
  );
}
