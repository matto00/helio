package com.helio.infrastructure.persistence

import org.scalatest.matchers.should.Matchers

import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Shared by the helper objects that hold the sections of `FlywayNonSuperuserMigrationSpec`'s single test. */
private[persistence] trait FlywayNonSuperuserSupport extends Matchers {

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

}
