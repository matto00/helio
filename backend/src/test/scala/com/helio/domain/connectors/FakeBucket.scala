package com.helio.domain.connectors

import com.helio.services.sources.formats.ParquetChildProcess
import com.helio.services.sources.formats.ObjectFormatLimits.Caps

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future, blocking}
import scala.jdk.CollectionConverters._

/** HEL-583: an in-memory [[ObjectStoreClient]] for the provider-neutral specs: listed sizes, bounds, failures and timing are all the spec's. */
final class FakeBucket(pages: Vector[ObjectPage], content: String => Future[Either[ObjectFailure, Array[Byte]]])(implicit ec: ExecutionContext)
    extends ObjectStoreClient {

  val listed      = new AtomicInteger(0)
  val statted     = new ConcurrentLinkedQueue[String]()
  private val got = new ConcurrentLinkedQueue[(String, Long)]()

  def reads: List[(String, Long)] = got.asScala.toList
  def readKeys: List[String]      = reads.map(_._1)

  override def open(loc: ObjectLocation): Future[Either[String, ObjectStoreSession]] = Future.successful(Left("not a single-object source"))

  override def openBucket(bucket: String): Future[Either[String, ObjectBucketSession]] = Future.successful(Right(new ObjectBucketSession {
    override def list(prefix: String, pageToken: Option[String]): Future[Either[ObjectFailure, ObjectPage]] = {
      listed.incrementAndGet()
      Future.successful(Right(pages(pageToken.map(_.toInt).getOrElse(0))))
    }
    override def stat(ref: ObjectRef): Future[Either[ObjectFailure, Unit]] = {
      statted.add(ref.key)
      Future.successful(Right(()))
    }
    override def read(ref: ObjectRef, maxBytes: Long): Future[Either[ObjectFailure, Array[Byte]]] = {
      got.add(ref.key -> maxBytes)
      content(ref.key)
    }
  }))
}

object FakeBucket {

  def ref(key: String, size: Long, readBound: Option[Long] = None, written: Option[Instant] = None): ObjectRef =
    ObjectRef(key, size, "v1", readBound.getOrElse(size), written)

  /** One page per `perPage` refs, the tokens the next page's index. */
  def pages(refs: Seq[ObjectRef], perPage: Int = 1000): Vector[ObjectPage] = {
    val grouped = refs.toVector.grouped(perPage).toVector match {
      case empty if empty.isEmpty => Vector(Vector.empty[ObjectRef])
      case some                   => some
    }
    grouped.zipWithIndex.map { case (page, i) => ObjectPage(page, if (i + 1 < grouped.size) Some((i + 1).toString) else None) }
  }

  def csv(rows: String*): Array[Byte] = ("id" +: rows).mkString("", "\n", "\n").getBytes(StandardCharsets.UTF_8)

  def ok(bytes: Array[Byte]): Future[Either[ObjectFailure, Array[Byte]]] = Future.successful(Right(bytes))

  def delayed(millis: Long, result: Either[ObjectFailure, Array[Byte]])(implicit ec: ExecutionContext): Future[Either[ObjectFailure, Array[Byte]]] =
    Future(blocking { Thread.sleep(millis); result })

  def limits(
      caps: Caps = Caps.Default,
      rowCap: Int = 1000,
      budgetBytes: Long = 192L * 1024L * 1024L,
      gate: LargeReadGate = new LargeReadGate(),
      ended: () => Boolean = () => false
  ): UnionLimits =
    UnionLimits(caps, rowCap, budgetBytes, gate, 0L, ended, "timed out", ParquetChildProcess.Settings.Default)

  def read(bucket: FakeBucket, limits: UnionLimits, account: RowsAccount = null)(implicit ec: ExecutionContext): Either[String, UnionRows] =
    Await.result(
      ObjectUnionRead.read(bucket, "b", ObjectMatcher(ObjectMatch.Prefix, ""), ObjectRefreshMode.Same, Some("csv"), _ => true, "list refused", limits, account),
      30.seconds
    )
}
