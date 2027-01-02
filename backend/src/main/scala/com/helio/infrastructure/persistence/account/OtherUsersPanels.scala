package com.helio.infrastructure.persistence.account

import com.helio.domain.model.UserId
import slick.jdbc.PostgresProfile.api._

/** HEL-562 D11: the ONE place that decides what happens to ANOTHER user's panel (on a dashboard that is not the deleted
 *  user's) that shows an Output of one of the deleted user's pipelines, and to others' alert rules on those Outputs. It runs
 *  in each pipeline's delete transaction, before the delete, after the panel locks. Today: nothing, so the cascade removes
 *  them (and V122 the panel's layout item), exactly as a pipeline delete does. */
object OtherUsersPanels {
  def beforePipelineDelete(deletedUser: UserId, pipelineId: String): DBIO[Unit] = DBIO.successful(())
}
