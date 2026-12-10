// POC: the story-panels feature flag and the per-composite arrangement preference, both in localStorage only (no
// backend write). Delete with the rest of `ui/grid/story/`.

import { useCallback, useState } from "react";

import { registerSessionReset } from "../../../../../shared/session/sessionReset";
import { STORY_ARRANGEMENTS, type StoryArrangement } from "./storyPlan";

const FLAG_KEY = "helio.storyPanels";

/** Stories exist only behind an explicit `localStorage["helio.storyPanels"] === "on"`: off by default everywhere
 *  (the dev server included, so Playwright runs against it never merge same-title panels). Standing constraint C1. */
export function isStoryPanelsEnabled(): boolean {
  try {
    return window.localStorage.getItem(FLAG_KEY) === "on";
  } catch {
    return false;
  }
}

export const STORY_ARRANGEMENT_LABELS: Record<StoryArrangement, string> = {
  stack: "Stack",
  "media-left": "Media left",
  "media-right": "Media right",
  overlay: "Overlay",
};

export function storyArrangementKey(dashboardId: string, normalizedTitle: string): string {
  return `helio.storyArrangement.${dashboardId}.${normalizedTitle}`;
}

function isArrangement(value: string | null): value is StoryArrangement {
  return value !== null && (STORY_ARRANGEMENTS as readonly string[]).includes(value);
}

export function readStoryArrangement(
  dashboardId: string,
  normalizedTitle: string,
): StoryArrangement {
  try {
    const value = window.localStorage.getItem(storyArrangementKey(dashboardId, normalizedTitle));
    return isArrangement(value) ? value : "stack";
  } catch {
    return "stack";
  }
}

/** The composite's arrangement, persisted per dashboard + normalized title. */
export function useStoryArrangement(
  dashboardId: string,
  normalizedTitle: string,
): [StoryArrangement, (next: StoryArrangement) => void] {
  const [arrangement, setArrangement] = useState(() =>
    readStoryArrangement(dashboardId, normalizedTitle),
  );
  const update = useCallback(
    (next: StoryArrangement) => {
      setArrangement(next);
      try {
        window.localStorage.setItem(storyArrangementKey(dashboardId, normalizedTitle), next);
      } catch {
        // Storage unavailable: the choice lasts for this mount only.
      }
    },
    [dashboardId, normalizedTitle],
  );
  return [arrangement, update];
}

const ARRANGEMENT_KEY_PREFIX = "helio.storyArrangement.";

/** Removes every stored arrangement: the keys carry dashboard ids and panel titles of the signed-out user. */
export function clearStoryArrangements(): void {
  try {
    const keys: string[] = [];
    for (let i = 0; i < window.localStorage.length; i += 1) {
      const key = window.localStorage.key(i);
      if (key !== null && key.startsWith(ARRANGEMENT_KEY_PREFIX)) keys.push(key);
    }
    for (const key of keys) window.localStorage.removeItem(key);
  } catch {
    // Nothing to clear when storage is unavailable.
  }
}

registerSessionReset("storyArrangements", { covers: [], reset: clearStoryArrangements });
