package com.helio.services.sources

import com.helio.domain.connectors._
import com.helio.domain.engine.SourceReadLimitException
import com.helio.domain.model.SqlSourceConfig
import com.helio.infrastructure.persistence.sources.SqlSettingsChange
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import java.util.concurrent.{CyclicBarrier, TimeUnit}
import scala.concurrent.duration._
import scala.concurrent.{Future, blocking}

/** HEL-2279 D3: syncs of one source at the same moment, clearing and edits in between, and syncs that fail. */
class SqlSyncServiceRaceSpec extends AnyWordSpec with Matchers with SqlSyncServiceFixture {

  private def numbered(ids: Int*): String = {
    val table = newTable("id int")
    ids.foreach(i => exec(s"INSERT INTO $table VALUES ($i)"))
    table
  }

  /** Runs `step` between the read and the write of the syncs it names, by their number from 1. */
  private def between(step: Int => Unit): () => Future[Unit] = {
    val calls = new AtomicInteger
    () => Future(blocking(step(calls.incrementAndGet())))
  }

  "two backends" should {
    "store every row exactly once while rows are being added, and neither fails" in {
      val table  = numbered()
      val source = newSource(s"SELECT * FROM $table")
      sync(source)
      val done = new AtomicBoolean(false)
      // One writer, so that values are committed in order; several rows share each value.
      val writer = Future(blocking {
        (1 to 240).foreach { i =>
          exec(s"INSERT INTO $table VALUES (${i / 3})")
          Thread.sleep(3)
        }
        done.set(true)
      })
      def syncing(by: SqlSyncService): Future[Int] = Future(blocking {
        var rounds = 0
        while (!done.get()) { sync(source, by); rounds += 1 }
        rounds
      })
      val one = syncing(service())
      val two = syncing(service(otherRepo()))
      await(writer)
      await(one) should be > 2
      await(two) should be > 2
      sync(source)
      ids(source) shouldBe (1 to 240).toVector.map(_ / 3)
    }

    "not both write what each of them read at the same moment" in {
      val other = otherRepo()
      (1 to 25).foreach { round =>
        val table  = numbered(1, 2, 3)
        val source = newSource(s"SELECT * FROM $table")
        val both   = new CyclicBarrier(2)
        // Both reads are done before either write starts; a retry does not wait.
        def meeting(): () => Future[Unit] = between(n => if (n == 1) { both.await(20, TimeUnit.SECONDS); () })
        val a = service(beforeWrite = meeting()).sync(source)
        val b = service(other, beforeWrite = meeting()).sync(source)
        await(a.zip(b))
        withClue(s"round $round: ")(ids(source) shouldBe Vector(1, 2, 3))
      }
    }
  }

  "a sync" should {
    "not store a read that a clearing made out of date, and read again" in {
      val table  = numbered(1)
      val source = newSource(s"SELECT * FROM $table")
      val slow = service(beforeWrite = between { n =>
        if (n == 1) {
          await(repo.startSqlSourceOver(user, source.id))
          exec(s"DELETE FROM $table", s"INSERT INTO $table VALUES (7)")
        }
      })
      sync(source, slow)
      ids(source) shouldBe Vector(7)
    }

    "store nothing twice when the source was started over and synced again during its read" in {
      val table  = numbered(1, 2)
      val source = newSource(s"SELECT * FROM $table")
      sync(source)
      val other = service(otherRepo())
      val slow = service(beforeWrite = between { n =>
        if (n == 1) {
          await(repo.startSqlSourceOver(user, source.id))
          await(other.sync(source))
        }
      })
      sync(source, slow)
      ids(source) shouldBe Vector(1, 2)
    }

    "use the store after losing twice to syncs that were at least as fresh" in {
      val table  = numbered(1)
      val source = newSource(s"SELECT * FROM $table")
      val other  = service(otherRepo())
      val slow = service(beforeWrite = between { n =>
        exec(s"INSERT INTO $table VALUES (${n + 1})")
        await(other.sync(source))
      })
      sync(source, slow)
      ids(source) shouldBe Vector(1, 2, 3)
      state(source).syncVersion shouldBe 2L
    }

    "be refused after a second loss to a clearing, so a run never goes on with an emptied store" in {
      val table  = numbered(1)
      val source = newSource(s"SELECT * FROM $table")
      val other  = service(otherRepo())
      val slow = service(beforeWrite = between { n =>
        if (n == 1) await(other.sync(source)) else await(repo.startSqlSourceOver(user, source.id))
        ()
      })
      refusal(source, slow) shouldBe named(ColumnReadAnswer.ChangedWhileRead)
      stored(source) shouldBe empty
    }

    "be refused when the query, the column or the mode changed during it" in {
      Vector[SqlSourceConfig => SqlSourceConfig](
        c => c.copy(query = c.query + " WHERE id > 0"), c => c.copy(cursorColumn = Some("other")), c => c.copy(syncMode = None, cursorColumn = None)
      ).foreach { change =>
        val source = newSource(s"SELECT * FROM ${numbered(1)}")
        val slow = service(beforeWrite = between { _ =>
          await(repo.writeSqlSettings(user, source.id, source.config,
            SqlSettingsChange(change(source.config), None, clearStoredRows = false, Instant.now())))
          ()
        })
        refusal(source, slow) shouldBe named(ColumnReadAnswer.ChangedWhileRead)
        stored(source) shouldBe empty
      }
    }

    "save nothing when its write fails, and the next one stores the same rows once" in {
      val table  = numbered(1, 2)
      val source = newSource(s"SELECT * FROM $table")
      await(helioDb.run(sqlu"""CREATE OR REPLACE FUNCTION fail_sync_write() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''boom''; END'"""))
      await(helioDb.run(sqlu"""CREATE TRIGGER fail_write BEFORE UPDATE ON source_row_state FOR EACH ROW
                               WHEN (NEW.data_source_id = '#${source.id.value}') EXECUTE FUNCTION fail_sync_write()"""))
      an[Exception] should be thrownBy sync(source)
      stored(source) shouldBe empty
      payloads(source) shouldBe empty
      state(source).syncVersion shouldBe 0L
      await(helioDb.run(sqlu"DROP TRIGGER fail_write ON source_row_state"))
      sync(source)
      ids(source) shouldBe Vector(1, 2)
    }

    "change nothing when its connection to the source is killed" in {
      val table  = numbered(1)
      val source = newSource(s"SELECT t.id FROM $table t, (SELECT pg_sleep(2)) s")
      val read   = service().sync(source)
      Thread.sleep(1000)
      exec("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE query LIKE '%helio_rows%' AND pid <> pg_backend_pid()")
      val failure = intercept[IllegalArgumentException](await(read))
      failure shouldNot be(a[SourceReadLimitException])
      state(source).lastSyncedAt shouldBe None
      stored(source) shouldBe empty
    }

    "run all its statements under one deadline" in {
      val table  = numbered(1)
      val source = newSource(s"SELECT t.id FROM $table t, (SELECT pg_sleep(1.2)) s")
      // Each statement that reads rows takes about 1.2 s: any one fits in 2 s, two do not.
      an[IllegalArgumentException] should be thrownBy sync(source, service(caps = SqlReadCaps.engine.copy(deadline = 2.seconds)))
      state(source).lastSyncedAt shouldBe None
    }

    "hold its share of the rows pool until the write ends" in {
      val pool   = new WeightedReadPool(512L * 1024 * 1024)
      val source = newSource(s"SELECT * FROM ${numbered(1)}")
      @volatile var heldAtWrite = 0L
      sync(source, service(beforeWrite = () => { heldAtWrite = pool.inUse; Future.unit }), SqlRowsClaim(pool, () => ClaimBudget.request()))
      heldAtWrite should be > 0L
      pool.inUse shouldBe 0L
    }
  }
}
