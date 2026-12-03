package com.helio.testsupport

import com.helio.api.protocols.pipelines.DraftSaveResponse
import com.helio.infrastructure.persistence.pipelines.LockSite
import com.helio.services.ServiceError
import spray.json._

import scala.concurrent.Future
import scala.util.Try

/** Which transaction was open first. */
sealed trait RaceOrder
case object WriterFirst extends RaceOrder
case object SaveFirst extends RaceOrder
/** A set-reading writer (a source delete, a teardown), a set-growing writer (a root add) and the save, in the round-3
 *  interleaving: the reader reads its set, the grower commits into it, the save compares and parks, the reader resumes. */
case object ThreeSession extends RaceOrder

/** A writer of fingerprinted state, exercised through its REAL production method. `protectedBy` are the protocol lock sites
 *  whose removal must turn the race into a violation (the spec's recorded mutation). */
final case class RaceWriter(
    name: String,
    protectedBy: Set[LockSite],
    run: (DraftSaveHarness, DraftSaveSeed) => Future[Any],
    prepare: DraftSaveSeed => Unit = _ => (),
    // False for a writer whose commit leaves the save nothing it could wrongly succeed at (a pipeline delete): removing the
    // lock cannot make the save return 200, so there is no G1 breach to show; its mutation is in the deadlock spec.
    hasViolationControl: Boolean = true,
    // Whether a COMPLETED run actually changed state: a teardown that refuses, or a delete that found nothing, committed no change.
    didWrite: Try[Any] => Boolean = _.isSuccess,
    // The draft the save runs with when the default one-config-change draft would not exercise the interleaving.
    draft: Option[(DraftSaveSeed, String, JsObject) => JsObject] = None,
    // The stored state must equal the outcome of ONE of the two serial orders, not merely avoid a fingerprint violation. When
    // the save committed (200) AND the writer succeeded, the only serial order is save-then-writer; this returns whether the
    // stored state is that outcome. A writer that derives its write from a row it read before its lock fails this, and so does one that fails instead of completing.
    serialCheck: Option[(DraftSaveSeed, String => Vector[String]) => Boolean] = None
)

/** What one choreographed race did. `violation` is the G1 breach: the save returned 200 although the writer committed a
 *  change to fingerprinted state between the save's fingerprint compare and its commit. `blockedObserved` records that
 *  Postgres itself (`pg_blocking_pids`) showed one transaction waiting on the other, so a green race is not green by luck. */
final case class RaceOutcome(
    order: RaceOrder,
    saveResult: Either[ServiceError, DraftSaveResponse],
    writerResult: Try[Any],
    violation: Boolean,
    deadlock: Boolean,
    blockedObserved: Boolean,
    trace: Vector[String]
) {
  def saveCommitted: Boolean = saveResult.isRight
  def saveStale: Boolean     = saveResult.left.exists(_.isInstanceOf[ServiceError.PatchSetStale])
  override def toString: String = s"RaceOutcome($order, save=${saveResult.fold(_.toString.take(80), _ => "200")}, writer=${writerResult.fold(_.toString.take(120), _ => "ok")}, violation=$violation, deadlock=$deadlock, blockedObserved=$blockedObserved)\n  " + trace.mkString("\n  ")
}
