package com.helio.domain.connectors

import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-583 task 1.2: a prefix or glob source over a fake bucket, the same expectations for Cloud Storage and S3. */
trait MultiObjectReadBehaviours extends Matchers { this: AnyWordSpec with MultiObjectHarness =>

  protected def listPermission: String

  protected def csv(key: String, rows: String*): FakeObject = FakeObject(key, ("id,name" +: rows).mkString("", "\n", "\n"))

  protected def rowsOf(out: Either[String, FetchOutcome]): Vector[JsObject] = out match {
    case Right(o)  => o.rows.map(_.asJsObject)
    case Left(err) => fail(s"the read failed: $err")
  }

  private def serveAll(objects: FakeObject*): Unit = serve(objects, 1000, _ => None, None)

  "a prefix source" should {
    "return the rows of every matching object in key order, skipping folder keys and zero-byte objects" in {
      serveAll(csv("exports/b.csv", "2,b"), csv("exports/a.csv", "1,a"), csv("exports/c.csv", "3,c"), FakeObject("exports/", ""),
        FakeObject("exports/_SUCCESS", ""), csv("other/x.csv", "9,x"))
      rowsOf(fetch("exports/", Some("prefix"))).map(_.fields("id")) shouldBe Vector(JsString("1"), JsString("2"), JsString("3"))
      listRequestCount shouldBe 1
      contentKeys.sorted shouldBe List("exports/a.csv", "exports/b.csv", "exports/c.csv")
    }

    "follow the listing's pages" in {
      serve((1 to 7).map(i => csv(s"p/$i.csv", s"$i,x")), 3, _ => None, None)
      rowsOf(fetch("p/", Some("prefix"))).size shouldBe 7
      listRequestCount shouldBe 3
    }

    "give every row the union of the columns, a missing one null" in {
      serveAll(FakeObject("d/a.json", """[{"id":1,"a":"x"}]"""), FakeObject("d/b.json", """[{"id":2,"b":"y"}]"""))
      rowsOf(fetch("d/", Some("prefix"))) shouldBe Vector(
        JsObject("id" -> JsNumber(1), "a" -> JsString("x"), "b" -> JsNull),
        JsObject("id" -> JsNumber(2), "a" -> JsNull, "b" -> JsString("y"))
      )
    }

    "flatten before filling, so a nested field makes no stray column" in {
      serveAll(FakeObject("d/a.json", """[{"a":{"x":1}}]"""), FakeObject("d/b.json", """[{"id":2}]"""))
      rowsOf(fetch("d/", Some("prefix"))).map(_.fields.keySet) shouldBe Vector(Set("a.x", "id"), Set("a.x", "id"))
    }

    "refuse a column that is a number in one object and text in another, quoting no name" in {
      serveAll(FakeObject("d/a.json", """[{"secretcol":1}]"""), FakeObject("d/b.json", """[{"secretcol":"one"}]"""))
      val err = fetch("d/", Some("prefix")).left.toOption.getOrElse(fail("expected a refusal"))
      err should startWith("Object 2 (in name order): ")
      err should not include "secretcol"
      err should not include "d/b"
    }

    "fail with a message, never zero rows, when nothing matches" in {
      serveAll(csv("other/x.csv", "9,x"))
      fetch("exports/", Some("prefix")).left.toOption.getOrElse(fail("expected a refusal")) should include("No object matches")
    }

    "read the first 200 of 201 objects and say it was cut" in {
      serveAll((1 to 201).map(i => csv(f"p/$i%03d.csv", s"$i,x")): _*)
      val out = fetch("p/", Some("prefix"))
      rowsOf(out).size shouldBe 200
      out.toOption.get.truncated shouldBe true
    }

    "read exactly 200 objects without saying it was cut" in {
      serveAll((1 to 200).map(i => csv(f"p/$i%03d.csv", s"$i,x")): _*)
      val out = fetch("p/", Some("prefix"))
      rowsOf(out).size shouldBe 200
      out.toOption.get.truncated shouldBe false
    }

    "stop at the object that fills the row cap" in {
      serveAll((1 to 30).map(i => csv(f"p/$i%02d.csv", s"$i,x", s"$i,y")): _*)
      val out = fetch("p/", Some("prefix"), maxRows = 3)
      rowsOf(out).size shouldBe 3
      out.toOption.get.truncated shouldBe true
      contentKeys.map(_.substring(2, 4).toInt).max should be <= 9
    }

    "fail the whole read when a listed version is gone" in {
      serve(Seq(csv("p/a.csv", "1,a"), csv("p/b.csv", "2,b")), 1000, o => if (o.key == "p/b.csv") Some(changedAnswer) else None, None)
      fetch("p/", Some("prefix")).left.toOption.getOrElse(fail("expected a refusal")) should include("changed or removed while the source was read")
    }

    "name the missing permission when the listing is refused" in {
      serve(Seq(csv("p/a.csv", "1,a")), 1000, _ => None, Some(403))
      val err = fetch("p/", Some("prefix")).left.toOption.getOrElse(fail("expected a refusal"))
      err should include(listPermission)
      err should not include "UPSTREAM-SECRET-BODY"
      test("p/", Some("prefix")).left.toOption.getOrElse(fail("expected a refusal")) should include(listPermission)
    }

    "infer the columns of every object a run reads" in {
      serveAll(FakeObject("d/a.json", """[{"id":1}]"""), FakeObject("d/b.json", """[{"extra":true}]"""))
      val schema = infer("d/", Some("prefix")).toOption.getOrElse(fail("expected a schema"))
      schema.fields.map(f => f.name -> f.nullable).toMap shouldBe Map("id" -> true, "extra" -> true)
    }
  }

  "a glob source" should {
    "not cross a folder unless asked" in {
      serveAll(csv("exports/a.csv", "1,a"), csv("exports/old/b.csv", "2,b"), csv("exports/a.txt", "3,c"))
      rowsOf(fetch("exports/*.csv", Some("glob"))).map(_.fields("id")) shouldBe Vector(JsString("1"))
      rowsOf(fetch("exports/**.csv", Some("glob"))).map(_.fields("id")) shouldBe Vector(JsString("1"), JsString("2"))
    }
  }

  "a source without objectMatch" should {
    "read the one object its key names, star and all, with no list request" in {
      serveAll(csv("data/a*b.csv", "1,a"), csv("data/axb.csv", "2,b"))
      rowsOf(fetch("data/a*b.csv", None)).map(_.fields("id")) shouldBe Vector(JsString("1"))
      listRequestCount shouldBe 0
    }
  }

  /** What the vendor answers when a pinned version is no longer there. */
  protected def changedAnswer: HttpResponse
}

class GcsMultiObjectReadSpec extends AnyWordSpec with GcsMultiObjectHarness with MultiObjectReadBehaviours {
  protected def listPermission: String = "storage.objects.list"
  protected def changedAnswer          = status(404)
}

class S3MultiObjectReadSpec extends AnyWordSpec with S3MultiObjectHarness with MultiObjectReadBehaviours {
  protected def listPermission: String = "s3:ListBucket"
  protected def changedAnswer          = status(412)
}
