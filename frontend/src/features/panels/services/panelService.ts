import { isAxiosError } from "axios";

import type {
  DividerOrientation,
  FieldValidationError,
  FormPanelConfig,
  FormSubmitRequest,
  FormSubmitResponse,
  GroupPanelConfig,
  ImageFit,
  OutputControlSpec,
  Panel,
  PanelAppearance,
  PanelConfig,
  PanelKind,
  UpdatePanelsBatchRequest,
  UpdatePanelsBatchResponse,
} from "../types/panel";
import type { PagedResult } from "../../../types/models";
import type { DatasetSchemaResponse } from "../../sources/types/dataSource";
import {
  buildContentPatch,
  buildCreatePanelBody,
  buildDividerPatch,
  buildImagePatch,
} from "../state/panelPayloads";
import { httpClient } from "../../../services/httpClient";
import { dashboardApiPath } from "../../dashboards/services/dashboardApiPath";
import { PANEL_LIST_LIMIT } from "./panelListLimit";

interface UpdatePanelAppearanceRequest {
  appearance: PanelAppearance;
}

export async function fetchPanels(dashboardId: string): Promise<Panel[]> {
  const response = await httpClient.get<PagedResult<Panel>>(
    dashboardApiPath(dashboardId, "panels"),
    { params: { limit: PANEL_LIST_LIMIT } },
  );
  return response.data.items;
}

/** Create a panel. `outputId` is required for `type: "output"`; ignored
 *  otherwise. No layout is ever sent — the server owns decision-15 default
 *  placement/size. */
export async function createPanel(
  dashboardId: string,
  type: PanelKind,
  title?: string,
  outputId?: string,
  config?: PanelConfig,
): Promise<Panel> {
  const body = buildCreatePanelBody({ dashboardId, title, type, outputId, config });
  const response = await httpClient.post<Panel>("/api/panels", body);
  return response.data;
}

export async function updatePanelTitle(panelId: string, title: string): Promise<Panel> {
  const response = await httpClient.patch<Panel>(`/api/panels/${panelId}`, { title });
  return response.data;
}

/** PATCH an existing panel's `outputId` in place, preserving its position/
 *  size ("Swap output" — `specs/panel-detail-modal/spec.md`). */
export async function patchPanelOutputId(panelId: string, outputId: string): Promise<Panel> {
  const response = await httpClient.patch<Panel>(`/api/panels/${panelId}`, {
    config: { outputId },
  });
  return response.data;
}

export async function deletePanel(panelId: string): Promise<void> {
  await httpClient.delete(`/api/panels/${panelId}`);
}

export async function duplicatePanel(panelId: string): Promise<Panel> {
  const response = await httpClient.post<Panel>(`/api/panels/${panelId}/duplicate`);
  return response.data;
}

export async function updatePanelAppearance(
  panelId: string,
  appearance: PanelAppearance,
): Promise<Panel> {
  const response = await httpClient.patch<Panel>(`/api/panels/${panelId}`, {
    appearance,
  } satisfies UpdatePanelAppearanceRequest);
  return response.data;
}

export async function updatePanelsBatch(
  request: UpdatePanelsBatchRequest,
): Promise<UpdatePanelsBatchResponse> {
  const response = await httpClient.post<UpdatePanelsBatchResponse>(
    "/api/panels/updateBatch",
    request,
  );
  return response.data;
}

/** PATCH a Text panel's literal content. */
export async function updatePanelTextContent(panelId: string, content: string): Promise<Panel> {
  const config = buildContentPatch(content);
  const response = await httpClient.patch<Panel>(`/api/panels/${panelId}`, { config });
  return response.data;
}

/** PATCH a Markdown panel's literal content. */
export async function updatePanelMarkdownContent(panelId: string, content: string): Promise<Panel> {
  const config = buildContentPatch(content);
  const response = await httpClient.patch<Panel>(`/api/panels/${panelId}`, { config });
  return response.data;
}

export async function updatePanelImage(
  panelId: string,
  imageUrl: string,
  imageFit: ImageFit,
  caption: string | null,
): Promise<Panel> {
  const config = buildImagePatch({ imageUrl, imageFit, caption });
  const response = await httpClient.patch<Panel>(`/api/panels/${panelId}`, { config });
  return response.data;
}

export interface UploadPanelImageResponse {
  id: string;
  url: string;
}

/** Upload a file to the standalone panel-literal image store (HEL-246),
 *  mirroring `dataSourceService.createCsvSource`'s multipart shape. The
 *  returned `url` is a root-relative `/api/uploads/image/<id>` path — set it
 *  directly as the Image panel's `imageUrl`; `ImagePanel` resolves it against the API origin at render
 *  (HEL-2104), so the stored value stays portable across environments. */
export async function uploadPanelImage(file: File): Promise<UploadPanelImageResponse> {
  const formData = new FormData();
  formData.append("file", file);
  const response = await httpClient.post<UploadPanelImageResponse>("/api/uploads/image", formData, {
    headers: { "Content-Type": "multipart/form-data" },
  });
  return response.data;
}

/** PATCH a `form` panel's whole config — carries all three keys
 *  (`dataSourceId`, `fields`, `submit`); HEL-1083's `Patch` replaces per key
 *  (MISTAKES.md "PATCH is a replace"), so a partial config here would drop
 *  the fields the caller didn't happen to touch. */
export async function updatePanelForm(panelId: string, config: FormPanelConfig): Promise<Panel> {
  const response = await httpClient.patch<Panel>(`/api/panels/${panelId}`, { config });
  return response.data;
}

/** HEL-2028 — PATCH a `group` panel's config. A members change answers with the dashboard's whole stored layout
 *  (`dashboardLayout`) because members left or returned to the grid; an arrangement-only patch sends no `members`. */
export async function updatePanelGroup(
  panelId: string,
  config: { members?: GroupPanelConfig["members"]; arrangement?: GroupPanelConfig["arrangement"] },
): Promise<Panel> {
  const response = await httpClient.patch<Panel>(`/api/panels/${panelId}`, { config });
  return response.data;
}

/** HEL-1189 — PATCH an `output` panel's `controls` list only (add/rebind/remove). `outputId` is
 *  omitted from the patch entirely — `OutputPanelConfig.Patch`'s per-key absent-vs-present
 *  semantics (mirroring `FormPanelConfig.Patch`) keep the panel's current Output binding
 *  untouched, so this never needs to know or resend it. */
export async function updatePanelOutputControls(
  panelId: string,
  controls: OutputControlSpec[],
): Promise<Panel> {
  const response = await httpClient.patch<Panel>(`/api/panels/${panelId}`, {
    config: { controls },
  });
  return response.data;
}

/** `GET /api/panels/:id/form-schema` (HEL-1784) — the declarations of the fields the form binds, for a user who is
 *  not the form's owner and so cannot read the dataset's own schema route. Nothing else of the dataset is returned. */
export async function fetchFormSchema(panelId: string): Promise<DatasetSchemaResponse> {
  const response = await httpClient.get<DatasetSchemaResponse>(
    `/api/panels/${panelId}/form-schema`,
  );
  return response.data;
}

/** HEL-1175: waits before each automatic re-send of a no-response submit; its length is the retry cap (2). */
const SUBMIT_RETRY_BACKOFF_MS = [300, 900];

/** Test seam for [[submitFormPanel]]'s retry backoff. */
export interface SubmitRetryOptions {
  backoffMs?: number[];
}

/** `POST /api/panels/:id/submit` (HEL-1087 design.md D1/D2, HEL-1086 design.md D1/D5) — a `form`
 *  panel's submit path. `values` are already the typed, submit-ready payload
 *  (`state/formSubmission.ts`'s `buildSubmitValues`) — this function does no shaping of its own.
 *  `files` (`state/formSubmission.ts`'s `buildSubmitFiles`) is empty for every existing non-file
 *  form — plain JSON keeps being sent, zero behavior change (design.md D5). Only when at least one
 *  file is attached does this switch to a multipart body: one `values` part carrying the same JSON
 *  shape as the plain-JSON call, plus one file part per attached field, named by its
 *  `sourceField` — mirrors `uploadPanelImage`'s multipart shape above. */
export async function submitFormPanel(
  panelId: string,
  values: Record<string, unknown>,
  files: Record<string, File> = {},
  retry: SubmitRetryOptions = {},
): Promise<FormSubmitResponse> {
  if (Object.keys(files).length === 0) {
    // HEL-1175: one idempotency key per call. A request that gets no HTTP response is re-sent with the same body and
    // key (the server answers a same-key duplicate from the row it already appended), so a lost acknowledgement never
    // double-counts. A manual re-click is a new call and so a new key.
    const body: FormSubmitRequest = { values, submitKey: crypto.randomUUID() };
    const backoffMs = retry.backoffMs ?? SUBMIT_RETRY_BACKOFF_MS;
    for (let attempt = 0; ; attempt++) {
      try {
        const response = await httpClient.post<FormSubmitResponse>(
          `/api/panels/${panelId}/submit`,
          body,
        );
        return response.data;
      } catch (err) {
        if (!(isAxiosError(err) && err.response === undefined) || attempt >= backoffMs.length) {
          throw err;
        }
        await new Promise((resolve) => setTimeout(resolve, backoffMs[attempt]));
      }
    }
  }

  const formData = new FormData();
  formData.append("values", JSON.stringify(values));
  for (const [sourceField, file] of Object.entries(files)) {
    formData.append(sourceField, file, file.name);
  }
  const response = await httpClient.post<FormSubmitResponse>(
    `/api/panels/${panelId}/submit`,
    formData,
    { headers: { "Content-Type": "multipart/form-data" } },
  );
  return response.data;
}

/** Extracts `{field, reason}` entries from a `400` `FieldValidationErrorResponse` body — `[]` for
 *  any other error shape (a transport failure, a non-field `400`, a `403`/`404`), so a caller can
 *  branch on "did the server name specific fields" without its own type-narrowing (design.md D5,
 *  `state/formSubmission.ts`'s `mapServerFieldErrors`). */
export function parseFieldErrors(err: unknown): FieldValidationError[] {
  if (!isAxiosError(err)) return [];
  const data = err.response?.data as Record<string, unknown> | undefined;
  const fieldErrors = data?.fieldErrors;
  if (!Array.isArray(fieldErrors)) return [];
  return fieldErrors.filter(
    (e): e is FieldValidationError =>
      typeof e === "object" &&
      e !== null &&
      typeof (e as Record<string, unknown>).field === "string" &&
      typeof (e as Record<string, unknown>).reason === "string",
  );
}

export async function updatePanelDivider(
  panelId: string,
  dividerOrientation: DividerOrientation,
  dividerWeight: number,
  dividerColor: string | null,
): Promise<Panel> {
  const config = buildDividerPatch({
    orientation: dividerOrientation,
    weight: dividerWeight,
    color: dividerColor,
  });
  const response = await httpClient.patch<Panel>(`/api/panels/${panelId}`, { config });
  return response.data;
}
