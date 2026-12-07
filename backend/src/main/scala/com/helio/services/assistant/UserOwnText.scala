package com.helio.services.assistant

import com.helio.infrastructure.ai.{ClaudeContentBlock, ClaudeRole, ClaudeToolMessage}

/** The one notion of "the user's own messages" of a conversation (HEL-1862 D5, shared by HEL-2011): the `Text` blocks of
 *  user-role turns plus the message being sent. A `ToolResult` block (it lives in a user-role turn in the Messages API shape),
 *  an assistant turn and a `ServerToolResult` (web search) never count. [[UserTypedHosts]] and [[AssistantTlsConsent]] both
 *  read through here so the two notions cannot drift. */
private[assistant] object UserOwnText {

  def texts(history: Seq[ClaudeToolMessage], message: String): Seq[String] =
    history.filter(_.role == ClaudeRole.User).flatMap(_.content).collect { case ClaudeContentBlock.Text(t) => t } :+ message
}
