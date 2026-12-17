package com.helio.infrastructure.persistence.assistant

import com.helio.infrastructure.persistence.DbContext
import slick.jdbc.GetResult
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}

/** One stored outcome row. `links` and `notes` are JSON text (the service decodes them); `status` is only ever one of the four
 *  stored values (`applying`, `applied`, `rejected`, `failed`): `interrupted` is derived at read time, never stored. */
final case class AssistantProposalOutcomeRow(
    conversationId: String,
    toolUseId: String,
    kind: String,
    status: String,
    retryable: Boolean,
    reason: Option[String],
    links: String,
    notes: String,
    applicationId: Option[String],
    updatedAt: Instant
)

/** HEL-2043: the recorded outcome of an assistant proposal (V162). Every method runs in the OWNER's user context on the app pool,
 *  so the table's FORCE RLS owner policy applies; `owner_id` is also written explicitly (the policy's WITH CHECK).
 *
 *  Exactly-once rests on [[claim]]: the primary key `(conversation_id, tool_use_id)` plus a conditional update. Under READ
 *  COMMITTED the second of two concurrent claims re-checks its WHERE after the first commits, so one wins. [[finalizeApplied]],
 *  [[finalizeFailed]] and [[reject]] are conditional on the row's current status, so a late write never overwrites a decision. */
class AssistantProposalOutcomeRepository(ctx: DbContext)(implicit ec: ExecutionContext) {

  private implicit val getRow: GetResult[AssistantProposalOutcomeRow] = GetResult { r =>
    AssistantProposalOutcomeRow(
      conversationId = r.<<, toolUseId = r.<<, kind = r.<<, status = r.<<, retryable = r.<<, reason = r.<<?,
      links = r.<<, notes = r.<<, applicationId = r.<<?, updatedAt = r.nextTimestamp().toInstant
    )
  }

  def find(owner: String, conversationId: String, toolUseId: String): Future[Option[AssistantProposalOutcomeRow]] =
    ctx.withUserContext(owner)(
      sql"""SELECT conversation_id, tool_use_id, kind, status, retryable, reason, links::text, notes::text, application_id, updated_at
            FROM assistant_proposal_outcomes
            WHERE conversation_id = $conversationId AND tool_use_id = $toolUseId AND owner_id = $owner::uuid""".as[AssistantProposalOutcomeRow].headOption
    )

  def list(owner: String, conversationId: String): Future[Vector[AssistantProposalOutcomeRow]] =
    ctx.withUserContext(owner)(
      sql"""SELECT conversation_id, tool_use_id, kind, status, retryable, reason, links::text, notes::text, application_id, updated_at
            FROM assistant_proposal_outcomes
            WHERE conversation_id = $conversationId AND owner_id = $owner::uuid
            ORDER BY created_at, tool_use_id""".as[AssistantProposalOutcomeRow]
    ).map(_.toVector)

  /** Takes the right to apply: a new `applying` row, or an existing retryable `failed` row flipped back to `applying` (one more
   *  attempt). `false` when someone else holds it or a decision exists. */
  def claim(owner: String, conversationId: String, toolUseId: String, kind: String): Future[Boolean] =
    ctx.withUserContext(owner)(
      sqlu"""INSERT INTO assistant_proposal_outcomes (conversation_id, owner_id, tool_use_id, kind, status)
             VALUES ($conversationId, $owner::uuid, $toolUseId, $kind, 'applying')
             ON CONFLICT (conversation_id, tool_use_id) DO NOTHING""".flatMap {
        case 1 => DBIO.successful(true)
        case _ =>
          sqlu"""UPDATE assistant_proposal_outcomes
                 SET status = 'applying', reason = NULL, retryable = FALSE, attempts = attempts + 1, updated_at = now()
                 WHERE conversation_id = $conversationId AND tool_use_id = $toolUseId AND owner_id = $owner::uuid
                   AND status = 'failed' AND retryable""".map(_ == 1)
      }
    )

  def finalizeApplied(owner: String, conversationId: String, toolUseId: String, linksJson: String, notesJson: String, applicationId: Option[String]): Future[Boolean] =
    ctx.withUserContext(owner)(
      sqlu"""UPDATE assistant_proposal_outcomes
             SET status = 'applied', retryable = FALSE, reason = NULL, links = $linksJson::jsonb, notes = $notesJson::jsonb,
                 application_id = $applicationId, updated_at = now()
             WHERE conversation_id = $conversationId AND tool_use_id = $toolUseId AND owner_id = $owner::uuid AND status = 'applying'""".map(_ == 1)
    )

  def finalizeFailed(owner: String, conversationId: String, toolUseId: String, reason: String, retryable: Boolean): Future[Boolean] =
    ctx.withUserContext(owner)(
      sqlu"""UPDATE assistant_proposal_outcomes
             SET status = 'failed', retryable = $retryable, reason = $reason, updated_at = now()
             WHERE conversation_id = $conversationId AND tool_use_id = $toolUseId AND owner_id = $owner::uuid AND status = 'applying'""".map(_ == 1)
    )

  /** `rejected` when there is no outcome or the outcome is a retryable failure; `false` for anything else. */
  def reject(owner: String, conversationId: String, toolUseId: String, kind: String): Future[Boolean] =
    ctx.withUserContext(owner)(
      sqlu"""INSERT INTO assistant_proposal_outcomes (conversation_id, owner_id, tool_use_id, kind, status)
             VALUES ($conversationId, $owner::uuid, $toolUseId, $kind, 'rejected')
             ON CONFLICT (conversation_id, tool_use_id) DO NOTHING""".flatMap {
        case 1 => DBIO.successful(true)
        case _ =>
          sqlu"""UPDATE assistant_proposal_outcomes
                 SET status = 'rejected', retryable = FALSE, updated_at = now()
                 WHERE conversation_id = $conversationId AND tool_use_id = $toolUseId AND owner_id = $owner::uuid
                   AND status = 'failed' AND retryable""".map(_ == 1)
      }
    )
}
