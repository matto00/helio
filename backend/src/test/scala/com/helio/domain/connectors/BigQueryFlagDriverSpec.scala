package com.helio.domain.connectors

import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{BigQuerySourceConfig, UserId}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.Success

/** HEL-2252: the `bigquerySource` gate of the driver. Every public read method, in query and table mode, asks it before the key is loaded, a token is
 *  asked for or a request is sent. The API is the loopback stub and the key and token are test stubs, so nothing can leave the machine. */
class BigQueryFlagDriverSpec extends AnyWordSpec with Matchers with BigQueryStub {

  private val keyLoads   = new AtomicInteger(0)
  private val tokenCalls = new AtomicInteger(0)

  private def driver(gate: UserId => Future[Option[Boolean]]): BigQueryConnectorDriver =
    new BigQueryConnectorDriver(null, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, ownerGate = gate)(bqSystem) {
      override protected def apiBase: String = apiBaseUrl
      override protected def loadKey(config: BigQuerySourceConfig, ownerId: UserId): Future[Either[String, ServiceAccountKey]] = {
        keyLoads.incrementAndGet()
        Future.successful(ServiceAccountKey.parse(validKeyJson))
      }
      override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = {
        tokenCalls.incrementAndGet()
        Future.successful(Right("test-token"))
      }
    }

  private val queryMode = cfg()
  private val tableMode = cfg(query = None, dataset = Some("ds"), table = Some("t"))
  private val owned     = ConnectorResolveContext.Owned(caller)

  private def draftKey(): Future[Either[String, ServiceAccountKey]] = {
    keyLoads.incrementAndGet()
    Future.successful(ServiceAccountKey.parse(validKeyJson))
  }

  /** Every public method that reads, by name. */
  private def reads(d: BigQueryConnectorDriver, c: BigQuerySourceConfig): Seq[(String, () => Future[Either[String, Any]])] = Seq(
    "testConnection"     -> (() => d.testConnection(c, owned)),
    "testWithKey"        -> (() => d.testWithKey(c, () => draftKey(), caller.id)),
    "inferSchema"        -> (() => d.inferSchema(c, owned)),
    "inferSchemaWithKey" -> (() => d.inferSchemaWithKey(c, () => draftKey(), caller.id)),
    "inferSchemaFor"     -> (() => d.inferSchemaFor(c, caller.id)),
    "fetch"              -> (() => d.fetch(c, 10, owned)),
    "fetchInUnit"        -> (() => d.fetchInUnit(c, 10, caller.id, null))
  )

  private def clear(): Unit = {
    seen.clear(); keyLoads.set(0); tokenCalls.set(0)
    script = s =>
      if (s.isDryRun) dryRun(Some("SELECT"), 10)
      else if (s.path.endsWith("/data")) jsonOk(s"""{"rows":${rowsOf(rowOf(Some("a")))},"totalRows":"1"}""")
      else if (s.method == "GET") jsonOk(s"""{"type":"TABLE","schema":${schemaOf(field("a", "STRING"))}}""")
      else jsonOk(s"""{"jobComplete":true,"jobReference":{"jobId":"j1"},"schema":${schemaOf(field("a", "STRING"))},"rows":${rowsOf(rowOf(Some("a")))},"totalRows":"1"}""")
  }

  private def refusedWith(gate: UserId => Future[Option[Boolean]], message: String): Unit =
    for ((mode, config) <- Seq("query" -> queryMode, "table" -> tableMode)) {
      val d = driver(gate)
      for ((name, read) <- reads(d, config)) {
        clear()
        withClue(s"$name in $mode mode: ") {
          Await.result(read(), 30.seconds) shouldBe Left(message)
          seenList shouldBe empty
          keyLoads.get shouldBe 0
          tokenCalls.get shouldBe 0
        }
      }
    }

  "a BigQuery read with the flag off for the owner" should {
    "answer the turned-off message from every public method, with no key load, no token and no request" in {
      refusedWith(_ => Future.successful(Some(false)), FeatureFlags.BigQuerySourceOffMessage)
    }

    "ask the gate about the owner (or the caller of a draft)" in {
      var asked = Vector.empty[UserId]
      clear()
      val d = driver { id => asked :+= id; Future.successful(Some(false)) }
      reads(d, queryMode).foreach { case (_, read) => Await.result(read(), 30.seconds) }
      asked should have size 7
      asked.toSet shouldBe Set(caller.id)
    }
  }

  "a BigQuery read whose answer is unknown" should {
    "be refused when the gate has no answer" in {
      refusedWith(_ => Future.successful(None), BigQueryConnectorDriver.UnavailableMessage)
    }

    "be refused when the lookup fails" in {
      refusedWith(_ => Future.failed(new RuntimeException("tier lookup is down")), "BigQuery read failed")
    }

    "be refused by a driver built with no gate (fail closed)" in {
      val d = new BigQueryConnectorDriver(null, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)(bqSystem) {
        override protected def apiBase: String = apiBaseUrl
        override protected def loadKey(config: BigQuerySourceConfig, ownerId: UserId): Future[Either[String, ServiceAccountKey]] = draftKey()
        override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
      }
      clear()
      Await.result(d.fetchInUnit(queryMode, 10, caller.id, null), 30.seconds) shouldBe Left(BigQueryConnectorDriver.UnavailableMessage)
      keyLoads.get shouldBe 0
      seenList shouldBe empty
    }
  }

  "a BigQuery read with the flag on (the control)" should {
    "read through the stub from every public method, in both modes" in {
      for ((mode, config) <- Seq("query" -> queryMode, "table" -> tableMode)) {
        val d = driver(flagOn)
        for ((name, read) <- reads(d, config)) {
          clear()
          withClue(s"$name in $mode mode: ") {
            Await.result(read(), 30.seconds).isRight shouldBe true
            seenList should not be empty
          }
        }
      }
    }
  }
}
