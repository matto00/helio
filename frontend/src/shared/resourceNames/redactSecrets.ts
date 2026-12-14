// Mirrors the backend `SecretRedaction.scala` key set (matched case-insensitively after removing `-` and `_`), plus every
// value under `auth` and each `headers` / `queryParams` entry whose NAME looks secret (HEL-2041 D3a).

const REDACTED = "***";

const SECRET_KEYS: ReadonlySet<string> = new Set([
  "password",
  "passwd",
  "secret",
  "clientsecret",
  "apikey",
  "authorization",
  "accesstoken",
  "refreshtoken",
  "token",
  "bearer",
  "privatekey",
]);

const SECRET_NAME_PARTS = ["key", "token", "secret", "auth"];

const normalise = (key: string) => key.toLowerCase().replace(/[-_]/g, "");

const isSecretKey = (key: string) => SECRET_KEYS.has(normalise(key));
const isSecretLookingName = (name: string) =>
  isSecretKey(name) || SECRET_NAME_PARTS.some((part) => normalise(name).includes(part));

function redactAll(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(redactAll);
  if (value !== null && typeof value === "object") {
    return Object.fromEntries(Object.keys(value).map((key) => [key, REDACTED]));
  }
  return REDACTED;
}

function walk(value: unknown, nameCheck: (name: string) => boolean): unknown {
  if (Array.isArray(value)) return value.map((item) => walk(item, isSecretKey));
  if (value === null || typeof value !== "object") return value;
  const out: Record<string, unknown> = {};
  for (const [key, child] of Object.entries(value)) {
    const normalised = normalise(key);
    if (nameCheck(key)) out[key] = REDACTED;
    else if (normalised === "auth") out[key] = redactAll(child);
    else if (normalised === "headers" || normalised === "queryparams") {
      out[key] = walk(child, isSecretLookingName);
    } else out[key] = walk(child, isSecretKey);
  }
  return out;
}

/** A deep copy with secret values replaced by `"***"`. The input is never mutated. */
export function redactSecrets(value: unknown): unknown {
  return walk(value, isSecretKey);
}
