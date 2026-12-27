// HEL-542: the config of a Snowflake source: one read-only query, signed in with a key pair. The private key is write-only: a response carries
// `hasPrivateKey` and the key's public fingerprint instead. `dataSource.ts` re-exports both types.

export interface SnowflakeSourceConfig {
  account: string;
  user: string;
  warehouse: string;
  role: string;
  database?: string;
  schema?: string;
  query: string;
  rowCap?: number;
  authMethod: "key_pair";
  hasPrivateKey: boolean;
  keyFingerprint: string;
}

/** The request body's config: the response config's fields except the read-only ones, plus the write-only key. */
export type SnowflakeSourceConfigBody = Omit<
  SnowflakeSourceConfig,
  "authMethod" | "hasPrivateKey" | "keyFingerprint"
> & {
  privateKey: string;
};
