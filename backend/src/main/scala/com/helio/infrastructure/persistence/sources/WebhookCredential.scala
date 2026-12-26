package com.helio.infrastructure.persistence.sources

import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.util.UUID

/** What admitted a delivery: the source's ingest token (HEL-604) or its signing secret (HEL-2271). The write checks, inside its own
 *  transaction, that this is still the source's credential. */
sealed trait WebhookCredential {

  /** Records the use and answers 1 while this is still the source's credential; 0 once it was replaced or removed. */
  private[sources] def claim(sourceId: String, at: Timestamp): DBIO[Int]
}

object WebhookCredential {

  final case class IngestToken(hash: String) extends WebhookCredential {
    private[sources] def claim(sourceId: String, at: Timestamp): DBIO[Int] =
      sqlu"UPDATE webhook_ingest_tokens SET last_used_at = $at WHERE data_source_id = $sourceId AND token_hash = $hash"
  }

  final case class SigningSecret(credentialId: UUID) extends WebhookCredential {
    private[sources] def claim(sourceId: String, at: Timestamp): DBIO[Int] =
      sqlu"""UPDATE webhook_signing_secrets SET last_used_at = $at, last_result = 'stored', last_result_at = $at, last_refusal = NULL
             WHERE data_source_id = $sourceId AND credential_id = ${credentialId.toString}::uuid"""
  }
}
