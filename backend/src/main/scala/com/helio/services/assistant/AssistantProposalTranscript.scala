package com.helio.services.assistant

import com.helio.infrastructure.ai.{ClaudeContentBlock, ClaudeToolMessage}

/** HEL-2043 D2 step 1: which `propose_*` calls of a transcript are proposals. A proposal is a `tool_use` of a `propose_*` tool
 *  with exactly one paired, non-error `tool_result`; an id that appears on more than one `tool_use` or more than one
 *  `tool_result` is never a proposal (only a user-appended transcript can repeat one). The transcript is user-writable, so a
 *  proposal found here confers no privilege: every apply re-validates fully. */
private[assistant] object AssistantProposalTranscript {

  final case class Proposal(toolUseId: String, kind: String, resultContent: String)

  private val KindOfTool = Map(
    "propose_dashboard" -> "dashboard",
    "propose_pipeline"  -> "pipeline",
    "propose_combined"  -> "combined",
    "propose_patch_set" -> "patch"
  )

  /** Every proposal, in transcript order. */
  def proposals(messages: Seq[ClaudeToolMessage]): Vector[Proposal] = {
    val blocks   = messages.flatMap(_.content)
    val uses     = blocks.collect { case u: ClaudeContentBlock.ToolUse => u }
    val results  = blocks.collect { case r: ClaudeContentBlock.ToolResult => r }
    val useCount = uses.groupBy(_.id).view.mapValues(_.size).toMap
    val resCount = results.groupBy(_.toolUseId).view.mapValues(_.size).toMap
    uses.flatMap { u =>
      for {
        kind   <- KindOfTool.get(u.name)
        if useCount.get(u.id).contains(1) && resCount.get(u.id).contains(1)
        result <- results.find(_.toolUseId == u.id)
        if !result.isError
      } yield Proposal(u.id, kind, result.content)
    }.toVector
  }

  /** The proposal with this id, and whether a LATER proposal supersedes it. */
  def find(messages: Seq[ClaudeToolMessage], toolUseId: String): Option[(Proposal, Boolean)] = {
    val all = proposals(messages)
    val idx = all.indexWhere(_.toolUseId == toolUseId)
    if (idx < 0) None else Some((all(idx), idx < all.size - 1))
  }
}
