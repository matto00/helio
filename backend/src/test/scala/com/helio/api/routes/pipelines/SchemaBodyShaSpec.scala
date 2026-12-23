package com.helio.api.routes.pipelines

import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.util.ByteString
import spray.json._

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.security.MessageDigest
import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}

/** HEL-2215 task 4.2: the response bodies of the routes that carry a column list, through the REAL route tree, as a SHA-256 plus length plus timing per
 *  scenario, for an ordinary wide reply and (when HELIO_SLEEPER_PATH is set) the real Sleeper dictionary. The spec uses only what a7a4c4c5d already
 *  has, so the SAME file runs in a detached checkout of that commit ("before") and in this branch ("after"), and the two evidence files are diffed.
 *  Ids and timestamps are masked before hashing (a create or an apply mints new ones every run); the column lists are not touched. Env-gated:
 *  HELIO_SHA_EVIDENCE_PATH names the evidence file the run appends to; without it the spec cancels. */
class SchemaBodyShaSpec extends PipelineApplyProposalSpecBase {

  private implicit val shaSystem: ActorSystem[Nothing] = system.toTyped

  private val evidence    = sys.env.get("HELIO_SHA_EVIDENCE_PATH")
  private val sleeperPath = sys.env.get("HELIO_SLEEPER_PATH")
  @volatile private var reply: JsValue = JsArray()

  override protected def restDriver(connectorRepo: ConnectorRepository, credentialRepo: ConnectorCredentialRepository): RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(reply))))

  private val UuidOrStamp = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.+Z-]+".r

  private def line(s: String): Unit = {
    println(s)
    evidence.foreach(p => Files.write(Paths.get(p), (s + "\n").getBytes(UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND))
  }

  /** An ordinary wide reply: 4,000 rows-of-fields of mixed names (quotes, backslashes, non-ASCII, a control character, long names). */
  private def ordinary(): JsValue = {
    val row = JsObject((0 until 4000).map { i =>
      val name = i % 7 match {
        case 0 => s"field_$i"
        case 1 => s"na\"me\\$i"
        case 2 => s"naïve_é_$i"
        case 3 => s"tab\u0001$i"
        case 4 => s"Customer Name $i"
        case 5 => s"a.b.c_$i"
        case _ => "long_" + ("x" * 90) + i
      }
      name -> (if (i % 3 == 0) JsString("v") else if (i % 3 == 1) JsNumber(i) else JsBoolean(i % 2 == 0))
    }.toMap)
    JsArray(row, row)
  }

  private def send(label: String, request: HttpRequest, masked: Boolean = true): Unit = {
    val started = System.nanoTime()
    val resp    = Await.result(Route.toFunction(routes)(shaSystem)(request), 10.minutes)
    val bytes   = Await.result(resp.entity.dataBytes.runFold(ByteString.empty)(_ ++ _), 10.minutes)
    val ms      = (System.nanoTime() - started) / 1000000L
    val text    = bytes.utf8String
    val body    = if (masked) UuidOrStamp.replaceAllIn(text, "<masked>") else text
    val sha     = MessageDigest.getInstance("SHA-256").digest(body.getBytes(UTF_8)).map(b => f"$b%02x").mkString
    line(s"SHA $label status=${resp.status.intValue} bytes=${bytes.length} maskedSha256=$sha ms=$ms")
  }

  private def authed(r: HttpRequest): HttpRequest = r.addHeader(sessionCookie).addHeader(csrfHeader)

  private def scenarios(shape: String, withApply: Boolean): Unit = {
    val connectorId = await(
      connectorRepo.create(ownerId = UserId(userId), name = s"sha-conn-${UUID.randomUUID()}", kind = "rest_api", baseUrl = RestSuccessUrl,
        config = """{"authType":"none"}""", credentialPlaintext = "", credentialName = "cred")
    ).id.value
    send(s"$shape infer", authed(Post("/api/sources/infer", json(s"""{"url":"$RestSuccessUrl","method":"GET"}"""))))
    var id = ""
    val createStarted = System.nanoTime()
    val created = Await.result(Route.toFunction(routes)(shaSystem)(authed(Post("/api/sources", json(s"""{"name":"sha-$shape","type":"rest_api","config":{"connectorId":"$connectorId"}}""")))), 10.minutes)
    val createdBytes = Await.result(created.entity.dataBytes.runFold(ByteString.empty)(_ ++ _), 10.minutes)
    id = ("\"id\":\"([0-9a-f-]{36})\"".r.findFirstMatchIn(createdBytes.utf8String).map(_.group(1))
      .getOrElse(sys.error(s"no source id in status ${created.status.intValue}: ${createdBytes.take(300).utf8String}")))
    val shaCreate = MessageDigest.getInstance("SHA-256").digest(UuidOrStamp.replaceAllIn(createdBytes.utf8String, "<masked>").getBytes(UTF_8)).map(b => f"$b%02x").mkString
    line(s"SHA $shape create status=${created.status.intValue} bytes=${createdBytes.length} maskedSha256=$shaCreate ms=${(System.nanoTime() - createStarted) / 1000000L}")
    send(s"$shape refresh", authed(Post(s"/api/sources/$id/refresh")))
    send(s"$shape config-edit", authed(HttpRequest(HttpMethods.PATCH, s"/api/data-sources/$id", entity = json("""{"config":{"endpoint":"/ok2"}}"""))))
    if (withApply) {
      send(s"$shape proposal-apply", apply(s"""{"pipelineName":"Sha $shape","roots":[{"type":"rest_api","name":"Sha root $shape","config":{"url":"$RestSuccessUrl"}}],"steps":[],"outputs":[{"kind":"table","name":"Sha out $shape"}]}"""))
      send(s"$shape combined-apply", authed(Post("/api/proposals/apply", json(
        s"""{"pipeline":{"pipelineName":"Sha combined $shape","roots":[{"type":"rest_api","name":"Sha combined root $shape","config":{"url":"$RestSuccessUrl"}}],"steps":[],"outputs":[{"kind":"table","name":"Sha combined out $shape"}]},"dashboard":{"dashboardName":"Sha board $shape","panels":[]}}"""))))
    }
  }

  "the response bodies of the column-list routes" should {
    "be measured for an ordinary wide reply and for Sleeper" in {
      if (evidence.isEmpty) cancel("set HELIO_SHA_EVIDENCE_PATH")
      line(s"== SchemaBodyShaSpec maxHeap=${Runtime.getRuntime.maxMemory / 1048576} MiB java=${System.getProperty("java.version")}")
      reply = ordinary()
      scenarios("ordinary", withApply = true)
      sleeperPath.foreach { p =>
        reply = JsNull
        reply = new String(Files.readAllBytes(Paths.get(p)), UTF_8).parseJson
        scenarios("sleeper", withApply = true) // the apply is refused by the run's row-width limit: that body is hashed too
      }
    }
  }
}
