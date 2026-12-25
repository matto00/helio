// HEL-587: which file a `newest` source's preview read. A preview shows the current pick, not what the last run read,
// which the second sentence says.

interface NewestObjectLineProps {
  objectKey: string;
  /** ISO 8601, UTC. */
  writtenAt: string;
}

export function NewestObjectLine({ objectKey, writtenAt }: NewestObjectLineProps) {
  return (
    <p className="source-detail-panel__newest-object">
      {`Read ${objectKey}, written ${new Date(writtenAt).toLocaleString()}. The next run picks the newest file again.`}
    </p>
  );
}
