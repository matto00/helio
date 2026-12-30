package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceRequest, RestApiConfigPayload}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.model._
import com.helio.testkit.HelioRouteTest
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.Future

/** HEL-2285: the preview of a `rest_api` source has the columns, in the order, that schema detection finds in the same reply and a run reads, through
 *  the real service over an in-memory reply. */
class RestPreviewColumnsSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with SourceServiceSupport {

  private val Columns = Vector("Zip", "a10", "a2", "address.city", "address.zip", "age", "id")

  /** `address.zip` starts in the eleventh row. */
  private def nested(i: Int): JsValue = {
    val zip = if (i > 10) s""","zip":"0150"""" else ""
    s"""{"id":$i,"age":30,"a2":"x","a10":"y","Zip":"z","address":{"city":"Oslo"$zip}}""".parseJson
  }

  private case class Source(svc: SourceService, driver: RestApiConnectorDriver, requests: AtomicInteger, id: DataSourceId, schema: Vector[String]) {
    def preview(): Vector[JsValue] = await(svc.preview(id, user)).fold(err => fail(s"preview failed: ${err.message}"), _.rows)

    /** The names over all the rows a run reads, not the sample its reply holds. */
    def runColumns(): Set[String] = run()._1.flatMap(_.keySet).toSet

    def run() = {
      val engine = new InProcessPipelineEngine(fileSystem = null, connector = driver)
      val source = await(dataSourceRepo.findByIdInternal(id)).getOrElse(fail("no source"))
      await(engine.loadRowsWithStats(source, dataSourceRepo))
    }
  }

  private def sourceOver(name: String, reply: JsValue, config: RestApiConfigPayload = restConfigPayload): Source = {
    cleanDb()
    val requests = new AtomicInteger
    val driver   = new RestApiConnectorDriver(fetchOverride = Some(_ => Future.successful { requests.incrementAndGet(); Right(reply) }))
    val svc      = service(driver)
    val created  = await(svc.createRest(CreateSourceRequest(name, DataSourceKind.RestApi, config, None), user))
      .fold(err => fail(s"createRest failed: $err"), identity)
    val schema = created.inferredSchema.getOrElse(fail("expected an inferred schema")).fields.map(_.name).toVector
    Source(svc, driver, requests, DataSourceId(created.source.id), schema)
  }

  private def keys(row: JsValue): Vector[String] = row.asJsObject.fields.keys.toVector

  "the preview of a REST source" should {

    "have the columns of the schema and of a run, in order, when one starts after the shown rows, from one request" in {
      val source = sourceOver("late", JsArray((1 to 12).map(nested).toVector))
      val before = source.requests.get()
      val shown  = source.preview()

      source.requests.get() - before shouldBe 1
      source.schema shouldBe Columns
      source.runColumns() shouldBe Columns.toSet
      shown should have size 10
      keys(shown.head) shouldBe Columns
      shown.head.asJsObject.fields("address.zip") shouldBe JsNull
      shown.head.asJsObject.fields("address.city") shouldBe JsString("Oslo")
      // Only the first row is given the nulls; every other row keeps the same order over its own keys.
      shown.tail.foreach(keys(_) shouldBe Columns.filterNot(_ == "address.zip"))
    }

    "keep a map as one column holding its JSON text" in {
      val rows = (1 to 10).map(i => s"""{"id":$i,"m":{"a":1,"b":2}}""") ++ (11 to 100).map(i => s"""{"id":$i,"m":{"k$i":1}}""")
      val source = sourceOver("map", JsArray(rows.map(_.parseJson).toVector))
      val shown  = source.preview()

      source.schema shouldBe Vector("id", "m")
      shown.head.asJsObject.fields("m") shouldBe JsString("""{"a":1,"b":2}""")
      shown.flatMap(_.asJsObject.fields.values).collect { case o: JsObject => o } shouldBe empty
    }

    "keep an element that is not an object where it is, and give the nulls to the first object" in {
      val source = sourceOver("scalars", JsArray((JsNumber(7) +: (1 to 12).map(nested)).toVector))
      val shown  = source.preview()

      shown should have size 10
      shown.head shouldBe JsNumber(7)
      keys(shown(1)) shouldBe Columns
      keys(shown(2)) shouldBe Columns.filterNot(_ == "address.zip")
    }

    "add no column when no shown element is an object" in {
      val source = sourceOver("all-scalars", JsArray((Vector.fill[JsValue](10)(JsNumber(7)) :+ nested(11))))
      source.preview() shouldBe Vector.fill(10)(JsNumber(7))
    }

    // Guards (HEL-2329): a run counts a null item as a row and the preview answers it, so neither may drop it.
    Seq[(String, String, Vector[Map[String, Any]])](
      ("among objects", """[{"id":1},null,{"id":3}]""", Vector(Map("id" -> 1.0), Map("value" -> null), Map("id" -> 3.0))),
      ("among plain values", "[1,null,2]", Vector(Map("value" -> 1.0), Map("value" -> null), Map("value" -> 2.0))),
      ("alone", "[null,null]", Vector(Map("value" -> null), Map("value" -> null)))
    ).foreach { case (name, reply, rows) =>
      s"count a null item $name as a row, as a run does" in {
        val source        = sourceOver("nulls", reply.parseJson)
        val (ran, stats) = source.run()

        ran shouldBe rows
        stats.availableRowCount shouldBe Some(rows.size.toLong)
        source.preview() should have size rows.size.toLong
        source.preview()(1) shouldBe JsNull
      }
    }

    "have the columns of a header row, a blank cell being null" in {
      val reply  = """{"values":[["id","a2","a10","Zip","age"],[1,"x","y","z",""],[2,"x","y","z",30]]}""".parseJson
      val config = restConfigPayload.copy(rootSelector = Some("values"), rowShape = Some("header_row"))
      val source = sourceOver("sheet", reply, config)
      val shown  = source.preview()

      source.schema shouldBe Vector("Zip", "a10", "a2", "age", "id")
      source.runColumns() shouldBe source.schema.toSet
      shown should have size 2
      shown.foreach(keys(_) shouldBe source.schema)
      shown.head.asJsObject.fields("age") shouldBe JsNull
    }
  }
}
