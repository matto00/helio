package com.helio.testsupport

import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineAutoRunDebounceRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpMethod, HttpMethods, Multipart, StatusCode}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}

import slick.jdbc.PostgresProfile.api._

import com.helio.infrastructure.storage.{FileSystem, ListPage}

import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.{ExecutionContext, Future}

/** A form panel on a seeded dashboard, its bound dataset and a pipeline (owned by user A) rooted on that dataset, so a
 *  submit can arm an auto-run debounce row. */
final case class FormSeed(dashboard: DashSeed, source: String, panel: String, pipeline: String)

/** HEL-1898: [[DashboardGrantFixture]] plus form panels, so a spec drives `POST /api/panels/:id/submit` (JSON, keyed and
 *  file-attached) and reads back every row a submit could change. */
abstract class DashboardFormFixture extends DashboardGrantFixture {

  override protected def autoRunDebounceRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineAutoRunDebounceRepository =
    new PipelineAutoRunDebounceRepository(ctx)

  override protected def dataSourceRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): DataSourceRepository =
    new DataSourceRepository(ctx, dashboardWriteGuard = raceGuard)(ec)

  /** Every object a request stored and removed, by storage key. */
  protected final class RecordingFileSystem extends FileSystem {
    val written = new ConcurrentLinkedQueue[String]()
    val deleted = new ConcurrentLinkedQueue[String]()
    def write(path: String, bytes: Array[Byte]): Future[Unit] = { written.add(path); Future.successful(()) }
    def read(path: String): Future[Array[Byte]]               = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                    = { deleted.add(path); Future.successful(()) }
    def exists(path: String): Future[Boolean]                 = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }
  protected val recordingFs = new RecordingFileSystem
  override protected def fileSystemFor: FileSystem = recordingFs

  private val SchemaJson =
    """[{"name":"quantity","type":"integer","required":true},{"name":"note","type":"string","required":false},{"name":"photo","type":"binary-ref","required":false}]"""
  private val FieldsJson =
    """[{"sourceField":"quantity","control":"number","required":true},{"sourceField":"note","control":"text"},{"sourceField":"photo","control":"file"}]"""

  /** A dataset and a form panel both owned by `formOwner` on `s`, plus a pipeline of user A rooted on the dataset. */
  protected def seedForm(s: DashSeed, formOwner: String): FormSeed = {
    val f = FormSeed(s, UUID.randomUUID().toString, UUID.randomUUID().toString, UUID.randomUUID().toString)
    val config = s"""{"dataSourceId":"${f.source}","fields":$FieldsJson,"submit":{"writeMode":"append"}}"""
    exec(s"""INSERT INTO data_sources (id,name,source_type,config,owner_id,created_at,updated_at,dataset_schema)
      VALUES ('${f.source}','ds','dataset','{}'::jsonb,'$formOwner',now(),now(),'$SchemaJson'::jsonb)""")
    exec(s"""INSERT INTO panels (id,dashboard_id,title,created_by,created_at,last_updated,appearance,kind,owner_id,form_config)
      VALUES ('${f.panel}','${s.dashboard}','f','u',now(),now(),'{"background":"transparent","color":"inherit","transparency":0.0}','form','$formOwner','$config'::jsonb)""")
    exec(s"INSERT INTO pipelines (id,name,owner_id,created_at,updated_at) VALUES ('${f.pipeline}','p','$userA',now(),now())")
    exec(s"INSERT INTO pipeline_roots (id,pipeline_id,data_source_id,position) VALUES ('${UUID.randomUUID()}','${f.pipeline}','${f.source}',0)")
    f
  }

  /** Every stored row a submit could change: dataset rows, stamped submit keys, the source's `updated_at`, the armed
   *  auto-run debounce row, and the audit rows of the source (audit is fire-and-forget; callers sleep first). */
  protected def formStateOf(f: FormSeed): Vector[String] =
    queryStrings(s"SELECT 'rows '||count(*) FROM dataset_rows WHERE data_source_id='${f.source}'") ++
      queryStrings(s"SELECT 'keys '||count(*) FROM dataset_rows WHERE data_source_id='${f.source}' AND submit_key IS NOT NULL") ++
      queryStrings(s"SELECT 'source '||updated_at::text FROM data_sources WHERE id='${f.source}'") ++
      queryStrings(s"SELECT 'debounce '||count(*) FROM pipeline_auto_run_debounce WHERE pipeline_id='${f.pipeline}'") ++
      queryStrings(s"SELECT 'audit '||count(*) FROM audit_events WHERE resource_id='${f.source}'")

  protected def rowCount(f: FormSeed): Int = queryStrings(s"SELECT count(*) FROM dataset_rows WHERE data_source_id='${f.source}'").head.toInt

  protected def submitJson(f: FormSeed, user: String, key: Option[String] = None, quantity: Int = 3): (StatusCode, String) = {
    val keyPart = key.fold("")(k => s""","submitKey":"$k"""")
    send(HttpMethods.POST, s"/api/panels/${f.panel}/submit", user, Some(s"""{"values":{"quantity":$quantity,"note":"n"}$keyPart}"""))
  }

  protected def submitFile(f: FormSeed, user: String): (StatusCode, String) = {
    val formData = Multipart.FormData(
      Multipart.FormData.BodyPart.Strict("values", HttpEntity(ContentTypes.`text/plain(UTF-8)`, """{"quantity":3,"note":"n"}""")),
      Multipart.FormData.BodyPart.Strict("photo", HttpEntity("bytes".getBytes("UTF-8")), Map("filename" -> "r.pdf"))
    )
    (Post(s"/api/panels/${f.panel}/submit", formData)
      .addHeader(Cookie(SessionCookies.Name -> tokenOf(user)))
      .addHeader(RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue))) ~> routes ~> check { (status, responseAs[String]) }
  }

  protected def deleteDashboard(s: DashSeed) =
    superDb.run(sqlu"DELETE FROM dashboards WHERE id=${s.dashboard}")
}

/** The three writes of HEL-1898 that run as another user, through the real routes. */
object PatchFormPaths {
  val all: Vector[WritePath] = Vector(
    WritePath("D7 PATCH dashboard", HttpMethods.PATCH, s => s"/api/dashboards/${s.dashboard}", _ => Some("""{"name":"renamed"}"""),
      _ => "Dashboard not found", _ => Vector.empty, publicRace = true),
    WritePath("D7 update alias", HttpMethods.PATCH, s => s"/api/dashboards/${s.dashboard}/update",
      _ => Some("""{"fields":["name"],"dashboard":{"name":"renamed"}}"""),
      _ => "Dashboard not found", _ => Vector.empty, publicRace = true),
    WritePath("D8 auto-layout", HttpMethods.POST, s => s"/api/dashboards/${s.dashboard}/auto-layout",
      s => Some(s"""{"items":[{"panelId":"${s.p1}","w":6,"h":4}],"breakpoint":"lg"}"""),
      _ => "Dashboard not found", _ => Vector.empty, publicRace = true)
  )
}
