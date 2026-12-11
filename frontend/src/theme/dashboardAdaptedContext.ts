import { createContext } from "react";

/** HEL-2029 D4: a stable key of the adapted text colours a dashboard canvas re-binds on its cards (`""` for none). A chart
 *  builds its option from computed styles, which a re-bind does not re-run, so it depends on this key to rebuild when an
 *  editor preview, a save or a theme change changes the adapted values. Provided by the shell and the share viewer. */
export const DashboardAdaptedContext = createContext<string>("");
