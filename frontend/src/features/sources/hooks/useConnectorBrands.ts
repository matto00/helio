import { useEffect, useState } from "react";

import { FALLBACK_CONNECTOR_BRANDS, type ConnectorBrand } from "../../connectors/connectorBrands";
import { listConnectorBrands } from "../services/connectorService";

export interface ConnectorBrandsState {
  brands: readonly ConnectorBrand[];
  /** True once the server's list has answered or failed: the fallback list is then final, not a placeholder. */
  settled: boolean;
}

/** The connector brands for the Add source picker (HEL-2181). Starts as the fallback list and swaps to the server's
 *  once it loads; a failed or empty fetch keeps the fallback, so the picker never renders empty or regresses.
 *  `settled` says whether the fetch has finished either way (HEL-2216: a brand the fallback leaves out, such as a
 *  flagged one, is unknown only until then). */
export function useConnectorBrands(): ConnectorBrandsState {
  const [state, setState] = useState<ConnectorBrandsState>({
    brands: FALLBACK_CONNECTOR_BRANDS,
    settled: false,
  });

  useEffect(() => {
    let cancelled = false;
    listConnectorBrands()
      .then((entries) => {
        if (cancelled) return;
        setState((s) => ({ brands: entries.length > 0 ? entries : s.brands, settled: true }));
      })
      .catch(() => {
        // Keep the fallback list; the answer is final.
        if (!cancelled) setState((s) => ({ ...s, settled: true }));
      });
    return () => {
      cancelled = true;
    };
  }, []);

  return state;
}
