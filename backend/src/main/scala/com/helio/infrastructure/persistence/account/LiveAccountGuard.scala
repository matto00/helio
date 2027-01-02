package com.helio.infrastructure.persistence.account

import com.helio.infrastructure.persistence.SqlTextArrays.setTextArray
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.ExecutionContext

/** A write was refused because its account has asked to be deleted; the transaction wrote nothing. */
final class AccountClosedException extends RuntimeException("the account is being deleted")

/** HEL-562 D4: the ONE guard of every writer that could open access after a deletion request without holding a live session:
 *  the users rows `FOR KEY SHARE` in id order (the request holds its own `FOR UPDATE`), then, in a SECOND statement with a
 *  fresh snapshot after that wait, the check of `deletion_requested_at`. Compose both into the writer's own transaction. */
object LiveAccountGuard {

  def open(userIds: Seq[String])(implicit ec: ExecutionContext): DBIO[Boolean] =
    sql"SELECT 1 FROM users WHERE id = ANY($userIds::uuid[]) ORDER BY id FOR KEY SHARE".as[Int] andThen
      sql"SELECT count(*) FROM users WHERE id = ANY($userIds::uuid[]) AND deletion_requested_at IS NOT NULL".as[Int].head.map(_ == 0)

  /** `write` only while every one of `userIds` is open; otherwise the transaction fails with [[AccountClosedException]]. */
  def whenOpen[A](userIds: String*)(write: => DBIO[A])(implicit ec: ExecutionContext): DBIO[A] =
    open(userIds).flatMap {
      case true  => write
      case false => DBIO.failed(new AccountClosedException)
    }
}
