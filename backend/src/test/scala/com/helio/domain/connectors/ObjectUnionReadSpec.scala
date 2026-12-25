package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.atomic.{AtomicInteger, AtomicLong}
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future, Promise, blocking}

/** HEL-583 tasks 7.3 and 7.5: groups and bytes in flight, the early stop, the permit, and the exact bounds. */
class ObjectUnionReadSpec extends AnyWordSpec with Matchers {

  import FakeBucket.{csv, delayed, limits, ok, pages, read, ref}

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private val Mb = 1024L * 1024L

  private def names(n: Int): Vector[String] = (1 to n).map(i => f"k$i%03d").toVector

  private def bucket(refs: Seq[ObjectRef], content: String => Future[Either[ObjectFailure, Array[Byte]]] = _ => ok(csv("1"))): FakeBucket =
    new FakeBucket(pages(refs), content)

  private def permitFree(gate: LargeReadGate): Boolean =
    Await.result(gate.withPermit(Long.MaxValue, 0L)(Future.successful(Right(1))), 5.seconds) == Right(1)

  "a group" should {
    "hold at most 8 objects, and never more listed bytes than a single-object read may hold" in {
      val inFlight = new AtomicInteger(0)
      val most     = new AtomicInteger(0)
      val bytes    = new AtomicLong(0L)
      val mostB    = new AtomicLong(0L)
      // 24 objects of 100 bytes under a 1000-byte cap: groups of 8 (800 bytes). Then 6 of 400 bytes: groups of 2.
      val refs = names(30).zipWithIndex.map { case (k, i) => ref(k, if (i < 24) 100L else 400L) }
      val size = refs.map(r => r.key -> r.size).toMap
      val b = bucket(refs, key => Future(blocking {
        most.accumulateAndGet(inFlight.incrementAndGet(), math.max(_, _))
        mostB.accumulateAndGet(bytes.addAndGet(size(key)), math.max(_, _))
        Thread.sleep(30)
        inFlight.decrementAndGet()
        bytes.addAndGet(-size(key))
        Right(csv("1"))
      }))
      read(b, limits(caps = Caps.Default.copy(maxBytes = 1000L))).map(_.rows.size) shouldBe Right(30)
      most.get should be <= 8
      most.get should be > 1
      mostB.get should be <= 1000L
      b.reads.map(_._2).distinct.sorted shouldBe List(100L, 400L) // each GET is capped at its own object's bound
    }

    "read an object whose stored length is not its content's (a decompressed GCS object) alone, capped at the single-object cap" in {
      val inFlight = new AtomicInteger(0)
      val together = new AtomicInteger(0)
      val refs     = Vector(ref("a", 10L), ref("b", 10L, Some(ObjectRef.UnknownBound)), ref("c", 10L))
      val b = bucket(refs, key => Future(blocking {
        val now = inFlight.incrementAndGet()
        if (key == "b") together.set(now)
        Thread.sleep(30)
        inFlight.decrementAndGet()
        Right(csv("1"))
      }))
      read(b, limits()).map(_.rows.size) shouldBe Right(3)
      together.get shouldBe 1
      b.reads.toMap.apply("b") shouldBe Caps.Default.maxBytes
    }

    "fail with the size limit when a store streams past what it listed" in {
      val b = bucket(Vector(ref("a", 10L)), _ => Future.successful(Left(ObjectFailure.OverCap)))
      val err = read(b, limits()).left.toOption.get
      err should startWith("Object 1 (in name order): CSV object is too large")
      SourceReadLimits.isLimitError(err) shouldBe true
    }

    "ignore a failure behind the object that filled the row cap, and request nothing past that group" in {
      val refs = names(20).map(ref(_, 10L))
      val b = bucket(refs, {
        case "k002" => delayed(60, Right(csv("1", "2", "3")))
        case "k005" => Future.successful(Left(ObjectFailure.Changed))
        case _      => ok(csv("1"))
      })
      val out = read(b, limits(rowCap = 3)).toOption.get
      out.rows.size shouldBe 3
      out.rowCapCut shouldBe true
      b.readKeys.size shouldBe 8
    }

    "fail with the first failure in name order before the stop, whatever finished first" in {
      val b = bucket(names(3).map(ref(_, 10L)), {
        case "k001" => delayed(80, Left(ObjectFailure.Refused))
        case "k002" => Future.successful(Left(ObjectFailure.Changed))
        case _      => ok(csv("1"))
      })
      read(b, limits()) shouldBe Left(MultiObjectMessages.ReadRefused)
    }

    "map a pinned read that finds nothing, or a different version, to 'changed'" in {
      for (failure <- Seq(ObjectFailure.NotFound, ObjectFailure.Changed)) {
        val b = bucket(Vector(ref("a", 10L)), _ => Future.successful(Left(failure)))
        read(b, limits()) shouldBe Left(MultiObjectMessages.Changed)
      }
    }
  }

  "the up-front checks" should {
    "refuse an oversized object behind the row-cap stop before any content is read" in {
      val refs = Vector(ref("a", 10L), ref("b", Caps.Default.maxBytes + 1))
      val b    = bucket(refs, _ => ok(csv("1", "2", "3")))
      read(b, limits(rowCap = 1)).left.toOption.get should startWith("Object 2 (in name order): CSV object is too large")
      b.reads shouldBe empty
    }
  }

  "the permit" should {
    "be given back only after every request of the group has ended, a failure included" in {
      val gate = new LargeReadGate(1, 100.millis)
      val slow = Promise[Either[ObjectFailure, Array[Byte]]]()
      val b = bucket(Vector(ref("a", 10L), ref("b", 10L)), {
        case "a" => Future.successful(Left(ObjectFailure.Refused))
        case _   => slow.future
      })
      val result = ObjectUnionRead.read(b, "b", ObjectMatcher(ObjectMatch.Prefix, ""), ObjectRefreshMode.Same, Some("csv"), _ => true, "no", limits(gate = gate), null)
      Thread.sleep(200)
      result.isCompleted shouldBe false
      Await.result(gate.withPermit(Long.MaxValue, 0L)(Future.successful(Right(1))), 5.seconds) shouldBe Left(LargeReadGate.BusyMessage)
      slow.success(Right(csv("1")))
      Await.result(result, 5.seconds) shouldBe Left(MultiObjectMessages.ReadRefused)
      permitFree(gate) shouldBe true
    }

    "be given back when a request's future fails outright" in {
      val gate = new LargeReadGate(1, 100.millis)
      val b    = bucket(Vector(ref("a", 10L)), _ => Future.failed(new RuntimeException("boom")))
      an[RuntimeException] should be thrownBy read(b, limits(gate = gate))
      permitFree(gate) shouldBe true
    }
  }

  "the deadline" should {
    "end the read between groups, with no further request" in {
      val done = new AtomicInteger(0)
      val b    = bucket(names(20).map(ref(_, 10L)), _ => { done.incrementAndGet(); ok(csv("1")) })
      read(b, limits(ended = () => done.get >= 8)) shouldBe Left("timed out")
      b.reads.size shouldBe 8
    }
  }

  "the rows" should {
    "be charged to the rows pool and returned with the unit" in {
      val pool = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, SourceReadLimits.SourceRowsFairnessMillis)
      val b    = bucket(names(3).map(ref(_, 10L)))
      var held = 0L
      Await.result(RowsUnit.run(null, 1024L, pool) { account =>
        ObjectUnionRead.read(b, "b", ObjectMatcher(ObjectMatch.Prefix, ""), ObjectRefreshMode.Same, Some("csv"), _ => true, "no", limits(), account).map { out =>
          held = account.charged
          out
        }
      }, 10.seconds).map(_.rows.size) shouldBe Right(3)
      held should be > 0L
      pool.inUse shouldBe 0L
    }

    "refuse a union over the read's own budget" in {
      val b   = bucket(names(3).map(ref(_, 10L)))
      val err = read(b, limits(budgetBytes = 300L)).left.toOption.get
      err should startWith("The matched objects' rows are larger than")
      SourceReadLimits.isLimitError(err) shouldBe true
    }
  }

  "the exact bounds" should {
    def selected(refs: Seq[ObjectRef]): UnionRows = read(bucket(refs), limits()).toOption.get

    "read 200 objects whole and leave the 201st out" in {
      selected(names(200).map(ref(_, 10L))) should have(Symbol("objectsRead")(200), Symbol("leftOut")(false))
      selected(names(201).map(ref(_, 10L))) should have(Symbol("objectsRead")(200), Symbol("leftOut")(true))
    }

    "read exactly 64 MiB of listed sizes, and leave out the object that passes it" in {
      // Four of 15 MiB and one of 4 MiB are exactly 64 MiB.
      val exact = names(4).map(ref(_, 15 * Mb)) :+ ref("k005", 4 * Mb)
      selected(exact) should have(Symbol("objectsRead")(5), Symbol("leftOut")(false))
      selected(exact :+ ref("k006", 1L)) should have(Symbol("objectsRead")(5), Symbol("leftOut")(true))
    }

    "walk at most 10 pages of names, and say so when nothing matched within them" in {
      val endless = (0 to 20).map(i => ObjectPage(Vector(ref(f"a$i%02d/", 0L)), Some((i + 1).toString))).toVector
      val b       = new FakeBucket(endless, _ => ok(csv("1")))
      read(b, limits()) shouldBe Left(MultiObjectMessages.NoMatchWithinList)
      b.listed.get shouldBe 10
    }

    "say objects may be left out when the listing bound ends a read that found some" in {
      val pagesOf = (0 to 20).map(i => ObjectPage(Vector(ref(f"a$i%02d", 10L)), Some((i + 1).toString))).toVector
      val out     = read(new FakeBucket(pagesOf, _ => ok(csv("1"))), limits()).toOption.get
      out should have(Symbol("objectsRead")(10), Symbol("leftOut")(true))
    }

    "stop listing at the 201st match" in {
      val b = new FakeBucket(pages(names(500).map(ref(_, 10L)), perPage = 100), _ => ok(csv("1")))
      read(b, limits()).map(_.leftOut) shouldBe Right(true)
      b.listed.get shouldBe 3
    }

    "report the row cap only past it, never at it" in {
      val three = names(3).map(ref(_, 10L))
      read(bucket(three), limits(rowCap = 3)).map(o => (o.rows.size, o.rowCapCut)) shouldBe Right((3, false))
      read(bucket(three), limits(rowCap = 2)).map(o => (o.rows.size, o.rowCapCut)) shouldBe Right((2, true))
    }

    "test a connection by listing to the first match and reading its metadata only" in {
      val b = bucket(Vector(ref("a/", 0L), ref("b.csv", 10L), ref("c.csv", 10L)))
      Await.result(
        ObjectUnionRead.check(b, "b", ObjectMatcher(ObjectMatch.Prefix, ""), ObjectRefreshMode.Same, None, _ => true, "no", limits()), 5.seconds
      ) shouldBe Right(())
      b.statted.peek() shouldBe "b.csv"
      b.reads shouldBe empty
    }
  }
}
