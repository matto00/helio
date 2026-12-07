import "./SqlTlsWarning.css";
import { SQL_TLS_WARNING } from "../sqlTlsWarning";

/** HEL-1864: the insecure-TLS warning. Icon + text, never colour alone; the same surface treatment as the paged-read warning. */
export function SqlTlsWarning({ className }: { className?: string }) {
  return (
    <div className={className ? `sql-tls-warning ${className}` : "sql-tls-warning"} role="status">
      <span className="sql-tls-warning__icon" aria-hidden="true">
        ⚠
      </span>
      <span className="sql-tls-warning__message">{SQL_TLS_WARNING}</span>
    </div>
  );
}
