package com.helio.services.sources.formats

import com.helio.domain.connectors.{ConnectorDriver, ConnectorMetadata, ConnectorResolveContext, ConnectorTransport, FetchOutcome, SyncMarker}
import com.helio.domain.engine.SchemaInferenceEngine
import com.helio.testsupport.InferenceResults._
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import com.helio.services.sources.{ContentSourceSupport, CreateSourceEnvelope}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Try

/** The inputs of the stub object-storage driver below. */
final case class ObjectParseConfig(bytes: Array[Byte], objectKey: String, caps: Caps, child: ParquetChildProcess.Settings)

/** A stand-in for the GCS/S3 drivers (HEL-564/568): `inferSchema` is exactly "parse the object, infer from the rows". */
object ObjectParseDriver extends ConnectorDriver[ObjectParseConfig] {
  val metadata: ConnectorMetadata = ConnectorMetadata("object-parse-stub", "Object parse stub", supportsIncremental = false, authKind = "none", transport = ConnectorTransport.Manual, billedPerRead = false)

  def testConnection(c: ObjectParseConfig, r: ConnectorResolveContext, h: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
                     b: (String, InetAddress) => Boolean = (_, a) => ContentSourceSupport.isBlockedAddress(a))(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    Future.successful(Right(()))

  def fetch(c: ObjectParseConfig, maxRows: Int, r: ConnectorResolveContext, h: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
            b: (String, InetAddress) => Boolean = (_, a) => ContentSourceSupport.isBlockedAddress(a), m: Option[SyncMarker] = None)(implicit ec: ExecutionContext): Future[Either[String, FetchOutcome]] =
    Future.successful(ObjectFormatParser.parse(c.bytes, None, c.objectKey, c.caps).map(rows => FetchOutcome(rows.take(maxRows), truncated = rows.size > maxRows, availableRowCount = Some(rows.size.toLong))))

  def inferSchema(c: ObjectParseConfig, r: ConnectorResolveContext, h: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
                  b: (String, InetAddress) => Boolean = (_, a) => ContentSourceSupport.isBlockedAddress(a))(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
    Future.successful(ObjectFormatParser.parse(c.bytes, ObjectFormat.resolve(None, c.objectKey).getOrElse(ObjectFormat.Csv), c.caps, c.child).map(rows => SchemaInferenceEngine.inferSchemaFromRows(rows)))
}

/** HEL-578 D9: a parse failure reaches the create response unmodified as `fetchError`, never as a server error, and a good
 *  object infers the schema its rows describe. The repository is `null`, so any call to it would fail the test. */
class ObjectFormatEnvelopeSpec extends AnyWordSpec with Matchers {

  import ParquetTestSupport.{fixture, settings}

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val owner = UserId(UUID.randomUUID().toString)
  private val user  = AuthenticatedUser(owner)
  private val repo  = new DataSourceRepository(null)(ec)
  private val source = CsvSource(DataSourceId("ds-envelope"), "envelope", owner, Instant.now(), Instant.now(), CsvSourceConfig("csv/envelope.csv"))

  private def envelope(bytes: Array[Byte], key: String, caps: Caps = Caps.Default) =
    Await.result(CreateSourceEnvelope.build(ObjectParseDriver, ObjectParseConfig(bytes, key, caps, settings), source, Instant.now(), repo, user), 60.seconds)

  "the create envelope over the parse layer" should {

    "carry a malformed object's curated message as fetchError, with no schema and the repository untouched" in {
      for ((bytes, key) <- Seq(("a,b\n1,\"2\n".getBytes("UTF-8"), "x.csv"), ("[{".getBytes("UTF-8"), "x.json"), ("{oops\n".getBytes("UTF-8"), "x.ndjson"), ("junk".getBytes("UTF-8"), "x.parquet"))) {
        val r = envelope(bytes, key)
        withClue(key) {
          r.inferredSchema shouldBe None
          r.fetchError shouldBe ObjectFormatParser.parse(bytes, None, key, Caps.Default).left.toOption
          r.fetchError.get should not include "Exception"
        }
      }
    }

    "carry the limits message when a Parquet child runs out of memory (a 400 MiB value in a 13 KB file)" in {
      val r = envelope(fixture("hostile_heap_string.parquet"), "x.parquet")
      r.inferredSchema shouldBe None
      r.fetchError shouldBe Some(ObjectFormatLimits.message(ObjectFormat.Parquet, Caps.Default))
    }
  }

  "inference over parsed rows" should {
    def schemaOf(bytes: Array[Byte], key: String) =
      ObjectFormatParser.parse(bytes, ObjectFormat.resolve(None, key).toOption.get, Caps.Default, settings).map(rows => unwrap(SchemaInferenceEngine.inferSchemaFromRows(rows))).map(_.fields.map(f => (f.name, f.dataType, f.nullable)).toSet)

    "name the columns, their types and nullability for JSON, NDJSON and Parquet alike" in {
      val json   = schemaOf("""[{"id":1,"name":"a"},{"id":2,"name":null}]""".getBytes("UTF-8"), "x.json")
      val ndjson = schemaOf("{\"id\":1,\"name\":\"a\"}\n{\"id\":2,\"name\":null}\n".getBytes("UTF-8"), "x.ndjson")
      json shouldBe ndjson
      json.toOption.get.map(_._1) shouldBe Set("id", "name")
      json.toOption.get.find(_._1 == "name").get._3 shouldBe true
      json.toOption.get.find(_._1 == "id").get._3 shouldBe false
      val parquet = schemaOf(fixture("types_snappy.parquet"), "x.parquet").toOption.get
      parquet.map(_._1) should contain allOf ("name", "id", "score", "active", "tags", "addr")
      parquet.find(_._1 == "name").get._3 shouldBe true
      parquet.find(_._1 == "id").get._3 shouldBe false
    }
  }
}
