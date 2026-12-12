package com.helio.domain.connectors

import com.helio.domain.model.{DataSourceId, SqlSource, SqlSourceConfig, UserId}
import org.scalatest.matchers.should.Matchers
import spray.json._

import java.net.InetAddress
import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Success, Try}

/** HEL-534: shared fixtures for the pool specs. */
trait SqlPoolSpecSupport { self: Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected def await[T](f: Future[T]): T = Await.result(f, 20.seconds)

  // HEL-2088: every real connect is pinned to the address the resolver returns, so the fake address is loopback (never a public one).
  protected val publicAddr: InetAddress                                = InetAddress.getByAddress(Array(127.toByte, 0.toByte, 0.toByte, 1.toByte))
  protected val resolvePublic: String => Try[Array[InetAddress]]       = _ => Success(Array(publicAddr))
  protected val admitAll: (String, InetAddress) => Boolean             = (_, _) => false
  protected val PidQuery                                               = "SELECT pg_backend_pid() AS v"

  protected def source(id: String = "s1", owner: String = "u1", password: String = "pw", query: String = PidQuery, dialect: String = "postgresql"): SqlSource =
    SqlSource(DataSourceId(id), "n", UserId(owner), Instant.now(), Instant.now(),
      SqlSourceConfig(dialect, "db.example.com", 5432, "app", "reader", password, query))

  protected def read(src: SqlSource, reg: SqlPoolRegistry, isBlocked: (String, InetAddress) => Boolean = admitAll): Either[String, Seq[Map[String, JsValue]]] =
    await(SqlConnectorDriver.executePooled(src, 10, resolvePublic, isBlocked, reg))

  protected def value(res: Either[String, Seq[Map[String, JsValue]]]): String =
    res match {
      case Right(rows) => rows.head("v") match { case JsString(s) => s; case other => other.toString }
      case Left(msg)   => fail(s"expected a read, got Left($msg)")
    }

  protected def registryFor(server: FakePgJdbc.Server, bounds: SqlPoolBounds = SqlPoolBounds(), clock: () => Long = () => System.currentTimeMillis()): SqlPoolRegistry =
    new SqlPoolRegistry(bounds, clock, server.opener)
}
