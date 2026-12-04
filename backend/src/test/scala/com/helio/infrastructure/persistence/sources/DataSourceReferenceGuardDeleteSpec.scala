package com.helio.infrastructure.persistence.sources

import com.helio.domain.model.{AuthenticatedUser, CsvSource, CsvSourceConfig, DataSourceId, UserId}
import com.helio.api.routes.sources.DataSourceRoutes
import com.helio.infrastructure.persistence.workspace.WorkspaceTeardownRepository
import com.helio.services.sources.DataSourceService
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import ch.qos.logback.classic.{Level, Logger => LogbackLogger}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.{Logger, LoggerFactory}
import spray.json.{JsArray, JsNumber, JsObject, JsString, JsonParser}

import java.time.Instant
import scala.concurrent.Future
import scala.jdk.CollectionConverters._

/** Part of the split of `DataSourceReferenceGuardNonSuperuserSpec`: see DataSourceReferenceGuardNonSuperuserSpec for the shared setup and rationale. */
class DataSourceReferenceGuardDeleteSpec extends AnyWordSpec with Matchers with HelioRouteTest with DataSourceReferenceGuardSupport {

  /** A file-backed CSV source, so a refused delete can be shown to leave the file. */
  private def seedCsvSource(owner: String, name: String): (DataSourceId, String) = {
    val path = s"ref1252-${uuid()}.csv"
    await(fileSystem.write(path, "a,b\n1,2\n".getBytes))
    val src = CsvSource(DataSourceId(uuid()), name, UserId(owner), Instant.now(), Instant.now(), CsvSourceConfig(path))
    await(dataSourceRepo.insert(src, authUser(owner)))
    (src.id, path)
  }

  // ── delete guard (non-superuser two-pool) ──────────────────────────────────────────────────────

  private def deleteConflict(src: DataSourceId, caller: String) = {
    val r = await(service.delete(src, authUser(caller)))
    withClue(s"delete result=$r: ") { r.isLeft shouldBe true }
    r.left.toOption.get.conflict.get
  }

  /** Every hidden-reference scenario: a foreign pipeline holding the reference `kind`, owned by `stranger`. */
  private def seedHiddenReference(kind: String, target: String, stranger: String): (String, String) = {
    kind match {
      case "root" =>
        val other = seedSource(stranger, "ref-other")
        val (pid, _) = seedPipeline(stranger, "STRANGER-PIPELINE", Vector(other, target)); (pid, "STRANGER-PIPELINE")
      case "form" =>
        val dash = seedDashboard(stranger, "STRANGER-DASH")
        val panel = seedFormPanel(dash, stranger, "STRANGER-PANEL", target); (panel, "STRANGER-PANEL")
      case op =>
        val base = seedSource(stranger, "ref-base")
        val (pid, roots) = seedPipeline(stranger, "STRANGER-PIPELINE", Vector(base))
        seedStep(pid, roots.head, op, if (op == "upsertsource") upsertJson(target) else secondaryJson(target))
        (pid, "STRANGER-PIPELINE")
    }
  }

  "DataSourceService.delete over a non-BYPASSRLS app pool" should {
    for (kind <- Seq("root", "join", "lookup", "union", "upsertsource", "form")) {
      s"6.2a refuse with an UNNAMED 409 when a HIDDEN $kind reference exists, leaving the file" in {
        val caller = seedUser(uuid()); val stranger = seedUser(uuid())
        val (src, path) = seedCsvSource(caller, "ref-csv")
        val (hiddenId, hiddenName) = seedHiddenReference(kind, src.value, stranger)

        val c = deleteConflict(src, caller)
        c.pipelines shouldBe empty
        c.panels shouldBe empty
        c.reason should not include hiddenId
        c.reason should not include hiddenName
        c.reason should include("you cannot access")
        // Structured hidden counts are COUNTS ONLY (C2) and tailor the remediation to the kind present.
        (c.hiddenPipelineCount, c.hiddenPanelCount) shouldBe (if (kind == "form") (0, 1) else (1, 0))
        c.reason should startWith("This source is still referenced by ")
        c.reason should endWith(").")
        if (kind == "form") { c.reason should not include "pipeline editor"; c.reason should include("form panel") }
        else { c.reason should include("pipeline editor"); c.reason should not include "form panel or delete" }
        await(fileSystem.exists(path)) shouldBe true
        sourceExists(src.value) shouldBe true
      }
    }

    "6.2b name VISIBLE references with their kinds: owned pipeline (root + join), granted pipeline, owned and granted form panel" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val src = seedSource(caller, "ref-target")
      val base = seedSource(caller, "ref-base")
      val (own, ownRoots) = seedPipeline(caller, "OWN-PIPELINE", Vector(base, src))
      seedStep(own, ownRoots.head, "join", secondaryJson(src))
      val other = seedSource(stranger, "ref-other")
      val (shared, sharedRoots) = seedPipeline(stranger, "SHARED-PIPELINE", Vector(other))
      seedStep(shared, sharedRoots.head, "upsertsource", upsertJson(src))
      grant("pipeline", shared, Some(caller))
      val ownDash = seedDashboard(caller, "OWN-DASH")
      val ownPanel = seedFormPanel(ownDash, caller, "OWN-PANEL", src)
      val sharedDash = seedDashboard(stranger, "SHARED-DASH")
      grant("dashboard", sharedDash, Some(caller))
      val sharedPanel = seedFormPanel(sharedDash, stranger, "SHARED-PANEL", src)

      val c = deleteConflict(DataSourceId(src), caller)
      c.pipelines.map(p => p.id -> p.references).toMap shouldBe Map(own -> Vector("root", "join"), shared -> Vector("upsertTarget"))
      c.panels.map(_.id).toSet shouldBe Set(ownPanel, sharedPanel)
      c.panels.find(_.id == sharedPanel).get.dashboardName shouldBe "SHARED-DASH"
      c.panels.find(_.id == sharedPanel).get.dashboardId shouldBe sharedDash
      c.reason should not include "you cannot access"
    }

    "6.2c C1: a pipeline shared with a THIRD user, and a dashboard shared with a third user AND publicly, stay unnamed" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid()); val third = seedUser(uuid())
      val src = seedSource(caller, "ref-target")
      val base = seedSource(stranger, "ref-base")
      val (pid, roots) = seedPipeline(stranger, "THIRD-PARTY-PIPELINE", Vector(base))
      seedStep(pid, roots.head, "join", secondaryJson(src))
      grant("pipeline", pid, Some(third))
      grant("pipeline", pid, None) // grantee-less
      val dash = seedDashboard(stranger, "THIRD-PARTY-DASH")
      grant("dashboard", dash, Some(third))
      grant("dashboard", dash, None)
      val panel = seedFormPanel(dash, stranger, "THIRD-PARTY-PANEL", src)

      val c = deleteConflict(DataSourceId(src), caller)
      c.pipelines shouldBe empty
      c.panels shouldBe empty
      c.reason should (not include pid and not include "THIRD-PARTY-PIPELINE" and not include panel and not include "THIRD-PARTY-PANEL" and not include dash)
      c.reason should include("a pipeline you cannot access")
      c.reason should include("a form panel you cannot access")
      (c.hiddenPipelineCount, c.hiddenPanelCount) shouldBe ((1, 1))
    }

    "6.2d count hidden RESOURCES, not reference edges: a hidden pipeline holding root + join counts once" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val src = seedSource(caller, "ref-target")
      val (pid, roots) = seedPipeline(stranger, "STRANGER-TWO-EDGES", Vector(src))
      seedStep(pid, roots.head, "join", secondaryJson(src))
      val c = deleteConflict(DataSourceId(src), caller)
      c.reason should include("a pipeline you cannot access")
      c.reason should not include "2 pipelines"
      c.hiddenPipelineCount shouldBe 1
    }

    "6.2e a disabled step still blocks" in {
      val caller = seedUser(uuid())
      val src = seedSource(caller, "ref-target"); val base = seedSource(caller, "ref-base")
      val (pid, roots) = seedPipeline(caller, "DISABLED-STEP-PIPELINE", Vector(base))
      seedStep(pid, roots.head, "union", secondaryJson(src), enabled = false)
      deleteConflict(DataSourceId(src), caller).pipelines.map(_.references) shouldBe Vector(Vector("union"))
    }

    "6.2f lane, newSource and empty-draft secondary inputs are NOT references: delete succeeds" in {
      val caller = seedUser(uuid())
      val src = seedSource(caller, "ref-target"); val base = seedSource(caller, "ref-base")
      val (pid, roots) = seedPipeline(caller, "NON-REF-PIPELINE", Vector(base))
      seedStep(pid, roots.head, "join", """{"secondaryInput":{"kind":"lane","stepId":"x"}}""", position = 0)
      seedStep(pid, roots.head, "union", """{"secondaryInput":{"kind":"source","dataSourceId":""}}""", position = 1)
      seedStep(pid, roots.head, "upsertsource", """{"target":{"kind":"newSource","name":"n"},"mode":"append"}""", position = 2)
      seedStep(pid, roots.head, "lookup", "not json at all", position = 3)
      await(service.delete(DataSourceId(src), authUser(caller))) shouldBe Right(())
      sourceExists(src) shouldBe false
    }
  }

  // ── HEL-1258: GET /api/data-sources/references over the non-BYPASSRLS app pool ────────────────

  /** The route's SERIALISED body (not just the service result), so a hidden name can only fail here if it
   *  actually reaches the wire. */
  private def referencesBody(caller: String): JsObject = {
    val routes = new DataSourceRoutes(service, authUser(caller)).routes
    Get("/data-sources/references") ~> routes ~> check {
      status shouldBe StatusCodes.OK
      JsonParser(responseAs[String]).asJsObject
    }
  }
  private def itemFor(body: JsObject, src: String): Option[JsObject] =
    body.fields("items").asInstanceOf[JsArray].elements
      .map(_.asJsObject).find(_.fields("sourceId") == JsString(src))

  "GET /api/data-sources/references over a non-BYPASSRLS app pool (HEL-1258)" should {

    "7.1 owned-id read returns the caller's sources under RLS and never a stranger's" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val mine1 = seedSource(caller, "mine-1"); val mine2 = seedSource(caller, "mine-2")
      val theirs = seedSource(stranger, "theirs")
      val ids = await(dataSourceRepo.findOwnedIds(UserId(caller)))
      ids shouldBe Set(mine1, mine2)
      ids should not contain theirs
    }

    "7.2 hidden join + upsert pipelines and a hidden form panel are COUNTS ONLY, no hidden id/name on the wire" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val joinTarget = seedSource(caller, "join-target"); val upsertTarget = seedSource(caller, "upsert-target")
      val formTarget = seedSource(caller, "form-target")
      val base = seedSource(stranger, "ref-base")
      val (jp, jr) = seedPipeline(stranger, "HIDDEN-JOIN-PIPELINE", Vector(base)); seedStep(jp, jr.head, "join", secondaryJson(joinTarget))
      val (up, ur) = seedPipeline(stranger, "HIDDEN-UPSERT-PIPELINE", Vector(base)); seedStep(up, ur.head, "upsertsource", upsertJson(upsertTarget))
      val dash = seedDashboard(stranger, "HIDDEN-DASH"); val panel = seedFormPanel(dash, stranger, "HIDDEN-PANEL", formTarget)
      appRoleSeesPipeline(caller, jp) shouldBe false // liveness: RLS really hides it from the app role

      val bodyJson = referencesBody(caller)
      val raw = bodyJson.compactPrint
      Seq(jp, up, panel, dash, "HIDDEN-JOIN-PIPELINE", "HIDDEN-UPSERT-PIPELINE", "HIDDEN-PANEL", "HIDDEN-DASH").foreach(h => raw should not include h)
      def counts(src: String) = {
        val it = itemFor(bodyJson, src).getOrElse(fail(s"source $src missing from items: $raw"))
        (it.fields("pipelines").asInstanceOf[JsArray].elements.size, it.fields("panels").asInstanceOf[JsArray].elements.size,
         it.fields("hiddenPipelineCount"), it.fields("hiddenPanelCount"))
      }
      counts(joinTarget)   shouldBe ((0, 0, JsNumber(1), JsNumber(0)))
      counts(upsertTarget) shouldBe ((0, 0, JsNumber(1), JsNumber(0)))
      counts(formTarget)   shouldBe ((0, 0, JsNumber(0), JsNumber(1)))
    }

    "7.3 granted pipeline and dashboard are NAMED; an unreferenced owned source is absent" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val src = seedSource(caller, "granted-target"); val unused = seedSource(caller, "unused")
      val base = seedSource(stranger, "ref-base")
      val (pid, roots) = seedPipeline(stranger, "GRANTED-PIPELINE", Vector(base)); seedStep(pid, roots.head, "lookup", secondaryJson(src))
      grant("pipeline", pid, Some(caller))
      val dash = seedDashboard(stranger, "GRANTED-DASH"); grant("dashboard", dash, Some(caller))
      val panel = seedFormPanel(dash, stranger, "GRANTED-PANEL", src)

      val bodyJson = referencesBody(caller)
      val it = itemFor(bodyJson, src).getOrElse(fail(s"missing: ${bodyJson.compactPrint}"))
      it.fields("pipelines").toString should (include(pid) and include("GRANTED-PIPELINE") and include("lookup"))
      it.fields("panels").toString should (include(panel) and include("GRANTED-DASH") and include(dash))
      (it.fields("hiddenPipelineCount"), it.fields("hiddenPanelCount")) shouldBe ((JsNumber(0), JsNumber(0)))
      itemFor(bodyJson, unused) shouldBe None
    }

    "7.4 another user's referenced source never appears in the caller's items" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val theirs = seedSource(stranger, "stranger-source")
      val (_, _) = seedPipeline(stranger, "STRANGER-OWN-PIPELINE", Vector(theirs))
      val bodyJson = referencesBody(caller)
      itemFor(bodyJson, theirs) shouldBe None
      bodyJson.compactPrint should not include "STRANGER-OWN-PIPELINE"
    }
  }

  // ── C2: warn+ logs never carry a hidden id (race path) ────────────────────────────────────────

  private def captureLogs[T](body: => T): (T, Vector[ILoggingEvent]) = {
    val root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
    val appender = new ListAppender[ILoggingEvent]()
    appender.start()
    root.addAppender(appender)
    try { val r = body; (r, appender.list.asScala.toVector) }
    finally root.detachAppender(appender)
  }

  private def eventText(e: ILoggingEvent): String =
    e.getFormattedMessage + Option(e.getThrowableProxy).map(t => t.getMessage + t.getStackTraceElementProxyArray.mkString).getOrElse("")

  "the race-path P0001 mappings (C2)" should {

    "6.6a DataSourceService.delete: warn+ log names the source id and SQLSTATE only, never the hidden pipeline" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val src = seedSource(caller, "ref-target")
      val (pid, _) = seedPipeline(stranger, "STRANGER-RACE-PIPELINE", Vector(src)) // hidden SOLE root
      // A stale/empty finder result = the check-then-delete race: the pre-check sees nothing, the trigger fires.
      val racing = new DataSourceRepository(ctx)(ec) {
        override def findReferences(id: DataSourceId, user: AuthenticatedUser) =
          Future.successful(DataSourceReferenceRepository.SourceReferences(Vector.empty, 0, Vector.empty, 0))
      }
      val racingService = new DataSourceService(racing, fileSystem)
      val (result, events) = captureLogs(await(racingService.delete(DataSourceId(src), authUser(caller))))

      val c = result.left.toOption.get.conflict.get
      c.reason should not include pid
      val warns = events.filter(_.getLevel.isGreaterOrEqual(Level.WARN))
      withClue("the race path must actually have warned (else this test is vacuous): ") {
        warns.exists(e => e.getFormattedMessage.contains(src) && e.getFormattedMessage.contains("P0001")) shouldBe true
      }
      warns.foreach { e => withClue(s"warn+ event leaks the hidden pipeline id: ${eventText(e)}") { eventText(e) should not include pid } }
      sourceExists(src) shouldBe true
    }

    "6.6b teardown: a P0001 from its own DELETE blocks, with no hidden id in the body or a warn+ log" in {
      val caller = seedUser(uuid()); val stranger = seedUser(uuid())
      val tag = s"t-${uuid()}"
      val src = seedSource(caller, "ref-target", Some(tag))
      val (pid, _) = seedPipeline(stranger, "STRANGER-RACE-PIPELINE", Vector(src)) // hidden SOLE root
      val racing = new WorkspaceTeardownRepository(ctx)(ec) {
        // Stale pre-check (the race): no conflicts, so the in-tx transaction proceeds to its DELETE.
        override protected def dependentConflicts(t: String, u: AuthenticatedUser) =
          super.dependentConflicts(t, u).map { case (sources, _) => (sources, Vector.empty) }(ec)
      }
      val (out, events) = captureLogs(await(racing.teardown(tag, dryRun = false, authUser(caller))))
      out.blocked shouldBe true
      out.committed shouldBe false
      out.toString should not include pid
      events.filter(_.getLevel.isGreaterOrEqual(Level.WARN)).foreach { e =>
        withClue(s"warn+ event leaks the hidden pipeline id: ${eventText(e)}") { eventText(e) should not include pid }
      }
      sourceExists(src) shouldBe true
    }
  }
}
