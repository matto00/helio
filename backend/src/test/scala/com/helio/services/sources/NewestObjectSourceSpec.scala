package com.helio.services.sources

import ch.qos.logback.classic.{Level, Logger}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.helio.domain.connectors.{FakeObject, MultiObjectHarness}
import com.helio.domain.model.DataSourceId
import com.helio.services.ServiceError
import org.apache.pekko.http.scaladsl.model.{HttpResponse, StatusCodes}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import spray.json._

import scala.jdk.CollectionConverters._

/** HEL-587 tasks 3.5 and 3.7: a `newest` source through the real service, for both vendors: config validation, every path's choice of object, the
 *  preview's `newestObject`, and where the object's key may appear. */
trait NewestObjectSourceBehaviours extends BeforeAndAfterAll { this: AnyWordSpec with ObjectSourceServiceFixture with MultiObjectHarness =>

  override def beforeAll(): Unit = { super.beforeAll(); startFixture() }
  override def afterAll(): Unit = { stopFixture(); super.afterAll() }

  private val Newest = Some("newest")

  private def file(key: String, day: Int, body: String): FakeObject = FakeObject(key, body, written = Some(f"2026-01-$day%02dT00:00:00.000Z"))

  private def serveAll(objects: FakeObject*): Unit = serve(objects, 1000, _ => None, None)

  private val older  = file("p/zz-older-export.csv", 2, "id,stale\n2,n\n")
  private val latest = file("p/aa-latest-export.csv", 9, "id,fresh\n1,y\n")

  private def newestSource(name: String): DataSourceId = {
    serveAll(older, latest)
    created(name, refreshMode = Newest)
  }

  "creating a newest source" should {
    "store refreshMode, answer it, and infer from the newest object only" in {
      serveAll(older, latest)
      val response = create("newest-create", refreshMode = Newest).toOption.get
      response.fetchError shouldBe None
      response.inferredSchema.get.fields.map(_.name).toSet shouldBe Set("id", "fresh")
      response.source.toJson.compactPrint should include("\"refreshMode\":\"newest\"")
      schemaNames(DataSourceId(response.source.id)) shouldBe Set("id", "fresh")
    }

    "store and answer `same` as no refreshMode at all" in {
      serveAll(older, latest)
      val response = create("same-create", refreshMode = Some("same")).toOption.get
      response.source.toJson.compactPrint should not include "refreshMode"
      response.inferredSchema.get.fields.map(_.name).toSet shouldBe Set("id", "fresh", "stale")
    }

    "refuse newest without objectMatch, and any other value, with a 400 and no request" in {
      serveAll(older, latest)
      val before = sourceCount()
      create("no-match", "p/a.csv", None, Newest).left.toOption.get shouldBe a[ServiceError.BadRequest]
      create("bad-mode", refreshMode = Some("latest")).left.toOption.get shouldBe a[ServiceError.BadRequest]
      requestCount shouldBe 0
      sourceCount() shouldBe before
    }
  }

  "a newest source" should {
    "test and infer by the same rule" in {
      serveAll(older, latest)
      testWith(configJson("p/", Some("prefix"), Newest, None)).toOption.get.ok shouldBe true
      statKeys shouldBe List(latest.key)
      inferWith(configJson("p/", Some("prefix"), Newest, None)).toOption.get.fields.map(_.name).toSet shouldBe Set("id", "fresh")
    }

    "preview the newest object and name it, with its write time" in {
      val id = newestSource("newest-preview")
      serveAll(older, latest)
      val json = await(service.preview(id, user)).toOption.get.toJson.asJsObject
      json.fields("rows").asInstanceOf[JsArray].elements.map(_.asJsObject.fields.keySet) shouldBe Vector(Set("id", "fresh"))
      json.fields.get("newestObject") shouldBe Some(JsObject("key" -> JsString(latest.key), "writtenAt" -> JsString("2026-01-09T00:00:00Z")))
    }

    "leave newestObject out of a union source's preview" in {
      serveAll(older, latest)
      val id = created("union-preview")
      await(service.preview(id, user)).toOption.get.toJson.asJsObject.fields.keySet should not contain "newestObject"
    }

    "sample the newest object's rows without naming it" in {
      val id = newestSource("newest-sample")
      serveAll(older, latest)
      val sample = await(sampler.sample(id, user)).toOption.get
      sample.rows should have size 1
      sample.truncated shouldBe false
      sample.toString should not include "latest-export"
    }

    "keep the same schema on a refresh with nothing new, and follow a new object" in {
      val id     = newestSource("newest-refresh")
      val before = sourceCount()
      serveAll(older, latest)
      await(service.refresh(id, user, unit())).isRight shouldBe true
      schemaNames(id) shouldBe Set("id", "fresh")
      serveAll(older, latest, file("p/bb-next-export.csv", 10, "id,added\n3,z\n"))
      await(service.refresh(id, user, unit())).isRight shouldBe true
      schemaNames(id) shouldBe Set("id", "added")
      sourceCount() shouldBe before
    }

    "leave the stored schema on a refused refresh and name no key" in {
      val id = newestSource("newest-refused")
      serve(Seq(older, latest), 1000, _ => Some(HttpResponse(StatusCodes.Forbidden)), None)
      val err = await(service.refresh(id, user, unit())).left.toOption.get
      err shouldBe a[ServiceError.UnprocessableEntity]
      err.message should not include "latest-export"
      schemaNames(id) shouldBe Set("id", "fresh")
    }

    "not fall back to the older object when the newest is not data" in {
      val id = newestSource("newest-not-data")
      serveAll(older, latest, file("p/secret-notes.txt", 20, "hello"))
      val err = await(service.preview(id, user)).left.toOption.get
      err.message should include("The newest object: ")
      err.message should not include "secret-notes"
      contentKeys shouldBe empty
    }

    "write the key to no log line" in {
      val root     = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).asInstanceOf[Logger]
      val helio    = LoggerFactory.getLogger("com.helio").asInstanceOf[Logger]
      val appender = new ListAppender[ILoggingEvent]()
      val level    = helio.getLevel
      appender.start(); root.addAppender(appender); helio.setLevel(Level.DEBUG)
      try {
        val id = newestSource("newest-logs")
        serveAll(older, latest)
        await(service.preview(id, user)).isRight shouldBe true
        await(service.refresh(id, user, unit())).isRight shouldBe true
        serve(Seq(older, latest), 1000, _ => Some(HttpResponse(StatusCodes.Forbidden)), None)
        await(service.refresh(id, user, unit())).isLeft shouldBe true
        LoggerFactory.getLogger("com.helio.hel587.probe").debug("capture probe")
      } finally { root.detachAppender(appender); helio.setLevel(level); appender.stop() }
      val lines = appender.list.asScala.toList.filter(_.getLoggerName.startsWith("com.helio.")).map(_.getFormattedMessage)
      // The probe shows the appender sees an application DEBUG line, so an empty match below is not an empty capture.
      lines should contain("capture probe")
      lines.filter(_.contains("latest-export")) shouldBe empty
    }
  }
}

class S3NewestObjectSourceSpec extends AnyWordSpec with S3ObjectSourceFixture with NewestObjectSourceBehaviours

class GcsNewestObjectSourceSpec extends AnyWordSpec with GcsObjectSourceFixture with NewestObjectSourceBehaviours
