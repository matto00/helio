// HEL-2276 D10: whether the reads made here may join the page's joint request. Only the dashboard's cards ask (the
// grid and the phone stack provide `true`; the meta row asks by name). Everywhere else a read is its own request, so
// leaving a dashboard can never cancel a read another page still needs.

import { createContext, useContext } from "react";

export const DashboardReadsContext = createContext(false);

export const useJoinsDashboardReads = (): boolean => useContext(DashboardReadsContext);
