package com.helio.api.routes.sources

import com.helio.api.protocols.sources.InferredFieldResponse
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldOf
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.DataSourceId
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import com.helio.testsupport.{CountingDataSource, TwoUserRlsApiFixture}
import org.apache.pekko.http.scaladsl.model.HttpMethods
import org.apache.pekko.http.scaladsl.server.Route
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.sql.Timestamp
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2239 task 1.4: what `GET /api/data-sources` costs before the change (time, statements, body bytes) for 200 ordinary sources and for 1 and 3
 *  Sleeper-sized ones (SYNTHETIC: 656,710 columns of 16 characters), and what the design D5 bucket read costs at several bucket sizes N. A measurement,
 *  never part of the default run: gated by `HELIO_WIDE_LIST_EVIDENCE_PATH`. The two SQL statements here are PROTOTYPES, test code only; the element
 *  serialization beside them stands in for the writer's cost. */
class WideSchemaListMeasureSpec extends TwoUserRlsApiFixture {

  private val evidencePath = sys.env.get("HELIO_WIDE_LIST_EVIDENCE_PATH")

  private val statements = new AtomicInteger(0)

  override protected def wrapPool(role: Option[String], ds: DataSource): DataSource =
    if (role.isDefined) CountingDataSource.wrap(ds, statements) else ds

  private val Columns = 656710

  private def append(text: String): Unit =
    Files.write(Paths.get(evidencePath.get), (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)

  private def seed(owner: String, count: Int, columns: Int, nameLength: Int): Vector[String] =
    Vector.tabulate(count) { n =>
      val id     = UUID.randomUUID().toString
      val prefix = nameLength - 7
      Await.result(privilegedDb.run(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
               VALUES ($id, ${s"s-$n"}, 'dataset', '{}'::jsonb, $owner::uuid, now(), now(),
                       (SELECT jsonb_agg(jsonb_build_object('name', left('sleeper_f' || repeat('x', 200), $prefix) || lpad(i::text, 7, '0'), 'type', 'integer', 'nullable', false) ORDER BY i)
                          FROM generate_series(1, $columns) AS g(i)))"""
      ), 3.minutes)
      id
    }

  private def listOnce(owner: String): String = {
    statements.set(0)
    val started = System.nanoTime
    val handler = Route.toFunction(routes)(system)
    val (status, bytes) = Await.result(
      handler(req(HttpMethods.GET, "/api/data-sources?limit=200", owner)).flatMap { r =>
        r.entity.withoutSizeLimit.dataBytes.runFold(0L)(_ + _.length).map(b => (r.status.intValue, b))
      }(executor), 3.minutes)
    s"status=$status ms=${(System.nanoTime - started) / 1000000L} statements=${statements.get} bytes=$bytes"
  }

  private def timed[T](f: => T): (T, Long) = { val t = System.nanoTime; val r = f; (r, (System.nanoTime - t) / 1000000L) }

  /** The name's length in UTF-16 units, as HEL-2238's precount writes it. */
  private val Utf16Length = """2 * length(e.v->>'name') - length(regexp_replace(e.v->>'name', '[\U00010000-\U0010FFFF]', '', 'g'))"""

  /** The same value; the regexp runs only for a name with a character outside ASCII (byte length differs from length). */
  private val Utf16LengthAsciiFirst =
    s"CASE WHEN octet_length(e.v->>'name') = length(e.v->>'name') THEN length(e.v->>'name') ELSE $Utf16Length END"

  /** PROTOTYPE of D5's precount: per source and per bucket of `n` ordinals, the columns and the UTF-16 name characters, with the row's `updated_at`. */
  private def precount(owner: String, n: Int, nameLength: String = Utf16Length): Vector[(String, Timestamp, Int, Int, Long)] = {
    val action = SimpleDBIO[Vector[(String, Timestamp, Int, Int, Long)]] { session =>
      val stmt = session.connection.prepareStatement(
        s"""SELECT d.id, d.updated_at, COALESCE(((e.ord - 1) / ?)::int, 0), count(e.v)::int,
           |       COALESCE(sum($nameLength), 0)::bigint
           |FROM data_sources d
           |LEFT JOIN LATERAL jsonb_array_elements(d.inferred_schema) WITH ORDINALITY AS e(v, ord) ON true
           |WHERE d.owner_id = ?::uuid
           |GROUP BY 1, 2, 3 ORDER BY 1, 3""".stripMargin)
      try {
        stmt.setInt(1, n); stmt.setString(2, owner)
        val rs  = stmt.executeQuery()
        val out = Vector.newBuilder[(String, Timestamp, Int, Int, Long)]
        while (rs.next()) out += ((rs.getString(1), rs.getTimestamp(2), rs.getInt(3), rs.getInt(4), rs.getLong(5)))
        out.result()
      } finally stmt.close()
    }
    Await.result(privilegedDb.run(action), 3.minutes)
  }

  /** PROTOTYPE of D5's bucket statement: several whole lists or ordinal ranges in one statement, each required to still have the precount's version,
   *  streamed in (slot, ordinal) order. */
  private val BucketSql =
    """SELECT b.k, e.v->>'name', e.v->>'type', CASE WHEN jsonb_typeof(e.v->'nullable') = 'boolean' THEN (e.v->>'nullable')::boolean END
      |FROM unnest(?::text[], ?::int[], ?::int[], ?::timestamptz[]) WITH ORDINALITY AS b(id, lo, hi, version, k)
      |JOIN data_sources d ON d.id = b.id AND d.owner_id = ?::uuid AND d.updated_at = b.version
      |CROSS JOIN LATERAL jsonb_array_elements(jsonb_path_query_array(d.inferred_schema, '$[$lo to $hi]', jsonb_build_object('lo', b.lo, 'hi', b.hi)))
      |     WITH ORDINALITY AS e(v, ord)
      |ORDER BY b.k, e.ord""".stripMargin

  private final case class Slot(id: String, lo: Int, hi: Int, version: Timestamp)

  private def bucket(owner: String, slots: Vector[Slot]): Vector[SchemaField] = {
    val action = SimpleDBIO[Vector[SchemaField]] { session =>
      val c    = session.connection
      val stmt = c.prepareStatement(BucketSql)
      try {
        stmt.setFetchSize(2000)
        stmt.setArray(1, c.createArrayOf("text", slots.map(_.id: AnyRef).toArray))
        stmt.setArray(2, c.createArrayOf("int4", slots.map(s => Int.box(s.lo): AnyRef).toArray))
        stmt.setArray(3, c.createArrayOf("int4", slots.map(s => Int.box(s.hi): AnyRef).toArray))
        stmt.setArray(4, c.createArrayOf("timestamptz", slots.map(_.version: AnyRef).toArray))
        stmt.setString(5, owner)
        val rs  = stmt.executeQuery()
        val out = Vector.newBuilder[SchemaField]
        while (rs.next()) {
          val name     = rs.getString(2)
          val flag     = rs.getBoolean(4)
          val nullable = if (rs.wasNull()) None else Some(flag)
          out += schemaFieldOf(name, rs.getString(3).intern(), nullable)
        }
        out.result()
      } finally stmt.close()
    }
    Await.result(privilegedDb.run(action.transactionally), 3.minutes)
  }

  /** The response's own element format, so the bytes and the cost are those of the body. */
  private def serialized(fields: Vector[SchemaField]): Long =
    fields.grouped(1000).map(g => InferredFieldResponse.fromDomain(g, legacyNullable = false).iterator
      .map(f => inferredFieldResponseFormat.write(f).compactPrint.getBytes(StandardCharsets.UTF_8).length + 1L).sum).sum

  /** All of a user's lists the way the writer would read them: one precount, then whole lists and ordinal ranges packed into buckets of `n` columns. */
  private def measureBuckets(label: String, owner: String, n: Int): Unit = {
    val (counts, precountMs) = timed(precount(owner, n))
    val slots = counts.collect { case (id, version, k, columns, _) if columns > 0 => (Slot(id, k * n, k * n + columns - 1, version), columns) }
    val packed = slots.foldLeft(Vector.empty[(Vector[Slot], Int)]) { case (acc, (slot, columns)) =>
      acc.lastOption match {
        case Some((ss, total)) if total + columns <= n => acc.init :+ ((ss :+ slot, total + columns))
        case _                                         => acc :+ ((Vector(slot), columns))
      }
    }
    var read = 0L; var bytes = 0L; var queryMs = 0L; var writeMs = 0L; var worstMs = 0L
    packed.foreach { case (ss, _) =>
      val (fields, q) = timed(bucket(owner, ss))
      val (b, w)      = timed(serialized(fields))
      read += fields.size; bytes += b; queryMs += q; writeMs += w; worstMs = math.max(worstMs, q)
    }
    append(s"BUCKETS $label N=$n: precount ${precountMs} ms; ${packed.size} bucket statements; columns read $read of ${counts.map(_._4.toLong).sum}; " +
      s"query+decode $queryMs ms (slowest bucket $worstMs ms); element JSON $writeMs ms ($bytes bytes); total ${precountMs + queryMs + writeMs} ms")
    read shouldBe counts.map(_._4.toLong).sum
  }

  /** `sizeSql` as stage 4 had it (the array expanded once per use of the inlined shape check), beside the repository's statement, over one wide source. */
  private def measureSizeStatement(owner: String): Unit = {
    val id = Await.result(privilegedDb.run(sql"SELECT id FROM data_sources WHERE owner_id = $owner::uuid".as[String].head), 1.minute)
    val before = sql"""SELECT CASE WHEN shape.ok THEN jsonb_array_length(d.inferred_schema) ELSE 0 END,
             CASE WHEN shape.ok THEN (SELECT COALESCE(SUM(#$Utf16LengthAsciiFirst), 0) FROM jsonb_array_elements(d.inferred_schema) AS e(v)) ELSE 0 END
      FROM data_sources d,
           LATERAL (SELECT CASE WHEN jsonb_typeof(d.inferred_schema) = 'array' THEN NOT EXISTS (
                      SELECT 1 FROM jsonb_array_elements(d.inferred_schema) AS c(v)
                      WHERE jsonb_typeof(v) <> 'object' OR jsonb_typeof(v->'name') IS DISTINCT FROM 'string' OR jsonb_typeof(v->'type') IS DISTINCT FROM 'string')
                    ELSE false END AS ok) AS shape
      WHERE d.id = $id""".as[(Int, Long)].head
    val repo = new DataSourceRepository(new DbContext(privilegedDb, privilegedDb)(executor))(executor)
    (1 to 3).foreach { i =>
      val (old, oldMs)   = timed(Await.result(privilegedDb.run(before), 1.minute))
      val (size, newMs)  = timed(Await.result(repo.storedSchemaSizes(Set(DataSourceId(id)), SchemaScope.Internal), 1.minute)(DataSourceId(id)))
      append(s"SIZE 1 wide run $i: earlier statement $oldMs ms; current $newMs ms; same counts: ${old == ((size.columns, size.nameChars))}")
    }
  }

  "the sources list before the change" should {
    "be measured, with the bucket read prototype" in {
      if (evidencePath.isEmpty) cancel("set HELIO_WIDE_LIST_EVIDENCE_PATH")
      append(s"== synthetic rows; maxHeap=${Runtime.getRuntime.maxMemory / 1048576} MiB cpus=${Runtime.getRuntime.availableProcessors} java=${System.getProperty("java.version")}")
      seed(userA, 200, 100, 32)
      seed(userB, 1, Columns, 16)
      seed(userC, 3, Columns, 16)
      Seq("200 narrow (100 columns of 32)" -> userA, "1 wide" -> userB, "3 wide" -> userC).foreach { case (label, owner) =>
        (1 to 3).foreach { i =>
          append(s"LIST $label run $i: ${try listOnce(owner) catch { case e: Throwable => s"FAILED ${e.getClass.getName}: ${e.getMessage}" }}")
        }
      }
      measureSizeStatement(userB)
      Seq(10000, 25000, 50000, 100000).foreach(n => measureBuckets("1 wide", userB, n))
      measureBuckets("3 wide", userC, 50000)
      measureBuckets("200 narrow", userA, 50000)
      Seq(userB -> "1 wide", userC -> "3 wide").foreach { case (owner, label) =>
        (1 to 3).foreach { i =>
          val (a, asToday)    = timed(precount(owner, 50000))
          val (b, asciiFirst) = timed(precount(owner, 50000, Utf16LengthAsciiFirst))
          append(s"PRECOUNT $label run $i: regexp on every name $asToday ms; ASCII-first $asciiFirst ms; same counts: ${a.map(_._5) == b.map(_._5)}")
        }
      }
    }
  }
}
