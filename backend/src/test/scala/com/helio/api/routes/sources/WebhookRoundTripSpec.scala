package com.helio.api.routes.sources

import com.helio.domain.engine.RunLimits
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.services.pipelines.PipelineRunGuardConfig
import com.helio.services.ratelimit.RateLimitConfig
import com.helio.testsupport.WebhookIngestFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import spray.json._

import scala.concurrent.ExecutionContext
import scala.util.Random

/** HEL-604: a delivery answered 200 can always be read back. Every case goes over HTTP: the delivery, then a preview and a pipeline run,
 *  which load the stored text through the engine. */
class WebhookRoundTripSpec extends WebhookIngestFixture {

  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository = new PipelineRunRepository(ctx)(ec)
  // Every case previews and runs: neither the general budget nor the source-fetch one is what is under test.
  override protected def rateLimitConfig: RateLimitConfig = RateLimitConfig(100000, 60)
  override protected def pipelineRunGuardConfig: PipelineRunGuardConfig =
    PipelineRunGuardConfig.fromEnv().copy(sourceFetchRateLimitPerWindow = 100000)

  /** A source and a pipeline rooted on it. */
  private final case class Target(id: String, token: String, pipeline: String)

  private def target(): Target = {
    val (id, token) = newHook()
    val body        = JsObject("name" -> JsString("p"), "roots" -> JsArray(JsObject("sourceId" -> JsString(id)))).compactPrint
    val reply       = send(req(HttpMethods.POST, "/api/pipelines", userA, Some(body)))
    assert(reply.status == 201, s"pipeline create answered ${reply.status}: ${reply.body}")
    Target(id, token, reply.json.fields("id").asInstanceOf[JsString].value)
  }

  /** The rows a preview and a run answer. Responses may hold long numbers inside strings only, so the default parser reads them. */
  private def readBack(t: Target, clue: String): Vector[(String, Vector[Map[String, JsValue]])] =
    Vector(
      "preview" -> send(req(HttpMethods.GET, s"/api/sources/${t.id}/preview", userA)),
      "run"     -> send(req(HttpMethods.POST, s"/api/pipelines/${t.pipeline}/run", userA))
    ).map { case (how, reply) =>
      withClue(s"$clue: $how ${reply.body.take(300)}: ")(reply.status shouldBe 200)
      how -> reply.json.fields("rows").asInstanceOf[JsArray].elements.map(_.asJsObject.fields)
    }

  // ---- what the delivered body says ----------------------------------------------------------------------------------------------

  private def flatten(prefix: String, value: JsValue): Vector[(String, JsValue)] = value match {
    case JsObject(fields) => fields.toVector.flatMap { case (k, v) => flatten(if (prefix.isEmpty) k else s"$prefix.$k", v) }
    case leaf             => Vector(prefix -> leaf)
  }

  /** A stored cell against the delivered value. A number is a double on every read; one past a double's range reads as null, the same
   *  conversion a REST source's rows get. An array is a cell of JSON text. */
  private def same(expected: Option[JsValue], got: Option[JsValue]): Boolean = (expected.filter(_ != JsNull), got.filter(_ != JsNull)) match {
    case (Some(JsNumber(e)), g) if e.toDouble.isInfinite => g.isEmpty
    case (Some(JsNumber(e)), Some(JsNumber(g)))          => g.toDouble == e.toDouble
    case (Some(e: JsArray), Some(JsString(text)))        => JsonParser(ParserInput(text), JsonParserSettings.default.withMaxNumberCharacters(1000)) == e
    case (e, g)                                          => e == g
  }

  private def assertReadBack(t: Target, body: String, clue: String): Unit = {
    val delivered = JsonParser(body).asInstanceOf[JsArray].elements.map(row => flatten("", row).toMap)
    for ((how, rows) <- readBack(t, clue)) {
      withClue(s"$clue: $how row count: ")(rows should have size delivered.size.toLong)
      for (((expected, got), n) <- delivered.zip(rows).zipWithIndex; column <- expected.keySet ++ got.keySet)
        withClue(s"$clue: $how row $n column ${JsString(column).compactPrint}, sent ${expected.get(column).map(_.compactPrint.take(120))}, read ${got.get(column).map(_.compactPrint.take(120))}: ")(
          same(expected.get(column), got.get(column)) shouldBe true
        )
    }
  }

  // ---- the three reported cases ------------------------------------------------------------------------------------------------

  private val digits95 = "1" * 95

  "a number that is stored longer than it was sent" should {
    for ((name, body) <- Vector(
        "a large exponent" -> s"""[{"v":${digits95}e9}]""",
        "a negative exponent" -> s"""[{"v":${digits95}e-99}]""",
        "one nested in an array in an object, beside a good row" -> s"""[{"o":{"a":[1,${digits95}e9]}},{"o":{"a":[2]}}]"""
      )) s"be read back by a preview and a run: $name" in {
      val t = target()
      post(t.id, t.token, """[{"keep":1}]""").status shouldBe 200
      val reply = post(t.id, t.token, body)
      withClue(reply.body)(reply.status shouldBe 200)
      assertReadBack(t, body, name)
    }
  }

  // ---- the generated round trip ----------------------------------------------------------------------------------------------

  private val Seed       = 604L
  private val Deliveries = 72

  private def pick[A](rng: Random, from: Seq[A]): A = from(rng.nextInt(from.size))

  private def digits(rng: Random, n: Int): String = (1 + rng.nextInt(9)).toString + Vector.fill(n - 1)(rng.nextInt(10)).mkString

  private def number(rng: Random): String = {
    val sign = if (rng.nextBoolean()) "-" else ""
    rng.nextInt(8) match {
      case 0 => sign + digits(rng, 1 + rng.nextInt(99))
      case 1 => val whole = 1 + rng.nextInt(50); sign + digits(rng, whole) + "." + digits(rng, 1 + rng.nextInt(48))
      case 2 => sign + digits(rng, 1 + rng.nextInt(95)) + "e" + pick(rng, Seq("", "+", "-")) + (1 + rng.nextInt(99))
      case 3 => sign + digits(rng, 1 + rng.nextInt(20)) + "E" + pick(rng, Seq("", "-")) + (200 + rng.nextInt(800))
      case 4 => pick(rng, Seq("-0", "-0.0", "0e-999", "1e400", "-1e400", "1e-400", "1e999999999", "1e-999999999"))
      case 5 => sign + "0." + "0" * rng.nextInt(40) + digits(rng, 1 + rng.nextInt(40))
      case 6 => if (rng.nextInt(6) == 0) pick(rng, Seq("11e2147483647", "1" * 101)) else sign + digits(rng, 90 + rng.nextInt(8)) + "e" + rng.nextInt(9)
      case _ => sign + rng.nextInt(1000).toString
    }
  }

  /** The inside of a JSON string, as a sender writes it. */
  private def text(rng: Random): String =
    if (rng.nextInt(40) == 0) pick(rng, Seq("x\\u0000", "y\\uffff", "\\ud800", "z\\udc00z"))
    else Vector.fill(rng.nextInt(4))(pick(rng, Seq("a", "é", "\\n", "\\t", "\\\"", "\\\\", "\\/", "\\ud83d\\ude00", "\\u0041", " ", "1e9", "2026-01-02"))).mkString

  private def scalar(rng: Random): String = rng.nextInt(8) match {
    case 0     => "\"" + text(rng) + "\""
    case 1     => pick(rng, Seq("true", "false", "null"))
    case _     => number(rng)
  }

  private def value(rng: Random): String = rng.nextInt(8) match {
    case 0 => s"""{"k1":${scalar(rng)},"k2":{"k3":${scalar(rng)}}}"""
    case 1 => "[" + Vector.fill(1 + rng.nextInt(3))(scalar(rng)).mkString(",") + "]"
    case _ => scalar(rng)
  }

  private def name(rng: Random, column: Int): String =
    if (rng.nextInt(60) == 0) pick(rng, Seq("x\\u0000", "y\\uffff", "z\\udc00"))
    else pick(rng, Seq("n", "n 1", "é", "\\u0041b", "q\\\"", "back\\\\", "\\ud83d\\ude00")) + column

  /** A row near or past the widest a run takes: one long string, or many fields under one long name (which each flattened name repeats). */
  private def wideRow(rng: Random): String = {
    val limit = RunLimits.MaxRowRenderChars.toInt
    if (rng.nextBoolean()) s"""{"w":"${"a" * (limit - 100 + rng.nextInt(200))}"}"""
    else {
      val parent = "p" * (pick(rng, Seq(1800, 2600)) + rng.nextInt(20))
      (0 until 900).map(i => s""""f$i":1""").mkString(s"""{"$parent":{""", ",", "}}")
    }
  }

  private def plainRow(rng: Random): String =
    Vector.tabulate(1 + rng.nextInt(3))(c => s""""${name(rng, c)}":${value(rng)}""").mkString("{", ",", "}")

  /** At most four rows, so a preview (ten) shows them all. One delivery in eight starts with a wide row. */
  private def delivery(rng: Random): String = {
    val wide = if (rng.nextInt(8) == 0) Vector(wideRow(rng)) else Vector.empty
    (wide ++ Vector.fill(1 + rng.nextInt(3))(plainRow(rng))).mkString("[", ",", "]")
  }

  "any delivery of awkward values" should {
    s"be refused with the old rows kept, or stored and read back as sent (seed $Seed)" in {
      val rng      = new Random(Seed)
      var t        = target()
      var accepted = 0
      var refused  = Vector.empty[Int]
      var (wideAccepted, wideRefused) = (0, 0)
      for (n <- 0 until Deliveries) {
        // A new source every 24 deliveries keeps under the per-source limit.
        if (n % 24 == 0) t = target()
        val body   = delivery(rng)
        val clue   = s"seed $Seed, delivery $n, ${body.length} chars, body ${body.take(600)}"
        val before = (storedPayloads(t.id), storedSchema(t.id))
        val reply  = post(t.id, t.token, body)
        val wide   = body.length > 8000
        if (reply.status == 200) { accepted += 1; if (wide) wideAccepted += 1; assertReadBack(t, body, clue) }
        else {
          withClue(s"$clue: ${reply.body}: ")(Set(400, 422) should contain(reply.status))
          withClue(clue + ": ")((storedPayloads(t.id) == before._1, storedSchema(t.id) == before._2) shouldBe ((true, true)))
          refused :+= reply.status
          if (reply.body.contains("too wide")) wideRefused += 1
        }
      }
      // The generator must keep producing both outcomes, or the loop above proves little.
      info(s"$accepted accepted, ${refused.count(_ == 400)} refused 400, ${refused.count(_ == 422)} refused 422; wide rows: $wideAccepted accepted, $wideRefused refused")
      accepted should be >= Deliveries / 2
      refused.size should be >= 5
      wideAccepted should be >= 2
      wideRefused should be >= 2
    }
  }
}
