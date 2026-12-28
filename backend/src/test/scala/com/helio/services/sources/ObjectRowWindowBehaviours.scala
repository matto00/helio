package com.helio.services.sources

import com.helio.domain.connectors.{FakeObject, MultiObjectHarness}
import com.helio.domain.model.DataSourceId
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-2284: a one-object `gcs` or `s3` source whose columns, shapes or types only settle after row 100. `/infer`, the schema at create, the schema
 *  after a refresh, the preview and a run must all come from the rows a run reads. */
trait ObjectRowWindowBehaviours {
  this: AnyWordSpec with ObjectSourceServiceFixture with MultiObjectHarness with ObjectPreviewColumnsBehaviours =>

  /** Column name to (type, nullable). */
  private type Schema = Map[String, (String, Boolean)]

  /** The stored column types (a stored schema keeps no nullability; `/infer` reports it). */
  private def storedTypes(id: DataSourceId): Map[String, String] = {
    val raw = await(db.run(sql"SELECT inferred_schema::text FROM data_sources WHERE id = ${id.value}".as[String].head))
    raw.parseJson.asInstanceOf[JsArray].elements.map { field =>
      field.asJsObject.getFields("name", "type") match {
        case Seq(JsString(name), JsString(dataType)) => name -> dataType
        case _                                       => fail(s"unreadable field: $field")
      }
    }.toMap
  }

  private def inferred(key: String, rowCap: Option[Int] = None): Schema =
    inferWith(configJson(key, None, None, rowCap)).fold(err => fail(s"infer failed: ${err.message}"), _.fields)
      .map(f => f.name -> (f.dataType -> f.nullable)).toMap

  private def refreshed(id: DataSourceId): Map[String, String] = {
    await(service.refresh(id, user, unit())).fold(err => fail(s"refresh failed: ${err.message}"), identity)
    storedTypes(id)
  }

  /** `/infer`, the stored types at create, the preview's columns, a run's columns and the stored types after a refresh, compared as one value.
   *  The bucket still serves the file `id` was created over, at `key`. */
  private def agree(id: DataSourceId, key: String, expected: Schema): Unit = {
    val types = expected.map { case (name, (dataType, _)) => name -> dataType }
    (inferred(key), storedTypes(id), columns(previewRows(id)), runColumns(id), refreshed(id)) shouldBe
      ((expected, types, expected.keySet, expected.keySet, types))
  }

  private def agreeOver(name: String, key: String, body: String, expected: Schema): Unit = agree(singleSource(name, key, body), key, expected)

  private def agreeOverParquet(name: String, bytes: Array[Byte], expected: Schema): Unit = {
    val key = "d/data.parquet"
    serve(Seq(FakeObject(key, "", binary = Some(bytes))), 1000, _ => None, None)
    agree(DataSourceId(create(name, key, None).fold(err => fail(s"create failed: ${err.message}"), identity).source.id), key, expected)
  }

  private def jsonArray(rows: Seq[String]): String = rows.mkString("[", ",", "]")
  private def lines(rows: Seq[String]): String     = rows.mkString("\n")

  private def rows150(row: Int => String): Seq[String] = (1 to 150).map(i => s"""{"id":$i,${row(i)}}""")

  private val id: (String, (String, Boolean)) = "id" -> ("integer" -> false)

  private def zipFrom120(i: Int): String = if (i < 120) """"address":{"city":"Oslo"}""" else """"address":{"city":"Oslo","zip":"0150"}"""

  private val LateZip: Schema = Map(id, "address.city" -> ("string" -> false), "address.zip" -> ("string" -> true))

  "a one-object file longer than 100 rows" should {
    "give every path a nested column that starts in row 120, as a JSON array" in {
      agreeOver("late-json", "d/data.json", jsonArray(rows150(zipFrom120)), LateZip)
    }

    "give every path a nested column that starts in row 120, as NDJSON" in {
      agreeOver("late-ndjson", "d/data.ndjson", lines(rows150(zipFrom120)), LateZip)
    }

    "make one column of an object that is a struct over 100 rows and a map over 150" in {
      val body = jsonArray(rows150(i => if (i <= 100) """"tags":{"a":1,"b":2}""" else s""""tags":{"k$i":1}"""))
      agreeOver("late-map", "d/data.json", body, Map(id, "tags" -> ("string" -> false)))
    }

    "make separate columns of an object that is a map over 100 rows and a struct over 150" in {
      val all  = (0 to 9).map(k => s""""k$k":1""").mkString("{", ",", "}")
      val body = jsonArray(rows150(i => if (i <= 100) s""""tags":{"k${i % 10}":1}""" else s""""tags":$all"""))
      agreeOver("late-struct", "d/data.json", body, (0 to 9).map(k => s"tags.k$k" -> ("integer" -> true)).toMap + id)
    }

    "type a column by a text in row 120 after numbers" in {
      val body = jsonArray(rows150(i => if (i < 120) s""""v":$i""" else """"v":"soon""""))
      agreeOver("late-type", "d/data.json", body, Map(id, "v" -> ("string" -> false)))
    }

    "mark a field nullable that is missing only from row 120" in {
      val body = jsonArray(rows150(i => if (i == 120) """"k":0""" else """"k":0,"v":1"""))
      agreeOver("late-null", "d/data.json", body, Map(id, "k" -> ("integer" -> false), "v" -> ("integer" -> true)))
    }

    "type a CSV column by its text in row 120, and mark a cell empty only there nullable" in {
      val body = lines("id,when,gap" +: (1 to 150).map(i => if (i == 120) s"$i,soon," else s"$i,2026-01-01,x"))
      agreeOver("late-csv", "d/data.csv", body, Map("id" -> ("string" -> false), "when" -> ("string" -> false), "gap" -> ("string" -> true)))
    }

    "type Parquet columns by values after row 100: null then a number, whole then fractional" in {
      val bytes = ParquetRowFiles.write("message r { required int64 id; optional int64 n; required double f; }", 150) { (i, row) =>
        row.append("id", i.toLong)
        if (i > 100) row.append("n", i.toLong)
        row.append("f", if (i < 120) 1.0 else 1.5)
      }
      agreeOverParquet("late-parquet", bytes, Map(id, "n" -> ("integer" -> true), "f" -> ("float" -> false)))
    }

    "make one column of a Parquet MAP whose keys change after row 100" in {
      val schema = "message r { required int64 id; required group m (MAP) { repeated group key_value " +
        "{ required binary key (UTF8); required int64 value; } } }"
      val bytes = ParquetRowFiles.write(schema, 150) { (i, row) =>
        row.append("id", i.toLong)
        val map = row.addGroup("m")
        (if (i <= 100) Seq("a", "b") else Seq(s"k$i")).foreach(k => map.addGroup("key_value").append("key", k).append("value", 1L))
      }
      agreeOverParquet("late-parquet-map", bytes, Map(id, "m" -> ("string" -> false)))
    }
  }

  private def capNotice(cap: Int): String =
    s"The file holds more rows than the $cap-row run cap. Pipeline runs over this source will read only the first $cap rows, " +
      "and a column that starts later is not listed."

  /** (create's `rowCapNotice`, `/infer`'s `readNotice`) and the column names every path lists, under a row cap of 120. */
  private def underCap120(name: String, rows: Int): ((Option[String], Option[String]), Set[String]) = {
    val key  = "d/data.json"
    val body = jsonArray((1 to rows).map(i => if (i <= 120) s"""{"id":$i}""" else s"""{"id":$i,"late":1}"""))
    serveFile(key, body)
    val response = create(name, key, None, rowCap = Some(120)).fold(err => fail(err.message), identity)
    val source   = DataSourceId(response.source.id)
    val infer    = inferWith(configJson(key, None, None, Some(120))).fold(err => fail(err.message), identity)
    val listed = Seq(infer.fields.map(_.name).toSet, storedTypes(source).keySet, columns(previewRows(source)), runColumns(source), refreshed(source).keySet)
    listed.distinct should have size 1
    ((response.rowCapNotice, infer.readNotice), listed.head)
  }

  "a one-object file and the row cap" should {
    "leave out a column that starts one row past the cap on every path, and say so at create and infer" in {
      underCap120("cap-cut", 121) shouldBe (((Some(capNotice(120)), Some(capNotice(120))), Set("id")))
    }

    "say nothing for a file of exactly the cap" in {
      underCap120("cap-exact", 120) shouldBe (((None, None), Set("id")))
    }
  }

  "inferring and previewing one file" should {
    "each make one stat and one content request" in {
      val key = "d/data.json"
      serveFile(key, jsonArray((1 to 150).map(i => s"""{"id":$i}""")))
      infer(key, None).isRight shouldBe true
      (statKeys, contentKeys, requestCount) shouldBe ((List(key), List(key), 2))
      serveFile(key, jsonArray((1 to 150).map(i => s"""{"id":$i}""")))
      preview(key, None).isRight shouldBe true
      (statKeys, contentKeys, requestCount) shouldBe ((List(key), List(key), 2))
    }
  }

  "a saved source whose stored schema lacks a late column" should {
    "have it in the preview and a run at once, and in the stored schema after a refresh" in {
      val source = singleSource("stale", "d/data.json", jsonArray(rows150(zipFrom120)))
      await(db.run(sqlu"""UPDATE data_sources SET inferred_schema =
        '[{"name":"id","type":"integer"},{"name":"address.city","type":"string"}]'::jsonb WHERE id = ${source.value}"""))
      columns(previewRows(source)) shouldBe LateZip.keySet
      runColumns(source) shouldBe LateZip.keySet
      storedTypes(source).keySet shouldBe Set("id", "address.city")
      refreshed(source).keySet shouldBe LateZip.keySet
    }
  }

  "the other modes" should {
    val late = jsonArray(rows150(zipFrom120))

    Seq(("a prefix", "p/", Some("prefix"), None), ("a pattern", "p/*.json", Some("glob"), None), ("the newest object", "p/", Some("prefix"), Some("newest")))
      .zipWithIndex.foreach { case ((label, key, objectMatch, refreshMode), n) =>
        s"give every path a column that starts in row 120, through $label" in {
          serveFile("p/data.json", late)
          val response = create(s"late-mode-$n", key, objectMatch, refreshMode).fold(err => fail(err.message), identity)
          val source   = DataSourceId(response.source.id)
          val infer    = inferWith(configJson(key, objectMatch, refreshMode, None)).fold(err => fail(err.message), identity)
          Seq(infer.fields.map(_.name).toSet, storedTypes(source).keySet, columns(previewRows(source)), runColumns(source), refreshed(source).keySet)
            .distinct shouldBe Seq(LateZip.keySet)
        }
      }
  }

  /** One column of its own per row, so the number of columns a path lists is the number of rows it read:
   *  (`/infer`, create, preview, run, refresh). */
  private def rowsRead(name: String, rowCap: Option[Int]): (Int, Int, Int, Int, Int) = {
    val key = "d/data.json"
    serveFile(key, jsonArray((1 to 150).map(i => f"""{"r$i%03d":1}""")))
    val source = DataSourceId(create(name, key, None, rowCap = rowCap).fold(err => fail(err.message), identity).source.id)
    (inferred(key, rowCap).size, storedTypes(source).size, columns(previewRows(source)).size, runColumns(source).size, refreshed(source).size)
  }

  "the rows a one-object source reads (infer, create, preview, run, refresh)" should {
    "be the whole file under the default row cap" in {
      rowsRead("rows-default", None) shouldBe ((150, 150, 150, 150, 150))
    }

    "be exactly the row cap on every path" in {
      rowsRead("rows-capped", Some(120)) shouldBe ((120, 120, 120, 120, 120))
    }
  }
}
