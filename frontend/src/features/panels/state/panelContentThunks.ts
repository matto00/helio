// Per-kind content-update thunks and the batch update (split out of `panelThunks.ts`, which re-exports them).

import { createAsyncThunk } from "@reduxjs/toolkit";
import { isAxiosError } from "axios";

import {
  updatePanelDivider as updatePanelDividerRequest,
  updatePanelForm as updatePanelFormRequest,
  updatePanelImage as updatePanelImageRequest,
  updatePanelMarkdownContent as updatePanelMarkdownContentRequest,
  updatePanelOutputControls as updatePanelOutputControlsRequest,
  updatePanelsBatch as updatePanelsBatchRequest,
  updatePanelTextContent as updatePanelTextContentRequest,
} from "../services/panelService";
import type {
  DividerOrientation,
  FormPanelConfig,
  ImageFit,
  OutputControlSpec,
  Panel,
  UpdatePanelsBatchRequest,
  UpdatePanelsBatchResponse,
} from "../types/panel";

/** PATCH a Text panel's literal content. */
export const updatePanelTextContent = createAsyncThunk<
  Panel,
  { panelId: string; content: string },
  { rejectValue: string }
>("panels/updatePanelTextContent", async ({ panelId, content }, { rejectWithValue }) => {
  try {
    return await updatePanelTextContentRequest(panelId, content);
  } catch {
    return rejectWithValue("Failed to update panel content.");
  }
});

/** PATCH a Markdown panel's literal content. */
export const updatePanelMarkdownContent = createAsyncThunk<
  Panel,
  { panelId: string; content: string },
  { rejectValue: string }
>("panels/updatePanelMarkdownContent", async ({ panelId, content }, { rejectWithValue }) => {
  try {
    return await updatePanelMarkdownContentRequest(panelId, content);
  } catch {
    return rejectWithValue("Failed to update panel content.");
  }
});

export const updatePanelImage = createAsyncThunk<
  Panel,
  { panelId: string; imageUrl: string; imageFit: ImageFit; caption: string | null },
  { rejectValue: string }
>(
  "panels/updatePanelImage",
  async ({ panelId, imageUrl, imageFit, caption }, { rejectWithValue }) => {
    try {
      return await updatePanelImageRequest(panelId, imageUrl, imageFit, caption);
    } catch {
      return rejectWithValue("Failed to update panel image.");
    }
  },
);

export const updatePanelDivider = createAsyncThunk<
  Panel,
  {
    panelId: string;
    dividerOrientation: DividerOrientation;
    dividerWeight: number;
    dividerColor: string | null;
  },
  { rejectValue: string }
>(
  "panels/updatePanelDivider",
  async ({ panelId, dividerOrientation, dividerWeight, dividerColor }, { rejectWithValue }) => {
    try {
      return await updatePanelDividerRequest(
        panelId,
        dividerOrientation,
        dividerWeight,
        dividerColor,
      );
    } catch {
      return rejectWithValue("Failed to update divider settings.");
    }
  },
);

/** PATCH a `form` panel's whole config from the builder's Save. */
export const updatePanelForm = createAsyncThunk<
  Panel,
  { panelId: string; config: FormPanelConfig },
  { rejectValue: string }
>("panels/updatePanelForm", async ({ panelId, config }, { rejectWithValue }) => {
  try {
    return await updatePanelFormRequest(panelId, config);
  } catch {
    return rejectWithValue("Failed to save form settings.");
  }
});

/** PATCH an `output` panel's `controls` list from `OutputControlsEditor`'s Save. */
export const updatePanelOutputControls = createAsyncThunk<
  Panel,
  { panelId: string; controls: OutputControlSpec[] },
  { rejectValue: string }
>("panels/updatePanelOutputControls", async ({ panelId, controls }, { rejectWithValue }) => {
  try {
    return await updatePanelOutputControlsRequest(panelId, controls);
  } catch {
    return rejectWithValue("Failed to save control settings.");
  }
});

export const updatePanelsBatch = createAsyncThunk<
  UpdatePanelsBatchResponse,
  UpdatePanelsBatchRequest,
  { rejectValue: string; rejectedMeta: { httpStatus: number | null } }
>("panels/updatePanelsBatch", async (request, { rejectWithValue }) => {
  try {
    return await updatePanelsBatchRequest(request);
  } catch (error) {
    // HEL-2171 D3: the status travels in the action's `meta`, so the payload stays the toast string below. A 404 means the
    // server did not know one of the ids (it writes nothing for the whole batch).
    const httpStatus = isAxiosError(error) ? (error.response?.status ?? null) : null;
    // HEL-535 evaluation-1.md CR3 — this string IS the toast the user sees;
    // `payload ?? "..."` in toastListeners.ts's ERROR_TOASTS table can never
    // reach its own fallback, because this catch always supplies a defined
    // payload. Keep the two in sync if either changes.
    return rejectWithValue("Failed to save panel changes.", { httpStatus });
  }
});
