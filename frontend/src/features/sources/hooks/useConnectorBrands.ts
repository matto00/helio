import { useEffect, useState } from "react";

import { FALLBACK_CONNECTOR_BRANDS, type ConnectorBrand } from "../../connectors/connectorBrands";
import { listConnectorBrands } from "../services/connectorService";

/** The connector brands for the Add source picker (HEL-2181). Starts as the fallback list and swaps to the server's
 *  once it loads; a failed or empty fetch keeps the fallback, so the picker never renders empty or regresses. */
export function useConnectorBrands(): readonly ConnectorBrand[] {
  const [brands, setBrands] = useState<readonly ConnectorBrand[]>(FALLBACK_CONNECTOR_BRANDS);

  useEffect(() => {
    let cancelled = false;
    listConnectorBrands()
      .then((entries) => {
        if (!cancelled && entries.length > 0) setBrands(entries);
      })
      .catch(() => {
        // Keep the fallback list.
      });
    return () => {
      cancelled = true;
    };
  }, []);

  return brands;
}
