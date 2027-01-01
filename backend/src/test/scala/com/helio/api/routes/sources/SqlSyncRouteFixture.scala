package com.helio.api.routes.sources

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.testsupport.TwoUserRlsApiFixture
import org.apache.pekko.http.scaladsl.model.{HttpMethod, HttpMethods}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.ExecutionContext
import scala.util.{Success, Try}

/** HEL-2279: an incremental SQL source through the whole route tree over a pool that row-level security binds (`helio_app_test`, not a
 *  superuser). The source's table is in the same Postgres. */
abstract class SqlSyncRouteFixture extends TwoUserRlsApiFixture {

  private val tables = new AtomicInteger

  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository =
    new PipelineRunRepository(ctx)(ec)
  override protected def sqlUrlResolveHostFor: String => Try[Array[InetAddress]] =
    _ => Success(Array(InetAddress.getByName("127.0.0.1")))
  override protected def sqlUrlIsBlockedFor: (String, InetAddress) => Boolean = (_, _) => false

  protected def call(method: HttpMethod, path: String, user: String = userA, body: Option[JsValue] = None): (Int, String) =
    req(method, path, user, body.map(_.compactPrint)) ~> routes ~> check((status.intValue, responseAs[String]))

  protected def ok(method: HttpMethod, path: String, user: String = userA, body: Option[JsValue] = None): JsValue = {
    val (code, text) = call(method, path, user, body)
    withClue(s"$method $path: $text")(code should (be >= 200 and be < 300))
    if (text.isEmpty) JsObject.empty else text.parseJson
  }

  protected def exec(statement: String): Unit = { await(superDb.run(sqlu"#$statement")); () }

  protected def newTable(columns: String): String = {
    val name = s"orders_${tables.incrementAndGet()}"
    exec(s"CREATE TABLE $name ($columns)")
    name
  }

  protected def table(ids: Int*): String = {
    val name = newTable("id int")
    add(name, ids: _*)
    name
  }

  protected def add(name: String, ids: Int*): Unit = ids.foreach(i => exec(s"INSERT INTO $name VALUES ($i)"))

  protected def sqlConfig(query: String, extra: (String, JsValue)*): JsObject = JsObject(Map[String, JsValue](
    "dialect" -> JsString("postgresql"), "host" -> JsString("source.test"),
    "port" -> JsNumber(await(superDb.run(sql"SHOW port".as[String].head)).toInt), "database" -> JsString("postgres"),
    "user" -> JsString("postgres"), "password" -> JsString("postgres"), "query" -> JsString(query), "tlsMode" -> JsString("insecure")) ++ extra)

  protected def incremental(column: String = "id"): Seq[(String, JsValue)] =
    Seq("syncMode" -> JsString("incremental"), "cursorColumn" -> JsString(column))

  protected def createSql(config: JsObject, user: String = userA): (Int, String) =
    call(HttpMethods.POST, "/api/sources", user, Some(JsObject("name" -> JsString("orders"), "type" -> JsString("sql"), "config" -> config)))

  protected def idOf(created: String): String = created.parseJson.asJsObject.fields("source").asJsObject.fields("id").convertTo[String]

  protected def source(tableName: String, rowCap: Option[Int] = None, user: String = userA): String = {
    val config = sqlConfig(s"SELECT * FROM $tableName", incremental() ++ rowCap.map(n => "rowCap" -> JsNumber(n)): _*)
    val (code, text) = createSql(config, user)
    withClue(text)(code shouldBe 201)
    idOf(text)
  }

  protected def pipeline(sourceIds: String*): String = {
    val roots = JsArray(sourceIds.map(s => JsObject("sourceId" -> JsString(s))).toVector)
    ok(HttpMethods.POST, "/api/pipelines", userA, Some(JsObject("name" -> JsString("p"), "roots" -> roots)))
      .asJsObject.fields("id").convertTo[String]
  }

  protected def run(pipelineId: String, user: String = userA): JsObject =
    ok(HttpMethods.POST, s"/api/pipelines/$pipelineId/run", user).asJsObject

  protected def rowCount(result: JsObject): Int = result.fields("rowCount").convertTo[Int]

  /** Everything a sync changes, read past row-level security. */
  protected def state(sourceId: String): String = await(superDb.run(
    sql"""SELECT concat_ws('|',
            (SELECT COALESCE(SUM(row_count - skipped_rows), 0) FROM webhook_payloads WHERE data_source_id = $sourceId),
            (SELECT concat_ws('|', cursor_value, sync_version, last_synced_at) FROM source_row_state WHERE data_source_id = $sourceId),
            (SELECT string_agg(id::text, ',' ORDER BY seq) FROM webhook_payloads WHERE data_source_id = $sourceId))""".as[String].head))

  protected def storedCount(sourceId: String): Int = state(sourceId).takeWhile(_ != '|').toInt
}
