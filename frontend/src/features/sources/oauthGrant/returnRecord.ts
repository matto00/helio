// HEL-514 D6, shared by every sign-in round trip since HEL-2257: what the Add source flow keeps while the browser is at the provider.
//
// One record under one sessionStorage key, in one of three shapes, each naming its user (`userId`: the record is shown to that user only,
// deleted by a sign-out, and deleted unread for anyone else):
//   - before a create:  { userId, returnPath, brandId, values, savedAt }  -> the form is reopened with those values
//   - after a create whose read failed: { userId, returnPath, createdSource: {id, name}, savedAt }, NO values
//                                                                       -> nothing reopens (Create is never offered twice)
//   - from a source's own page (HEL-2283, only a reader that asks for it): { userId, sourcePage: {id, name}, savedAt }, NO path
//                                                                       -> the reader builds `/sources/<id>` from a UUID-checked id
// A stored `returnPath` is the pathname + search the user left from. sessionStorage is per tab, so a consent finished in another tab finds
// nothing: that is the "nothing saved" case. The record carries no token and no credential, only what the user typed.

import { registerSessionReset } from "../../../shared/session/sessionReset";

export const RETURN_MAX_AGE_MS = 15 * 60 * 1000;

export type ReturnRecord<V> =
  | {
      kind: "values";
      returnPath: string;
      brandId: string;
      values: V;
      /** Saved from an Add source step nested in another modal (create pipeline, add root): the return cannot restore that modal. */
      nested: boolean;
      savedAt: number;
    }
  | {
      kind: "createdSource";
      returnPath: string;
      createdSource: { id: string; name: string };
      savedAt: number;
    }
  | {
      kind: "sourcePage";
      /** Built by the reader from the checked id, never read from storage. */
      returnPath: string;
      sourcePage: { id: string; name: string };
      savedAt: number;
    };

export interface ReturnNotice {
  tone: "success" | "error";
  message: string;
}

/** A brand id as the registry spells it (`google_sheets`, `twitch`): lower-case letters, digits and underscores. The record keeps nothing
 *  else from a brand, and an id of any other shape is neither saved nor read back. */
const BRAND_ID = /^[a-z][a-z0-9_]{0,63}$/;

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** Only a path inside the app: one `/`, never `//host` or an absolute URL. */
function isLocalPath(value: unknown): value is string {
  return typeof value === "string" && value.startsWith("/") && !value.startsWith("//");
}

/** The source-page shape. Any `returnPath` beside it is ignored. */
function parseSourcePage(
  json: Record<string, unknown>,
  userId: string,
): ReturnRecord<never> | null {
  const { sourcePage, savedAt } = json;
  if (!isRecord(sourcePage) || typeof savedAt !== "number" || json.userId !== userId) return null;
  const { id, name } = sourcePage;
  if (typeof id !== "string" || !UUID.test(id) || typeof name !== "string") return null;
  return { kind: "sourcePage", returnPath: `/sources/${id}`, sourcePage: { id, name }, savedAt };
}

interface ReturnRecordShapes {
  sourcePage?: boolean;
}

function parse<V>(
  raw: string,
  userId: string,
  parseValues: (value: unknown) => V | null,
  shapes: ReturnRecordShapes,
): ReturnRecord<V> | null {
  let json: unknown;
  try {
    json = JSON.parse(raw);
  } catch {
    return null;
  }
  if (!isRecord(json)) return null;
  if (shapes.sourcePage && json.sourcePage !== undefined) {
    return parseSourcePage(json, userId);
  }
  if (!isLocalPath(json.returnPath) || typeof json.savedAt !== "number") {
    return null;
  }
  // Whose it is: a record of another user, or one with no user id, is never shown.
  if (json.userId !== userId) return null;
  const { returnPath, savedAt } = json;
  if (isRecord(json.createdSource)) {
    const { id, name } = json.createdSource;
    if (typeof id !== "string" || typeof name !== "string") return null;
    return { kind: "createdSource", returnPath, createdSource: { id, name }, savedAt };
  }
  const values = parseValues(json.values);
  if (!values || typeof json.brandId !== "string" || !BRAND_ID.test(json.brandId)) return null;
  return {
    kind: "values",
    returnPath,
    brandId: json.brandId,
    values,
    nested: json.nested === true,
    savedAt,
  };
}

/** The saver and reader of one provider's record under `key`, cleared on sign-out by the session-reset hook `resetName`. */
export function returnRecordFor<V>(
  key: string,
  resetName: string,
  parseValues: (value: unknown) => V | null,
  shapes: ReturnRecordShapes = {},
) {
  function write(record: object): void {
    try {
      window.sessionStorage.setItem(key, JSON.stringify(record));
    } catch {
      // Storage unavailable (private mode, quota): the round trip then lands with nothing saved, which is handled.
    }
  }

  // Sign-out (logout, a 401, a session check answered 401) discards the record: it holds what a user typed. Each provider's module is
  // imported by `store/store.ts`, so the hook is registered on every page load, including the full load back from the provider.
  registerSessionReset(resetName, {
    covers: [],
    reset: () => {
      try {
        window.sessionStorage.removeItem(key);
      } catch {
        // Storage unavailable: nothing was saved either.
      }
    },
  });

  return {
    saveValues(
      userId: string,
      returnPath: string,
      brandId: string,
      values: V,
      now: number = Date.now(),
      nested = false,
    ): void {
      if (!BRAND_ID.test(brandId)) return;
      write({
        userId,
        returnPath,
        brandId,
        values,
        savedAt: now,
        ...(nested ? { nested: true } : {}),
      });
    },

    saveCreatedSource(
      userId: string,
      returnPath: string,
      createdSource: { id: string; name: string },
      now: number = Date.now(),
    ): void {
      write({ userId, returnPath, createdSource, savedAt: now });
    },

    saveSourcePage(
      userId: string,
      sourcePage: { id: string; name: string },
      now: number = Date.now(),
    ): void {
      write({ userId, sourcePage, savedAt: now });
    },

    /** Reads the signed-in user's record and deletes it (a landing is consumed once). A malformed, foreign-path, another user's, user-less
     *  or older-than-15-minutes record reads as nothing saved, and is deleted too. While `userId` is null (the user is not known yet)
     *  nothing is read or deleted, so a landing during auth loading loses nothing. */
    take(userId: string | null, now: number = Date.now()): ReturnRecord<V> | null {
      if (userId === null) return null;
      let raw: string | null = null;
      try {
        raw = window.sessionStorage.getItem(key);
        window.sessionStorage.removeItem(key);
      } catch {
        return null;
      }
      if (raw === null) return null;
      const record = parse(raw, userId, parseValues, shapes);
      if (!record || now - record.savedAt > RETURN_MAX_AGE_MS) return null;
      return record;
    },
  };
}
