import { resourceBareName } from "./labels";
import type { NameIndex } from "./nameIndex";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const PREFIXED = /^[a-z]{1,8}_[A-Za-z0-9]{4,}$/;
const LONG_TOKEN = /^[A-Za-z0-9-]{20,}$/;

/** True for an id-shaped string: a UUID, a prefixed id (`dt_a1b2c3`) or a 20+ character token holding a digit. */
export function looksLikeId(s: string): boolean {
  return UUID.test(s) || PREFIXED.test(s) || (LONG_TOKEN.test(s) && /\d/.test(s));
}

/** `looksLikeId` minus snake_case words: a prefixed or token-shaped string counts only when it holds a digit (or is a
 *  UUID), so a column like `new_name` reads as itself while `dt_a1b2c3` reads as an id (HEL-2042). */
export function looksLikeRawId(s: string): boolean {
  return UUID.test(s) || (looksLikeId(s) && /\d/.test(s));
}

const EDGE_PUNCTUATION = /^([^A-Za-z0-9_-]*)(.*?)([^A-Za-z0-9_-]*)$/s;

/** Scrubs id-shaped tokens out of a user- or model-supplied string, token by token: a known id becomes its label,
 *  an unknown id-shaped token is dropped. Surrounding punctuation is kept. */
export function scrubIdTokens(text: string, index: NameIndex): string {
  const scrubbed = text.replace(/\S+/g, (token) => {
    const match = EDGE_PUNCTUATION.exec(token);
    if (match === null) return token;
    const [, lead, core, trail] = match;
    const known = index.get(core);
    if (known !== undefined)
      return `${lead}${resourceBareName({ kind: known.kind, id: core }, index)}${trail}`;
    return looksLikeId(core) ? `${lead}${trail}` : token;
  });
  return scrubbed.replace(/ {2,}/g, " ").trim();
}
