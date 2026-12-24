package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{BigQuerySourceConfig, UserId}
import org.apache.pekko.http.scaladsl.model.{HttpResponse, StatusCodes}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.Success

/** A BigQuery result whose column names, or the sub-field names of a record at any depth, share one hash code is refused as a read limit
 *  before any row is built (hashed maps of such names are quadratic, and the query's author picks the names). The column count is not bounded. */
class BigQuerySameHashSpec extends AnyWordSpec with Matchers with BigQueryStub {

  private class TestDriver extends BigQueryConnectorDriver(null, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, 30.seconds, ownerGate = flagOn)(bqSystem) {
    override protected def apiBase: String = apiBaseUrl
    override protected def loadKey(config: BigQuerySourceConfig, ownerId: UserId): Future[Either[String, ServiceAccountKey]] =
      Future.successful(ServiceAccountKey.parse(validKeyJson))
    override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
  }

  /** `n` different names with one hash code: every mix of `Aa` and `BB` (the two strings hash alike), taken in order. */
  private def colliding(n: Int): Seq[String] =
    (0 until 16).map(i => (0 until 4).map(b => if (((i >> b) & 1) == 0) "Aa" else "BB").mkString).take(n)

  private def script(schema: String, rows: String): Seen => HttpResponse = s =>
    if (s.method == "POST" && s.isDryRun) dryRun(Some("SELECT"), 10)
    else if (s.method == "POST") jsonOk(s"""{"jobComplete":true,"jobReference":{"projectId":"my-project","jobId":"j1","location":"EU"},"schema":$schema,"rows":$rows,"totalRows":"1"}""")
    else HttpResponse(StatusCodes.NotFound)

  private def serve(schema: String, rows: String): Unit = { seen.clear(); this.script = script(schema, rows) }

  private def fetch(maxRows: Int = 100) = Await.result(new TestDriver().fetch(cfg(), maxRows, ConnectorResolveContext.Owned(caller)), 20.seconds)
  private def infer()                   = Await.result(new TestDriver().inferSchema(cfg(), ConnectorResolveContext.Owned(caller)), 20.seconds)

  private def flat(names: Seq[String]): (String, String) =
    (schemaOf(names.map(field(_, "STRING")): _*), rowsOf(rowOf(names.map(n => Some(s"v-$n")): _*)))

  /** A record `outer` holding a record `inner` that holds `names`. */
  private def nested(names: Seq[String]): (String, String) = {
    val inner = s"""{"name":"inner","type":"RECORD","mode":"NULLABLE","fields":[${names.map(field(_, "STRING")).mkString(",")}]}"""
    val outer = s"""{"name":"outer","type":"RECORD","mode":"NULLABLE","fields":[$inner]}"""
    val cells = names.map(n => s"""{"v":"v-$n"}""").mkString(",")
    (schemaOf(outer), rowsOf(s"""{"f":[{"v":{"f":[{"v":{"f":[$cells]}}]}}]}"""))
  }

  private def refused(r: Either[String, _]): Unit = {
    r.isLeft shouldBe true
    val message = r.left.toOption.get
    SourceReadLimits.isLimitError(message) shouldBe true
    colliding(16).foreach(n => message should not include n)
  }

  "a BigQuery read with names that share one hash code" should {
    "refuse nine column names in fetch and in inference" in {
      colliding(9).map(_.hashCode).distinct should have size 1
      val (schema, rows) = flat(colliding(9))
      serve(schema, rows)
      refused(fetch())
      refused(infer())
    }

    "refuse nine sub-field names of a record inside a record" in {
      val (schema, rows) = nested(colliding(9))
      serve(schema, rows)
      refused(fetch())
      refused(infer())
    }

    "read eight such column names, and eight such sub-field names (the boundary: guard)" in {
      val (schema, rows) = flat(colliding(8))
      serve(schema, rows)
      fetch().toOption.get.rows.head.asJsObject.fields.keys.toVector shouldBe colliding(8).toVector
      infer().isRight shouldBe true
      val (nestedSchema, nestedRows) = nested(colliding(8))
      serve(nestedSchema, nestedRows)
      fetch().isRight shouldBe true
    }

    "read a result of 10,000 ordinary columns in the result's order (no column bound: guard)" in {
      val names          = (1 to 10000).map(i => s"c$i")
      val (schema, rows) = flat(names)
      serve(schema, rows)
      fetch().toOption.get.rows.head.asJsObject.fields.keys.toVector shouldBe names.toVector
    }
  }
}
