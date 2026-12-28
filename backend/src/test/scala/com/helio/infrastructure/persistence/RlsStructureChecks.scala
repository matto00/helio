package com.helio.infrastructure.persistence

import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** The catalog checks of `RlsPolicyGuardSpec`, shared by its main per-table loop AND its non-vacuousness probe test (D3), so a future
 *  weakening of one cannot drift from the other: the probe must exercise the exact code path the spec ships, not a copy of it. */
trait RlsStructureChecks {

  protected def run[T](action: DBIO[T])(implicit database: JdbcBackend.Database): T =
    Await.result(database.run(action), 10.seconds)

  protected def checkRowSecurity(tableName: String)(implicit database: JdbcBackend.Database): Either[String, Unit] = {
    val result = run(
      sql"""SELECT relrowsecurity FROM pg_class WHERE relname = $tableName AND relkind = 'r'"""
        .as[Boolean]
        .headOption
    )
    if (result == Some(true)) Right(())
    else Left(s"Table '$tableName' not found or relrowsecurity is false")
  }

  protected def checkForceRowSecurity(
      tableName: String
  )(implicit database: JdbcBackend.Database): Either[String, Unit] = {
    val result = run(
      sql"""SELECT relforcerowsecurity FROM pg_class WHERE relname = $tableName AND relkind = 'r'"""
        .as[Boolean]
        .headOption
    )
    if (result == Some(true)) Right(())
    else Left(s"Table '$tableName' not found or relforcerowsecurity is false")
  }

  protected def checkPolicies(tableName: String, expectedPolicyNames: Option[Set[String]])(implicit
      database: JdbcBackend.Database
  ): Either[String, Unit] = expectedPolicyNames match {
    case None =>
      val count = run(
        sql"""SELECT COUNT(*) FROM pg_policies WHERE tablename = $tableName""".as[Int].head
      )
      if (count > 0) Right(()) else Left(s"Table '$tableName' has no policies")
    case Some(expected) =>
      val actual = run(
        sql"""SELECT policyname FROM pg_policies WHERE tablename = $tableName""".as[String]
      ).toSet
      if (actual == expected) Right(())
      else Left(s"Table '$tableName' expected policies $expected but found $actual")
  }
}
