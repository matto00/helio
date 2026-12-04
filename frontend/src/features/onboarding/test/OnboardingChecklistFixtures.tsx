import { useLocation } from "react-router-dom";

import type { CreateActionResult } from "../../dashboards/hooks/useCreateDashboardAction";

export function LocationProbe() {
  const location = useLocation();
  return <div data-testid="location-probe">{location.pathname}</div>;
}

export function noopCreateDashboardAction(
  overrides: Partial<CreateActionResult> = {},
): CreateActionResult {
  return {
    cta: { label: "New dashboard", onClick: jest.fn(), disabled: false },
    error: null,
    isPending: false,
    ...overrides,
  };
}

// A source must exist before there's anything to fetch/idle-check for
// pipelines — most scenarios below seed one so the pipeline step's action
// isn't unavailable for reasons unrelated to what's being tested.
export const withSource = {
  sources: { status: "succeeded" as const, items: [{ id: "s1" } as never] },
};
