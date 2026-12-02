package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.SQLException

/** HEL-534: the per-borrow and per-return reset (design D4). The fake models pgjdbc's rule that `rollback()` with autocommit
 *  on throws 25P01, so an unconditional-rollback reset fails the reuse tests here. */
class SqlConnectionPoolResetSpec extends AnyWordSpec with Matchers with SqlPoolSpecSupport {

  private def fresh() = {
    val server = new FakePgJdbc.Server()
    (server, registryFor(server))
  }

  "the reset" should {
    "run, in order, on borrow (no rollback when autocommit is on) and again on return, around the read-only transaction" in {
      val (server, reg) = fresh()
      value(read(source(), reg))
      val s      = server.sessions.head
      val before = s.calls.size
      value(read(source(), reg))
      s.calls.toList.drop(before) shouldBe List(
        "setReadOnly:false", "setAutoCommit:true", s"sql:DISCARD ALL",
        "setAutoCommit:false", "setReadOnly:true", s"sql:$PidQuery", "rollback",
        "rollback", "setReadOnly:false", "setAutoCommit:true", "sql:DISCARD ALL"
      )
      server.openCount shouldBe 1
      reg.closeAll()
    }

    "leave an idle pooled connection holding no transaction and autocommit on" in {
      val (server, reg) = fresh()
      value(read(source(), reg))
      val s = server.sessions.head
      (s.autoCommit, s.inTxn, s.readOnly) shouldBe ((true, false, false))
      reg.closeAll()
    }

    "not leak a session setting to the next read (rollback alone reverts it)" in {
      val (_, reg) = fresh()
      value(read(source(query = "SELECT set_config('search_path','other',false) AS v"), reg))
      value(read(source(query = "SELECT current_setting('search_path') AS v"), reg)) shouldBe FakePgJdbc.SearchPathDefault
      reg.closeAll()
    }

    "release a session advisory lock as soon as the read returns, while the connection idles" in {
      val (server, reg) = fresh()
      value(read(source(query = "SELECT pg_advisory_lock(42) AS v"), reg))
      server.sessions.head.advisoryLock shouldBe false
      reg.closeAll()
    }

    "clear a lock found on an idle connection when it is next borrowed (DISCARD ALL on borrow)" in {
      val (server, reg) = fresh()
      value(read(source(), reg))
      server.sessions.head.advisoryLock = true
      value(read(source(query = "SELECT lock_held() AS v"), reg)) shouldBe "false"
      server.openCount shouldBe 1
      reg.closeAll()
    }

    "roll back a connection that was left mid-transaction before reusing it" in {
      val (server, reg) = fresh()
      val first         = value(read(source(), reg))
      val s             = server.sessions.head
      s.autoCommit = false; s.inTxn = true; s.pendingSearchPath = Some("other")
      val before = s.calls.size
      value(read(source(), reg)) shouldBe first
      s.calls.toList.drop(before).head shouldBe "rollback"
      s.pendingSearchPath shouldBe None
      server.openCount shouldBe 1
      reg.closeAll()
    }

    "close a connection whose reset fails on borrow, reconnect, and never send the query on the unreset connection" in {
      val (server, reg) = fresh()
      val first         = value(read(source(), reg))
      val old           = server.sessions.head
      old.failDiscard = true
      val queriesBefore = old.calls.count(_ == s"sql:$PidQuery")
      val second        = value(read(source(), reg))
      second should not be first
      old.closed shouldBe true
      old.calls.count(_ == s"sql:$PidQuery") shouldBe queriesBefore
      server.openCount shouldBe 2
      reg.closeAll()
    }

    "close, not keep, a connection whose reset on return fails" in {
      val (server, reg) = fresh()
      server.configure = _.failDiscard = true
      value(read(source(), reg))
      server.sessions.head.closed shouldBe true
      reg.idleCount(source().id) shouldBe 0
      reg.closeAll()
    }
  }

  "a read that fails" should {
    "close the connection on SQLSTATE class 08" in {
      val (server, reg) = fresh()
      server.configure = _.failQueryWith = Some(new SQLException("gone", "08006"))
      read(source(), reg).isLeft shouldBe true
      server.sessions.head.closed shouldBe true
      reg.closeAll()
    }

    "close the connection on SQLSTATE 57014 (query canceled), so a late cancel cannot hit a later read" in {
      val (server, reg) = fresh()
      server.configure = _.failQueryWith = Some(new SQLException("canceling statement due to statement timeout", "57014"))
      read(source(), reg).isLeft shouldBe true
      server.sessions.head.closed shouldBe true
      reg.closeAll()
    }

    "keep and reuse the connection on an ordinary SQL error" in {
      val (server, reg) = fresh()
      server.configure = _.failQueryWith = Some(new SQLException("syntax error", "42601"))
      read(source(), reg) shouldBe Left("SQL execution failed")
      val s = server.sessions.head
      s.closed shouldBe false
      value(read(source(), reg)).nonEmpty shouldBe true
      server.openCount shouldBe 1
      reg.closeAll()
    }
  }
}
