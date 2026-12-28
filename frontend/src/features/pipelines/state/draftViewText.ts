// The words for a step whose rows the page cannot show. HEL-2288 (design.md D5): each reason has its own text, and a page
// without a draft (a billed source's sample) never talks about a draft or about Save & run.

import type { DraftPreviewUnavailableReason } from "../types/draftPreview";

export type NotPreviewedReason = "ai" | "tooLargeJoin" | "noSample" | "other";

/** The copy for a step that is never previewed before Save & run (owner ruling F). */
export const NOT_PREVIEWED_AI = "not previewed (AI step): runs on Save & run";
export const NOT_PREVIEWED_AI_SAVED = "not previewed (AI step): shown after a run";

export const NO_SAMPLE_COPY = "Rows of this step are shown only after a run.";

export const tooLargeJoinCopy = (sourceName: string): string =>
  `${sourceName} has more than 1,000 rows, so rows joined with it are shown only after a run.`;

export const notPreviewedAi = (hasDraft: boolean): string =>
  hasDraft ? NOT_PREVIEWED_AI : NOT_PREVIEWED_AI_SAVED;

const ai = { reason: "ai" } as const;

export function unavailableCopy(
  why: DraftPreviewUnavailableReason,
  hasDraft: boolean,
): { message: string; reason?: NotPreviewedReason } {
  const after = hasDraft ? "runs on Save & run" : "shown after a run";
  switch (why) {
    case "aiStep":
    case "downstreamOfAiStep":
      return { ...ai, message: notPreviewedAi(hasDraft) };
    case "sourceNotSupplied":
      return {
        reason: "other",
        message: `not previewed: a source this step reads is not cached here; ${after}`,
      };
    case "laneNotSupplied":
      return {
        reason: "other",
        message: `not previewed: a lane this step reads has no preview; ${after}`,
      };
    case "downstreamOfUnavailable":
      return {
        reason: "other",
        message: `not previewed: an earlier step has no preview; ${after}`,
      };
    case "downstreamOfError":
      return { message: "an earlier step has an error" };
  }
}
