// HEL-1717 design.md D6: the "Advanced" disclosure of the Add and Edit connector modals. Collapsed by default; holds the editable list
// of extra, non-secret request headers. Row messages mirror the server's rules (connectorHeaders.ts); the server 400 is still shown by
// the modal's InlineError.

import type { KeyValueEntry } from "../../sources/hooks/useRestSourceForm";
import { KeyValueListField } from "../../sources/ui/forms/KeyValueListField";
import { headerRowError, normalizeHeaders } from "../connectorHeaders";
import "./ConnectorAdvancedSection.css";

interface ConnectorAdvancedSectionProps {
  entries: KeyValueEntry[];
  onChange: (entries: KeyValueEntry[]) => void;
  /** An api_key connector's own header name, which an extra header must not reuse. */
  reservedName?: string;
}

function summaryLabel(count: number): string {
  if (count === 0) return "Advanced";
  return `Advanced — ${count} request header${count === 1 ? "" : "s"}`;
}

export function ConnectorAdvancedSection({
  entries,
  onChange,
  reservedName,
}: ConnectorAdvancedSectionProps) {
  const count = Object.keys(normalizeHeaders(entries)).length;
  return (
    <details className="connector-advanced">
      <summary className="disclosure-summary tap-expand-44">{summaryLabel(count)}</summary>
      <div className="connector-advanced__body">
        <KeyValueListField
          label="Request headers"
          entries={entries}
          onChange={onChange}
          keyPlaceholder="Header name"
          addLabel="Add header"
          rowError={(entry, index, all) => headerRowError(entry, index, all, reservedName)}
        />
        <p className="connector-advanced__hint">
          Sent on every request to this host. Not secret: put credentials in the credential field.
        </p>
      </div>
    </details>
  );
}
