import { navDestinations } from "./navDestinations";
import {
  isDashboardViewPath,
  pickerIdForPathname,
  sectionForPathname,
  sectionLabel,
  sections,
} from "./sections";

// HEL-724 — the single source of truth every chrome surface (breadcrumb,
// document.title, phone title/sheet, sidebar nav rail, BottomNav) derives
// its route→label/icon/picker mapping from. These tests lock the registry's
// own contract; App.test.tsx/SidebarBody.test.tsx/navDestinations.test.ts/
// BottomNav.test.tsx lock that the consuming surfaces actually read it.
//
// HEL-909: Data Types (/registry) and Metrics (/metrics) are retired
// outright — nav collapses from 7 destinations to 5.
describe("sections registry", () => {
  const expected: Array<{
    path: string;
    label: string;
    pickerId: string;
    showInNav: boolean;
  }> = [
    { path: "/home", label: "Home", pickerId: "other", showInNav: false },
    { path: "/dashboards", label: "Dashboards", pickerId: "dashboards", showInNav: true },
    { path: "/dashboards/", label: "Dashboards", pickerId: "dashboards", showInNav: false },
    { path: "/sources", label: "Data Sources", pickerId: "sources", showInNav: true },
    { path: "/pipelines", label: "Data Pipelines", pickerId: "pipelines", showInNav: true },
    { path: "/connectors", label: "Connectors", pickerId: "other", showInNav: true },
    { path: "/chat", label: "Assistant", pickerId: "chat", showInNav: true },
    { path: "/alerts", label: "Alerts", pickerId: "other", showInNav: false },
    { path: "/settings", label: "Settings", pickerId: "other", showInNav: false },
    { path: "/admin/usage", label: "Usage", pickerId: "other", showInNav: false },
    // HEL-2043 D10: no `/proposals/review` entry here, it is DEV-only (sections.devOnly.test.ts).
    { path: "/patch-sets/review", label: "Review Changes", pickerId: "other", showInNav: false },
    {
      path: "/pipeline-proposals/review",
      label: "Review Pipeline Proposal",
      pickerId: "other",
      showInNav: false,
    },
    {
      path: "/combined-proposals/review",
      label: "Review Combined Proposal",
      pickerId: "other",
      showInNav: false,
    },
  ];

  it("lists every route with their expected {label, pickerId, showInNav}", () => {
    expect(
      sections.map((section) => ({
        path: section.path,
        label: section.label,
        pickerId: section.pickerId,
        showInNav: section.showInNav,
      })),
    ).toEqual(expected);
  });

  it.each(expected)(
    "resolves $path to {label: $label, pickerId: $pickerId}",
    ({ path, label, pickerId }) => {
      expect(sectionLabel(path)).toBe(label);
      expect(pickerIdForPathname(path)).toBe(pickerId);
      expect(sectionForPathname(path)?.label).toBe(label);
    },
  );

  it("resolves nested detail routes to their parent section's picker/label", () => {
    expect(pickerIdForPathname("/pipelines/pipe-1")).toBe("pipelines");
    expect(sectionLabel("/pipelines/pipe-1")).toBe("Data Pipelines");
  });

  it("nav-visible entries match the current 5 navDestinations, in order", () => {
    const navVisible = sections.filter((section) => section.showInNav);
    expect(navVisible.map((section) => section.path)).toEqual(navDestinations.map((d) => d.to));
    expect(navVisible.map((section) => section.label)).toEqual(navDestinations.map((d) => d.label));
    expect(navVisible).toHaveLength(5);
  });

  // The direct fix for the "review routes had no section" bug (PR #382) — these three used to all
  // silently fall through `breadcrumbLabel`'s default case to "Dashboards". HEL-739 reintroduced
  // the identical bug for its two new review routes (final-gate skeptic REFUTE, round 1); extended
  // here to guard all five "other"-picker routes, not just the original three.
  const OTHER_PICKER_PATHS = [
    "/settings",
    "/patch-sets/review",
    "/pipeline-proposals/review",
    "/combined-proposals/review",
  ];

  it("gives each 'other'-picker route a distinct, non-'Dashboards' label", () => {
    const otherLabels = OTHER_PICKER_PATHS.map((path) => sectionLabel(path));
    expect(otherLabels).toEqual([
      "Settings",
      "Review Changes",
      "Review Pipeline Proposal",
      "Review Combined Proposal",
    ]);
    expect(new Set(otherLabels).size).toBe(OTHER_PICKER_PATHS.length);
    for (const label of otherLabels) {
      expect(label).not.toBe("Dashboards");
    }
  });

  it("/home is the Home page with no list; /dashboards is the dashboards picker (both end: true)", () => {
    expect(pickerIdForPathname("/home")).toBe("other");
    expect(sectionLabel("/home")).toBe("Home");
    expect(pickerIdForPathname("/dashboards")).toBe("dashboards");
    for (const path of ["/sources", "/pipelines", "/chat", "/settings"]) {
      expect(pickerIdForPathname(path)).not.toBe("dashboards");
    }
  });

  // HEL-909: the retired routes must not resolve to a stale section — they
  // fall through to the "other"/"Dashboards" catch-all, just like any other
  // unregistered path (no stub, no redirect — decision 11).
  it("no longer resolves /registry or /metrics to a real section", () => {
    expect(sections.some((section) => section.path === "/registry")).toBe(false);
    expect(sections.some((section) => section.path === "/metrics")).toBe(false);
    expect(pickerIdForPathname("/registry")).toBe("other");
    expect(pickerIdForPathname("/metrics")).toBe("other");
  });
});

// HEL-1209 — the authenticated `/dashboards/:id` landing route renders a dashboard grid, so it
// gets the dashboards picker and the dashboard-view command-bar controls.
describe("/dashboards/:id landing route", () => {
  it("resolves to the dashboards picker and label", () => {
    expect(pickerIdForPathname("/dashboards/abc-123")).toBe("dashboards");
    expect(sectionLabel("/dashboards/abc-123")).toBe("Dashboards");
  });

  it("counts as a dashboard view, alongside '/dashboards' and nothing else (Home is not one)", () => {
    expect(isDashboardViewPath("/dashboards")).toBe(true);
    expect(isDashboardViewPath("/home")).toBe(false);
    expect(isDashboardViewPath("/dashboards/abc-123")).toBe(true);
    expect(isDashboardViewPath("/sources")).toBe(false);
    expect(isDashboardViewPath("/dashboard")).toBe(false);
  });
});
