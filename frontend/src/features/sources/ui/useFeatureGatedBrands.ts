import { useMemo } from "react";

import type { ConnectorBrand } from "../../connectors/connectorBrands";
import { useFeatureAnswers } from "../../featureFlags/useFeature";
import { BRAND_FORMS } from "./brandForms";

/** HEL-2216 D7: on top of the server's per-user brand list, a brand whose form needs a feature flag is offered only while the backend's
 *  answer for this user is `true` (a missing answer is off). The client holds no rule of its own: it only checks the boolean. */
export function useFeatureGatedBrands(
  brands: readonly ConnectorBrand[],
): readonly ConnectorBrand[] {
  const answers = useFeatureAnswers();
  return useMemo(
    () =>
      brands.filter((b) => {
        const feature = BRAND_FORMS[b.id]?.feature;
        return feature === undefined || answers?.[feature] === true;
      }),
    [brands, answers],
  );
}
