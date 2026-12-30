// What a page remembers, for this visit only, about a run stream that does not get through (a proxy that holds answers
// back). The stream does not get through when three openings in a row, made while the browser was online, each waited at
// least 10 s without one whole first message. An opening is judged once, by whatever ends it. Nothing is stored in the
// browser: a reload starts anew, and `forget` is called at sign-out.

const HELD_AT_LEAST_MS = 10_000;
/** The page gives an opening up at 25 s; one that lasted longer than this was slept through. */
const SLEPT_AFTER_MS = 60_000;
const OPENINGS_TO_LEARN = 3;
/** While remembered, the next opening waits this long after the last one ended. */
const RETRY_AFTER_MS = 30_000;
/** The closest two openings may be when the browser says it is online again. */
const ONLINE_SPACING_MS = 5_000;

/** How an opening ended without a first message: no answer, a gateway time-out or a silent stream (`silent`), a `429`
 *  (`refused`), any other answer (`failed`), or the page closed it (`closed`). */
export type OpeningEnd = "silent" | "refused" | "failed" | "closed";

export function createStreamHeldMemory(jittered: (ms: number) => number) {
  let count = 0;
  let learned = false;
  let countedAt = 0;
  let notBefore = 0;
  let startedLast = 0;

  return {
    get learned(): boolean {
      return learned;
    },
    /** An opening starts now; returns the time to hand to `ended`. */
    started(): number {
      startedLast = Date.now();
      return startedLast;
    },
    /** Judges an opening that ended without a first message. True when this one made the page remember. */
    ended(startedAt: number, how: OpeningEnd): boolean {
      const now = Date.now();
      const waited = now - startedAt;
      notBefore = now + jittered(RETRY_AFTER_MS);
      // The limit of 20 streams per account says nothing about what is in the way, nor does moving on early.
      if (how === "refused" || (how === "closed" && waited < HELD_AT_LEAST_MS)) return false;
      const held = waited >= HELD_AT_LEAST_MS && waited <= SLEPT_AFTER_MS && navigator.onLine;
      if (how === "failed" || !held) {
        count = 0;
        return false;
      }
      // Openings made alongside one already counted (over 100 pipelines) are one round: one break, one count.
      if (startedAt < countedAt) return false;
      countedAt = now;
      count += 1;
      if (learned || count < OPENINGS_TO_LEARN) return false;
      learned = true;
      return true;
    },
    /** A whole first message came through. */
    answered(): void {
      count = 0;
      learned = false;
    },
    /** How long an opening must wait before it may start. */
    waitMs(): number {
      return learned ? Math.max(0, notBefore - Date.now()) : 0;
    },
    mayTryNow(): boolean {
      return learned && Date.now() - startedLast >= ONLINE_SPACING_MS;
    },
    forget(): void {
      count = 0;
      learned = false;
      countedAt = 0;
      notBefore = 0;
      startedLast = 0;
    },
  };
}
