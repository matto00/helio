// The pipeline-schedule `extraReducers` cases of `pipelinesSlice` (split out of pipelinesSlice.ts, HEL-1966).
// The slice calls `addScheduleCases(builder)` as the last step of its builder chain, so the cases are
// registered in their original order.

import type { ActionReducerMapBuilder } from "@reduxjs/toolkit";

import {
  deletePipelineSchedule,
  fetchPipelineSchedule,
  savePipelineSchedule,
} from "./pipelineScheduleThunks";
import type { PipelinesState } from "./pipelinesState";

export function addScheduleCases(builder: ActionReducerMapBuilder<PipelinesState>): void {
  builder
    .addCase(fetchPipelineSchedule.pending, (state, action) => {
      const pid = action.meta.arg;
      state.scheduleStatus[pid] = "loading";
      state.scheduleError[pid] = null;
    })
    .addCase(fetchPipelineSchedule.fulfilled, (state, action) => {
      const { pipelineId, schedule } = action.payload;
      state.schedule[pipelineId] = schedule;
      state.scheduleStatus[pipelineId] = "succeeded";
      state.scheduleError[pipelineId] = null;
    })
    .addCase(fetchPipelineSchedule.rejected, (state, action) => {
      const pid = action.meta.arg;
      state.scheduleStatus[pid] = "failed";
      state.scheduleError[pid] = action.payload ?? "Failed to load pipeline schedule.";
    })
    .addCase(savePipelineSchedule.pending, (state) => {
      state.scheduleSaveStatus = "loading";
      state.scheduleSaveError = null;
    })
    .addCase(savePipelineSchedule.fulfilled, (state, action) => {
      const { pipelineId, schedule } = action.payload;
      state.schedule[pipelineId] = schedule;
      state.scheduleStatus[pipelineId] = "succeeded";
      state.scheduleError[pipelineId] = null;
      state.scheduleSaveStatus = "succeeded";
      state.scheduleSaveError = null;
    })
    .addCase(savePipelineSchedule.rejected, (state, action) => {
      state.scheduleSaveStatus = "failed";
      state.scheduleSaveError = action.payload ?? "Failed to save pipeline schedule.";
    })
    .addCase(deletePipelineSchedule.pending, (state) => {
      state.scheduleSaveStatus = "loading";
      state.scheduleSaveError = null;
    })
    .addCase(deletePipelineSchedule.fulfilled, (state, action) => {
      const { pipelineId } = action.payload;
      state.schedule[pipelineId] = null;
      state.scheduleStatus[pipelineId] = "succeeded";
      state.scheduleError[pipelineId] = null;
      state.scheduleSaveStatus = "succeeded";
      state.scheduleSaveError = null;
    })
    .addCase(deletePipelineSchedule.rejected, (state, action) => {
      state.scheduleSaveStatus = "failed";
      state.scheduleSaveError = action.payload ?? "Failed to clear pipeline schedule.";
    });
}
