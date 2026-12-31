package com.helio.testsupport

import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.{ColumnsWrite, DataSourceRepository}
import com.helio.services.ServiceError
import com.helio.services.sources.ColumnReadAnswer
import org.scalatest.matchers.should.Matchers._

import java.util.concurrent.atomic.AtomicBoolean
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2330: a refresh whose source is edited while its read is being answered. The edit runs inside the read (a stub's reply or the
 *  resolver), so the order is fixed, not timed. */
object LateRead {

  private val Kept = Vector(SchemaField("kept_column", "string"))

  private def await[A](f: Future[A]): A = Await.result(f, 30.seconds)

  /** `arm` hooks the edit it is given into the next read; `refresh` must then answer the conflict and leave the stored columns. */
  def refusedAfterEdit(repo: DataSourceRepository, id: DataSourceId, user: AuthenticatedUser)(edit: DataSource => DataSource)(
      arm: (() => Unit) => Unit)(refresh: => Future[Either[ServiceError, DataSource]])(implicit ec: ExecutionContext): Unit = {
    val before = await(repo.findByIdOwned(id, user)).get
    await(repo.upsertInferredSchema(before, Kept, Instant.now(), user)) shouldBe a[ColumnsWrite.Stored]
    val pending = new AtomicBoolean(true)
    arm(() => if (pending.getAndSet(false)) { await(repo.update(edit(before), user)).isRight shouldBe true; () })
    val answer = await(refresh)
    pending.get shouldBe false
    answer shouldBe Left(ServiceError.Conflict(ColumnReadAnswer.ChangedWhileRead))
    await(StoredColumns.of(repo, id)) shouldBe Kept
    ()
  }
}
