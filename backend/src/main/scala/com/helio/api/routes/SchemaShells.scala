package com.helio.api.routes

import com.helio.api.JsonProtocols
import com.helio.api.protocols.pipelines.PipelineProposalApplyResponse
import com.helio.api.protocols.proposals.CombinedProposalApplyResponse
import com.helio.api.protocols.sources._
import spray.json._

import java.util.UUID

/** HEL-2215 D4: a response that carries column lists, as a SMALL shell plus the lists. `json` is the response written by its own format with every
 *  column-list array replaced by a placeholder string (a random per-response marker); `arrays` pairs each marker with the list it stands for.
 *  The writers ([[SchemaJsonStream]] for the strict routes, `RunResponseMarshalling.pieces` for the chunked apply routes) put each list back,
 *  element by element, with the real element format, so no tree node, String or byte array for a column list ever exists. */
final case class SchemaShell(json: JsValue, arrays: Vector[(String, SchemaList)]) {

  /** The element-by-element text of every list, by marker, for the chunked writer. */
  def splices: Map[String, () => Iterator[String]] =
    arrays.map { case (marker, list) => marker -> (() => list.elements) }.toMap

  /** Fails the response (never misplaces a list) unless every marker occurs exactly once as a string in the shell: a user string equal to the
   *  marker would otherwise be taken for the placeholder (round-6 CR3). */
  def checked: SchemaShell = {
    arrays.foreach { case (marker, _) =>
      val n = SchemaShell.occurrences(json, marker)
      if (n != 1) throw new IllegalStateException(s"the schema placeholder occurs $n times in the response shell, expected once")
    }
    this
  }
}

object SchemaShell {
  val TokenPrefix: String = "helio-schema-"

  private[routes] def occurrences(v: JsValue, marker: String): Int = v match {
    case JsString(s)     => if (s == marker) 1 else 0
    case JsArray(es)     => es.iterator.map(occurrences(_, marker)).sum
    case JsObject(props) => props.iterator.map { case (k, x) => (if (k == marker) 1 else 0) + occurrences(x, marker) }.sum
    case _               => 0
  }
}

/** The shell of every response shape that carries a column list (D4, D4c): infer, refresh, create and config edit (one list), and the two apply bodies.
 *  `newToken` makes the per-response marker; the default is random, a spec injects a fixed one to prove the once-check. */
class SchemaShellBuilder(newToken: () => String) extends JsonProtocols {

  private val none = Vector.empty[InferredFieldResponse]

  /** A list of a source's own response elements. */
  def inferredList(list: Vector[InferredFieldResponse]): SchemaList =
    SchemaList(list, "inferred")(() => list.iterator)(elementJson)

  /** A fresh marker for one list of a response. */
  protected[routes] def token(): String = newToken()

  /** `o` with `key`'s value replaced by the marker string, keeping every other member and the member order. */
  protected[routes] def mark(o: JsValue, key: String, marker: String): JsObject = {
    val obj = o.asJsObject
    require(obj.fields.contains(key), s"the shell has no member $key")
    JsObject(obj.fields.updated(key, JsString(marker))) // `updated` keeps the map's own kind and position (a sorted map stays sorted)
  }

  protected[routes] def update(o: JsValue, key: String)(f: JsValue => JsValue): JsObject = {
    val obj = o.asJsObject
    require(obj.fields.contains(key), s"the shell has no member $key")
    JsObject(obj.fields.updated(key, f(obj.fields(key))))
  }

  private def withSchema(r: DataSourceResponse, v: Vector[InferredFieldResponse]): DataSourceResponse = r match {
    case x: CsvSourceResponse      => x.copy(inferredSchema = v)
    case x: RestSourceResponse     => x.copy(inferredSchema = v)
    case x: SqlSourceResponse      => x.copy(inferredSchema = v)
    case x: BigQuerySourceResponse => x.copy(inferredSchema = v)
    case x: GcsSourceResponse      => x.copy(inferredSchema = v)
    case x: S3SourceResponse       => x.copy(inferredSchema = v)
    case x: WebhookSourceResponse  => x.copy(inferredSchema = v)
    case x: TwitchSourceResponse   => x.copy(inferredSchema = v)
    case x: SnowflakeSourceResponse => x.copy(inferredSchema = v)
    case x: StaticSourceResponse   => x.copy(inferredSchema = v)
    case x: TextSourceResponse     => x.copy(inferredSchema = v)
    case x: PdfSourceResponse      => x.copy(inferredSchema = v)
    case x: ImageSourceResponse    => x.copy(inferredSchema = v)
  }

  /** `POST /api/sources/infer`. */
  def inferred(r: InferredSchemaResponse): SchemaShell = {
    val t = newToken()
    SchemaShell(mark(inferredSchemaResponseFormat.write(r.copy(fields = none)), "fields", t), Vector(t -> inferredList(r.fields))).checked
  }

  /** `POST /api/sources/:id/refresh`: the source response. */
  def source(r: DataSourceResponse): SchemaShell = {
    val t = newToken()
    SchemaShell(mark(dataSourceResponseFormat.write(withSchema(r, none)), "inferredSchema", t), Vector(t -> inferredList(r.inferredSchema))).checked
  }

  /** `POST /api/sources` and a config edit. HEL-2240: the list goes out once, in `inferredSchema.fields` with `source.inferredSchema` `[]`, or in
   *  `source.inferredSchema` when there is no `inferredSchema`. Done here, not in the service: apply reads the envelope's source in process. */
  def created(r: CreateSourceResponse): SchemaShell = {
    val stripped = r.copy(source = withSchema(r.source, none), inferredSchema = r.inferredSchema.map(_.copy(fields = none)))
    val shell    = createSourceResponseFormat.write(stripped)
    val t        = newToken()
    val (json, list) = r.inferredSchema match {
      case Some(envelope) => update(shell, "inferredSchema")(mark(_, "fields", t)) -> envelope.fields
      case None           => update(shell, "source")(mark(_, "inferredSchema", t)) -> r.source.inferredSchema
    }
    SchemaShell(json, Vector(t -> inferredList(list))).checked
  }

  /** The `sources[]` of an apply body: each source's `inferredSchema` array becomes a marker; returns the arrays in order. */
  private def applyShell(r: PipelineProposalApplyResponse): (JsObject, Vector[(String, SchemaList)]) = {
    val markers  = r.sources.map(s => newToken() -> inferredList(s.inferredSchema))
    val stripped = r.copy(sources = r.sources.map(withSchema(_, none)))
    val json = update(pipelineProposalApplyResponseFormat.write(stripped), "sources") {
      case JsArray(elements) => JsArray(elements.zip(markers).map { case (e, (t, _)) => mark(e, "inferredSchema", t) })
      case other             => other
    }
    (json, markers)
  }

  /** `POST /api/pipelines/apply-proposal` (chunked, D4c). */
  def applied(r: PipelineProposalApplyResponse): SchemaShell = {
    val (json, arrays) = applyShell(r)
    SchemaShell(json, arrays).checked
  }

  /** `POST /api/proposals/apply` (chunked): the nested `pipeline.sources[].inferredSchema`. */
  def combined(r: CombinedProposalApplyResponse): SchemaShell = {
    val (pipeline, arrays) = applyShell(r.pipeline)
    val whole = combinedProposalApplyResponseFormat.write(r.copy(pipeline = r.pipeline.copy(sources = Vector.empty)))
    SchemaShell(update(whole, "pipeline")(_ => pipeline), arrays).checked
  }

  /** The compact JSON of one element: the real format, so escaping and key order are spray's own. */
  def elementJson(e: InferredFieldResponse): String = CompactPrinter(inferredFieldResponseFormat.write(e))
}

object SchemaShells extends SchemaShellBuilder(() => SchemaShell.TokenPrefix + UUID.randomUUID().toString.replace("-", "")) {

  /** Every marker starts with this; a spec uses it to put a marker-shaped string in a source name. */
  val TokenPrefix: String = SchemaShell.TokenPrefix
}
