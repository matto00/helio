package com.helio.api.routes

import com.helio.api.JsonProtocols
import com.helio.api.protocols.ResourceMetaResponse
import com.helio.api.protocols.dashboards.{DashboardAppearanceResponse, DashboardLayoutResponse, DashboardResponse, DuplicateDashboardResponse}
import com.helio.api.protocols.pipelines.{PipelineProposalApplyResponse, PipelineRootSummaryResponse, PipelineSummaryResponse, RunResultResponse}
import com.helio.api.protocols.proposals.CombinedProposalApplyResponse
import com.helio.api.protocols.sources._
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.charset.StandardCharsets.UTF_8

/** HEL-2215 D4, D4c, D7 (round-6 CR3): the streamed body of every response that carries a column list is BYTE-IDENTICAL to spray's own
 *  `compactPrint` of the same value (HEL-2240: create/config edit with the source's list emptied when `inferredSchema` is present), for the
 *  strict shapes (infer, refresh, create/config edit) and the two chunked apply shapes (sources[] and combined apply's nested pipeline.sources[]). The splice marker is random per response and asserted once:
 *  a source name that LOOKS like the marker stays byte-identical, and a builder with a fixed marker refuses the response rather than
 *  misplace an array. `Content-Length` is the counting pass of the same writer. */
class SchemaJsonStreamSpec extends AnyWordSpec with Matchers with JsonProtocols {

  private def field(i: Int, prefix: String = "col"): InferredFieldResponse =
    InferredFieldResponse(s"$prefix.$i", s"$prefix.$i", if (i % 3 == 0) "integer" else "string", nullable = i % 2 == 0)

  private def wide(n: Int): Vector[InferredFieldResponse] = Vector.tabulate(n)(field(_))

  /** Names with every escape class the printer handles: quote, backslash, solidus, control characters, non-ASCII, a surrogate pair, a lone surrogate. */
  private val awkward: Vector[InferredFieldResponse] = Vector(
    InferredFieldResponse("quo\"te\\back/slash", "d\u0001ctl\n\t\u001f", "string", nullable = false),
    InferredFieldResponse("中文 ☃ ж", "😀 pair", "float", nullable = true),
    InferredFieldResponse("lone \uD83D high", "lone \uDE00 low", "boolean", nullable = false),
    InferredFieldResponse("", "", "timestamp", nullable = true)
  )

  private val notice = Some("Looks paged: \"next\" link \\ seen\nline2 ☃")

  private def bytes(shell: SchemaShell, chunkSize: Int = 65536): Array[Byte] =
    new SchemaJsonStream(shell, chunkSize).chunks.foldLeft(ByteString.empty)(_ ++ _).toArray

  private def printed[T](v: T)(implicit w: JsonWriter[T]): Array[Byte] = v.toJson.compactPrint.getBytes(UTF_8)

  private val chunkSizes = Seq(1, 64, 65536)

  private def identicalStrict[T](shape: String, value: T, shell: => SchemaShell)(implicit w: JsonWriter[T]): Unit =
    chunkSizes.foreach { n =>
      withClue(s"$shape chunkSize=$n: ")(bytes(shell, n) shouldBe printed(value))
    }

  private def rest(fields: Vector[InferredFieldResponse], name: String = "s ource"): RestSourceResponse =
    RestSourceResponse("id-1", name, "2026-12-22T10:00:00Z", "2026-12-22T10:00:01Z",
      RestApiConfigPayload(connectorId = Some("c-1"), endpoint = Some("/v1/players")), tag = Some("t"), inferredSchema = fields)

  private def pipelineSummary = PipelineSummaryResponse("p-1", "pipe", Vector(PipelineRootSummaryResponse("r-1", "id-1", "src")), None, None, None)
  private def run = RunResultResponse(Vector(JsObject("a" -> JsNumber(1))), 1)
  private def applied(sources: Vector[DataSourceResponse]) = PipelineProposalApplyResponse(sources, pipelineSummary, Vector.empty, run)
  private def dashboard = DuplicateDashboardResponse(
    DashboardResponse("d-1", "dash", ResourceMetaResponse(None, "a", "b"), DashboardAppearanceResponse("x", "y"),
      DashboardLayoutResponse(Vector.empty, Vector.empty, Vector.empty, Vector.empty), "u"),
    Vector.empty
  )

  "the infer shape" should {
    "be byte-identical to compactPrint: normal, empty, awkward names, a paging notice, and a wide reply (thousands of fields)" in {
      Seq(Vector.empty[InferredFieldResponse], wide(14), awkward, wide(6000) ++ awkward).foreach { fs =>
        Seq(None, notice).foreach { n =>
          val r = InferredSchemaResponse(fs, n)
          identicalStrict(s"infer fields=${fs.size} notice=${n.isDefined}", r, SchemaShells.inferred(r))
        }
      }
    }
  }

  "the refresh shape (the source response)" should {
    "be byte-identical to compactPrint for every kind of source response" in {
      val sources: Seq[DataSourceResponse] = Seq(
        rest(awkward),
        rest(wide(5000)),
        CsvSourceResponse("id-2", "csv", "a", "b", CsvSourceConfigPayload("/p.csv"), None, wide(30)),
        SqlSourceResponse("id-3", "sql", "a", "b", SqlSourceConfigPayload("postgres", "h", 5432, "d", "u", "", "select 1"), None, wide(3)),
        StaticSourceResponse("id-4", "static", "a", "b", None, Vector.empty),
        RestSourceResponse("id-5", "warned", "a", "b", RestApiConfigPayload(), None, awkward, Some(PagingWarningResponse("r", "m \"x\"", "t")))
      )
      sources.foreach(s => identicalStrict(s"source ${s.`type`} fields=${s.inferredSchema.size}", s, SchemaShells.source(s)))
    }
  }

  /** HEL-2240: what the wire holds: the source's list is empty whenever `inferredSchema` carries the list. */
  private def onWire(r: CreateSourceResponse): CreateSourceResponse = r.inferredSchema.fold(r) { _ =>
    r.copy(source = r.source.asInstanceOf[RestSourceResponse].copy(inferredSchema = Vector.empty))
  }

  private def identicalCreate(shape: String, value: CreateSourceResponse): Unit =
    chunkSizes.foreach { n =>
      withClue(s"$shape chunkSize=$n: ")(bytes(SchemaShells.created(value), n) shouldBe printed(onWire(value)))
    }

  "the create and config-edit shape (one list on the wire)" should {
    "be byte-identical to compactPrint with the list only in inferredSchema when that is present, with and without the optional parts" in {
      val cases = Seq(
        CreateSourceResponse(rest(wide(4000) ++ awkward), Some(InferredSchemaResponse(wide(4000) ++ awkward, notice)), None, Some("will be truncated")),
        CreateSourceResponse(rest(awkward), Some(InferredSchemaResponse(awkward)), None),
        CreateSourceResponse(rest(Vector.empty), None, Some("the fetch failed: busy")),
        CreateSourceResponse(rest(wide(3)), Some(InferredSchemaResponse(Vector.empty)), None)
      )
      cases.foreach(c => identicalCreate(s"create fields=${c.source.inferredSchema.size}", c))
    }

    // GUARD: a tuning-only edit and a failed re-read answer with no `inferredSchema`, so the source's list is the only copy.
    "keep the source's list when inferredSchema is absent (guard)" in {
      val c = CreateSourceResponse(rest(wide(30) ++ awkward), None, None)
      identicalStrict("tuning-only", c, SchemaShells.created(c))
    }

    "hold each column name once" in {
      val body = new String(bytes(SchemaShells.created(CreateSourceResponse(rest(wide(200)), Some(InferredSchemaResponse(wide(200))), None))), UTF_8)
      (0 until 200).foreach { i =>
        withClue(s"col.$i: ")(body.sliding(s""""name":"col.$i"""".length).count(_ == s""""name":"col.$i"""") shouldBe 1)
      }
    }
  }

  "the two chunked apply shapes" should {
    def spliced(shell: SchemaShell, pieceChars: Int): String = RunResponseMarshalling.pieces(shell.json, pieceChars, shell.splices).mkString

    "be byte-identical to CompactPrinter(writer.write(value)) for sources[] and for combined apply's nested pipeline.sources[]" in {
      val sources = Vector[DataSourceResponse](rest(wide(2000) ++ awkward, "one"), rest(Vector.empty, "two"), rest(awkward, "three"))
      val apply   = applied(sources)
      val both    = CombinedProposalApplyResponse(apply, dashboard)
      Seq(1, 64, RunResponseMarshalling.PieceChars).foreach { n =>
        spliced(SchemaShells.applied(apply), n) shouldBe CompactPrinter(pipelineProposalApplyResponseFormat.write(apply))
        spliced(SchemaShells.combined(both), n) shouldBe CompactPrinter(combinedProposalApplyResponseFormat.write(both))
      }
    }

    "build the shell without the column lists (no tree node for them) and hold each list once in its splice" in {
      val apply = applied(Vector[DataSourceResponse](rest(wide(2000)), rest(wide(10))))
      val shell = SchemaShells.applied(apply)
      shell.arrays.map(_._2.size) shouldBe Vector(2000, 10)
      CompactPrinter(shell.json) should not include "col.1999"
    }
  }

  "the splice marker" should {
    val TokenShaped = Seq("helio-schema-0", s"${SchemaShells.TokenPrefix}0", SchemaShells.TokenPrefix, "__SCHEMA_0__", "\"fields\"")

    "be random per response: two shells of one value never share a marker" in {
      val r = InferredSchemaResponse(wide(3))
      SchemaShells.inferred(r).arrays.head._1 should not be SchemaShells.inferred(r).arrays.head._1
      SchemaShells.inferred(r).arrays.head._1 should startWith(SchemaShells.TokenPrefix)
    }

    "leave a marker-shaped source name byte-identical, in the strict and the chunked shapes" in {
      TokenShaped.foreach { n =>
        val s: DataSourceResponse = rest(wide(7), n)
        identicalStrict(s"name=$n", s, SchemaShells.source(s))
        val c = CreateSourceResponse(s, Some(InferredSchemaResponse(wide(2))), None)
        identicalCreate(s"created name=$n", c)
        val a = applied(Vector[DataSourceResponse](s))
        val shell = SchemaShells.applied(a)
        RunResponseMarshalling.pieces(shell.json, 64, shell.splices).mkString shouldBe CompactPrinter(pipelineProposalApplyResponseFormat.write(a))
      }
    }

    "refuse the response, never misplace an array, when a user string equals the marker (a fixed-marker builder with a colliding name)" in {
      val fixed = new SchemaShellBuilder(() => "helio-schema-fixed")
      val s     = rest(wide(7), "helio-schema-fixed")
      an[IllegalStateException] should be thrownBy new SchemaJsonStream(fixed.source(s)).chunks.toVector
      an[IllegalStateException] should be thrownBy fixed.applied(applied(Vector[DataSourceResponse](s)))
      // the same colliding name under a random marker is simply a name
      bytes(SchemaShells.source(s)) shouldBe printed(s: DataSourceResponse)
    }

    "refuse a response whose marker is missing from the printed shell" in {
      val broken = SchemaShell(JsObject("fields" -> JsArray.empty), Vector("helio-schema-absent" -> SchemaShells.inferredList(wide(2))))
      an[IllegalStateException] should be thrownBy new SchemaJsonStream(broken).chunks.toVector
    }
  }

  "Content-Length" should {
    "equal the body length for every strict shape, from a counting pass that keeps no bytes" in {
      val shells = Seq(
        SchemaShells.inferred(InferredSchemaResponse(wide(6000) ++ awkward, notice)),
        SchemaShells.source(rest(awkward)),
        SchemaShells.created(CreateSourceResponse(rest(wide(100)), Some(InferredSchemaResponse(wide(100))), None))
      )
      shells.foreach(s => new SchemaJsonStream(s).contentLength shouldBe bytes(s).length.toLong)
    }
  }

  "the chunks" should {
    "be about the chunk size, lazy, and end exactly at the last byte" in {
      val shell  = SchemaShells.inferred(InferredSchemaResponse(wide(20000)))
      val stream = new SchemaJsonStream(shell, 65536)
      val sizes  = stream.chunks.map(_.length).toVector
      sizes.size should be > 5
      sizes.init.foreach(_ should be >= 65536)
      sizes.foreach(_ should be < 65536 + 512)
      sizes.map(_.toLong).sum shouldBe stream.contentLength
    }
  }
}
