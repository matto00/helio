package com.helio.domain.connectors

import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import org.scalatest.concurrent.{Eventually, ScalaFutures}
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Promise
import scala.concurrent.duration._

/** HEL-2215 D3, task 3.5 (evaluation-1 CR1): the up-front wait is counted from the REQUEST's start, so a unit opened late (a refinement's preview, after its
 *  model call, on a 20 s route) is refused busy with the curated message before Pekko's request timeout, not after a whole 10 s wait that runs past it.
 *  Against a unit that counts from its own construction (the code before this change) the second case waits out the full 10 s and fails the bounds. */
class SchemaUnitsLateOpenSpec extends AnyWordSpec with Matchers with ScalaFutures with Eventually {

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(20, Seconds))

  private def oneClaimPool(): WeightedReadPool = new WeightedReadPool(SchemaReadLimits.SchemaClaimBytes + SchemaReadLimits.SchemaClaimBytes / 2)

  /** A request that started `ago` ago on a route that times out after `timeout`. */
  private def startedAgo(ago: FiniteDuration, timeout: FiniteDuration = 20.seconds): RequestWindow =
    RequestWindow(System.nanoTime() - ago.toNanos, timeout)

  private def elapsedMs(since: Long): Long = (System.nanoTime() - since) / 1000000L

  "a unit opened late in a request" should {
    "be refused busy before the request timeout: 15 s into a 20 s request it waits the 4 s that are left, not 10 s" in {
      val pool    = oneClaimPool()
      val units   = new SchemaUnits(pool, new PrincipalSlots(10))
      val release = Promise[Unit]()
      val holder  = units.scoped("holder")(unit => unit.open().flatMap(r => release.future.map(_ => r)))
      eventually(pool.inUse should be > 0L)
      val started = System.nanoTime()
      val late    = units.scoped("late", startedAgo(15.seconds))(_.open()).futureValue
      val took    = elapsedMs(started)
      late shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      withClue(s"a unit 15 s into a 20 s request took ${took} ms to refuse (4 s are left before the request timeout, minus the 1 s margin = 4,000 ms at most): ")(
        took should (be >= 3000L and be < 5500L)
      )
      release.success(())
      holder.futureValue shouldBe Right(())
      eventually(pool.inUse shouldBe 0L)
    }

    "be refused busy at once when the request has no time left (19.5 s into a 20 s request)" in {
      val pool    = oneClaimPool()
      val units   = new SchemaUnits(pool, new PrincipalSlots(10))
      val release = Promise[Unit]()
      val holder  = units.scoped("holder")(unit => unit.open().flatMap(r => release.future.map(_ => r)))
      eventually(pool.inUse should be > 0L)
      val started = System.nanoTime()
      units.scoped("late", startedAgo(19500.milliseconds))(_.open()).futureValue shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      elapsedMs(started) should be < 1500L
      release.success(())
      holder.futureValue
      eventually(pool.inUse shouldBe 0L)
    }

    "count the wait from the request's start on a converse tool call too, against that route's own (270 s) timeout" in {
      val pool     = oneClaimPool()
      val units    = new SchemaUnits(pool, new PrincipalSlots(10))
      val release  = Promise[Unit]()
      val holder   = units.scoped("holder")(unit => unit.open().flatMap(r => release.future.map(_ => r)))
      eventually(pool.inUse should be > 0L)
      val started = System.nanoTime()
      // 60 s into a 270 s request there is plenty of time left: the wait is the ordinary 10 s cap (shortened here by freeing the pool after 1 s).
      val late    = units.scopedIn("late", new SchemaSiblings, startedAgo(60.seconds, SchemaUnit.ConverseRequestTimeout))(_.open())
      Thread.sleep(1000)
      release.success(())
      late.futureValue shouldBe Right(())
      withClue("a late call on a long route still waits (the 20 s default would have refused it at once): ")(elapsedMs(started) should be >= 900L)
      holder.futureValue
      eventually(pool.inUse shouldBe 0L)
    }
  }

  "SchemaUnits.open" should {
    "take the request window the caller gives it" in {
      val pool    = oneClaimPool()
      val units   = new SchemaUnits(pool, new PrincipalSlots(10))
      val release = Promise[Unit]()
      val holder  = units.scoped("holder")(unit => unit.open().flatMap(r => release.future.map(_ => r)))
      eventually(pool.inUse should be > 0L)
      val unit    = units.open("late", new SchemaSiblings, startedAgo(19500.milliseconds))
      val started = System.nanoTime()
      unit.open().futureValue shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      elapsedMs(started) should be < 1500L
      unit.close()
      release.success(())
      holder.futureValue
      eventually(pool.inUse shouldBe 0L)
    }
  }
}
