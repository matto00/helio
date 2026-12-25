package com.helio.services.sources

import com.helio.domain.connectors.{FakeObject, MultiObjectHarness}
import com.helio.services.ServiceError
import org.apache.pekko.http.scaladsl.model.{HttpResponse, StatusCodes}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.wordspec.AnyWordSpec

/** HEL-587 task 1.1: guards that pass on the base commit and must keep passing, for both vendors: a refresh of a single-object or prefix source (the
 *  `same` mode) replaces the stored schema on the same source row, and a refused refresh leaves that schema as it was. */
trait ObjectSourceRefreshGuards extends BeforeAndAfterAll { this: AnyWordSpec with ObjectSourceServiceFixture with MultiObjectHarness =>

  override def beforeAll(): Unit = { super.beforeAll(); startFixture() }
  override def afterAll(): Unit = { stopFixture(); super.afterAll() }

  private def serveOne(key: String, body: String): Unit = serve(Seq(FakeObject(key, body)), 1000, _ => None, None)

  "a same-mode refresh" should {
    "replace a single object's schema on the same source row" in {
      serveOne("data.csv", "a\n1\n")
      val id     = created("single-refresh", "data.csv", None)
      val before = sourceCount()
      serveOne("data.csv", "a,b\n1,2\n")
      await(service.refresh(id, user, unit())).isRight shouldBe true
      schemaNames(id) shouldBe Set("a", "b")
      sourceCount() shouldBe before
    }

    "replace a prefix source's schema with that of every matching object" in {
      serveOne("p/1.csv", "a\n1\n")
      val id     = created("prefix-refresh")
      val before = sourceCount()
      serve(Seq(FakeObject("p/1.csv", "a\n1\n"), FakeObject("p/2.csv", "b\n2\n")), 1000, _ => None, None)
      await(service.refresh(id, user, unit())).isRight shouldBe true
      schemaNames(id) shouldBe Set("a", "b")
      sourceCount() shouldBe before
    }

    "leave a single object's stored schema when the read is refused" in {
      serveOne("data.csv", "a\n1\n")
      val id = created("single-refused", "data.csv", None)
      serve(Seq(FakeObject("data.csv", "zzz\n1\n")), 1000, _ => Some(HttpResponse(StatusCodes.Forbidden)), None)
      await(service.refresh(id, user, unit())).left.toOption.get shouldBe a[ServiceError.UnprocessableEntity]
      schemaNames(id) shouldBe Set("a")
    }

    "leave a prefix source's stored schema when the listing is refused" in {
      serveOne("p/1.csv", "a\n1\n")
      val id = created("prefix-refused")
      serve(Seq(FakeObject("p/1.csv", "zzz\n1\n")), 1000, _ => None, Some(403))
      await(service.refresh(id, user, unit())).left.toOption.get shouldBe a[ServiceError.UnprocessableEntity]
      schemaNames(id) shouldBe Set("a")
    }
  }
}

class S3ObjectSourceRefreshGuardSpec extends AnyWordSpec with S3ObjectSourceFixture with ObjectSourceRefreshGuards

class GcsObjectSourceRefreshGuardSpec extends AnyWordSpec with GcsObjectSourceFixture with ObjectSourceRefreshGuards
