// HEL-2279: the sync state of an incremental SQL source, read again whenever the source was (a refresh or an edit replaces it in
// the list).

import { useCallback, useEffect, useState } from "react";

import { extractErrorMessage } from "../../../../services/extractErrorMessage";
import { fetchSqlSyncState } from "../../services/sqlSyncService";
import type { SqlSource } from "../../types/dataSource";
import { SQL_SYNC_TEXT, type SqlSyncState } from "../../types/sqlSync";

export function useSqlSyncState(source: SqlSource | null) {
  const [state, setState] = useState<SqlSyncState | null>(null);
  const [error, setError] = useState<string | null>(null);
  const id = source?.config.syncMode === "incremental" ? source.id : null;

  /** The state as the server has it now; rejects when it cannot be read. */
  const reload = useCallback(async () => {
    const fresh = await fetchSqlSyncState(id ?? "");
    setState(fresh);
    setError(null);
    return fresh;
  }, [id]);

  useEffect(() => {
    if (id === null) return;
    let current = true;
    fetchSqlSyncState(id).then(
      (fresh) => {
        if (!current) return;
        setState(fresh);
        setError(null);
      },
      (err: unknown) => {
        if (current) setError(extractErrorMessage(err, SQL_SYNC_TEXT.readFailed));
      },
    );
    return () => {
      current = false;
    };
  }, [id, source]);

  return { state, error, reload };
}
