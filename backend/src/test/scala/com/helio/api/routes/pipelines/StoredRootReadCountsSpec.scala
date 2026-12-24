package com.helio.api.routes.pipelines

import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, UserId}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository, SchemaScope}
import com.helio.infrastructure.persistence.sources.DataSourceRepository.SchemaParseCounters
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.{Await, Future}
import scala.concurrent.duration._

/** HEL-2238 D4 (task 1.1): how many times each create/apply route reads a stored root column list, counted at the two places a stored list is read:
 *  `fullParses` (the whole-column mapper, `DataSourceRepository.schemaFieldsColumnType`) and `projectedReads` (D2's streamed read). Red on main first:
 *  today every existing root is parsed in full more than once and no read is projected. The counters are process-wide, so this suite asserts DELTAS
 *  around one request at a time (a suite's examples run serially); it is exact only while no other suite of the same JVM reads a stored list at the same time. */
class StoredRootReadCountsSpec extends PipelineApplyProposalSpecBase {

  // A user and an inline reply of this suite's own: the hooks below count only its own lists, because suites of one JVM run side by side.
  override protected val userId = "00000000-0000-0000-0000-00000000238a"

  private implicit val countsSystem: ActorSystem[Nothing] = system.toTyped

  override protected def restDriver(connectorRepo: ConnectorRepository, credentialRepo: ConnectorCredentialRepository): RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(JsArray(JsObject("cnt_marker_a" -> JsString("x"), "cnt_marker_b" -> JsNumber(1)))))))

  private final case class Counts(full: Long, projected: Long)

  private val fullParses     = new AtomicLong(0L)
  private val projectedReads = new AtomicLong(0L)

  override def beforeAll(): Unit = {
    super.beforeAll()
    SchemaParseCounters.fullParseHook = text => if (text.contains("sleeper_f") || text.contains("cnt_marker")) { fullParses.incrementAndGet(); () }
    SchemaParseCounters.projectedReadHook = (_, owner) => if (owner == userId) { projectedReads.incrementAndGet(); () }
  }

  override def afterAll(): Unit = {
    SchemaParseCounters.fullParseHook = _ => ()
    SchemaParseCounters.projectedReadHook = (_, _) => ()
    super.afterAll()
  }

  private def counted(body: => Unit): Counts = {
    val full      = fullParses.get
    val projected = projectedReads.get
    body
    Counts(fullParses.get - full, projectedReads.get - projected)
  }

  private def post(path: String, body: String) = Post(path, json(body)).addHeader(sessionCookie).addHeader(csrfHeader)

  private lazy val repo = new DataSourceRepository(systemDb)(system.dispatcher)

  private lazy val storedRoot: String = seedStoredSchemaSource("counts-root", 5)
  private val createRestRoot   = s"""{"type":"rest_api","name":"Inline Counts","restConfig":{"url":"$RestSuccessUrl"}}"""
  private val proposalRestRoot = s"""{"type":"rest_api","name":"Inline Counts","config":{"url":"$RestSuccessUrl"}}"""

  private val LimitStep = """{"clientId":"s1","type":"limit","config":{"count":10}}"""

  "the parse counters" should {
    // HEL-2239 D1: no row read parses the column any more; the explicit whole-column read still does, so it proves the instrument.
    "move on a direct whole read of a stored list (the instrument works)" in {
      val c = counted(Await.result(repo.readStoredSchemaColumn(DataSourceId(storedRoot), SchemaScope.Owned(AuthenticatedUser(UserId(userId)))), 10.seconds) shouldBe defined)
      c shouldBe Counts(1, 0)
    }
  }

  "POST /api/pipelines over an existing root" should {
    "parse no stored list for a simple create (no steps, no Outputs): 2 -> 0, nothing projected" in {
      counted {
        post("/api/pipelines", s"""{"name":"counts simple","roots":[{"sourceId":"$storedRoot"}]}""") ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.Created)
        }
      } shouldBe Counts(0, 0)
    }

    "parse no stored list and read none for steps without Outputs: 2 -> 0, nothing projected" in {
      counted {
        post("/api/pipelines", s"""{"name":"counts steps","roots":[{"sourceId":"$storedRoot"}],"steps":[$LimitStep]}""") ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.Created)
        }
      } shouldBe Counts(0, 0)
    }

    "read the stored list once, projected, for a create with Outputs: 2 -> 0 full parses, 1 projected read" in {
      counted {
        post("/api/pipelines", s"""{"name":"counts outputs","roots":[{"sourceId":"$storedRoot"}],"steps":[],"outputs":[{"kind":"table","name":"Out"}]}""") ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.Created)
        }
      } shouldBe Counts(0, 1)
    }
  }

  "POST /api/pipelines with an inline root whose save succeeds, and Outputs" should {
    "read no stored list back: the list the save wrote is passed through: 1 -> 0, nothing projected" in {
      counted {
        post("/api/pipelines", s"""{"name":"counts inline","roots":[$createRestRoot],"steps":[],"outputs":[{"kind":"table","name":"Out"}]}""") ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.Created)
        }
      } shouldBe Counts(0, 0)
    }
  }

  "POST /api/pipelines/apply-proposal" should {
    "over an existing root with Outputs: 4 -> 0 full parses, 2 projected reads (the dry run and the create)" in {
      counted {
        apply(s"""{"pipelineName":"counts proposal outputs","roots":[{"sourceId":"$storedRoot"}],"steps":[$LimitStep],"outputs":[{"kind":"table","name":"Out","nodeStepClientId":"s1"}]}""") ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.Created)
        }
      } shouldBe Counts(0, 2)
    }

    "over an existing root without Outputs: 4 -> 0 full parses, nothing projected" in {
      counted {
        apply(s"""{"pipelineName":"counts proposal no outputs","roots":[{"sourceId":"$storedRoot"}],"steps":[$LimitStep],"outputs":[]}""") ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.Created)
        }
      } shouldBe Counts(0, 0)
    }

    "over an inline root whose save succeeds: 2 -> 0, nothing projected" in {
      counted {
        apply(s"""{"pipelineName":"counts proposal inline","roots":[$proposalRestRoot],"steps":[],"outputs":[{"kind":"table","name":"Out"}]}""") ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.Created)
        }
      } shouldBe Counts(0, 0)
    }
  }

  "POST /api/patch-sets over a pipeline create with Outputs on an existing root" should {
    def edits(name: String) =
      s"""{"edits":[{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"$name","roots":[{"sourceId":"$storedRoot","clientId":"r0"}],"steps":[],"outputs":[{"kind":"table","name":"Out","rootClientId":"r0"}]}}]}"""

    "apply: 0 full parses, 2 projected reads (the resolver's dry run and the create)" in {
      counted {
        post("/api/patch-sets/apply", edits("counts patch apply")) ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.OK)
        }
      } shouldBe Counts(0, 2)
    }

    "preview: 0 full parses, 1 projected read (the dry run's)" in {
      counted {
        post("/api/patch-sets/preview", edits("counts patch preview")) ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.OK)
        }
      } shouldBe Counts(0, 1)
    }
  }
}
