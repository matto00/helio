import { WarningBadge } from "../../pipelines/ui/TruncatedRowCountBadge";
import { SQL_TLS_WARNING } from "../sqlTlsWarning";

/** HEL-2012: flags a SQL source whose TLS verification is off in the source list (icon + text, never colour alone). */
export function SqlTlsInsecureBadge() {
  return <WarningBadge text="⚠ TLS off" label={SQL_TLS_WARNING} />;
}
