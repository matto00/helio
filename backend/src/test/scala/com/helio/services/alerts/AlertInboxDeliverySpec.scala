package com.helio.services.alerts

import ch.qos.logback.classic.{Logger => LogbackLogger}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.helio.domain.model._
import com.helio.services.alerts.delivery.{AlertDeliveryChannel, AlertDeliveryDispatcher, AlertNotification}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration._
import scala.concurrent.{Await, Future, Promise}
import scala.jdk.CollectionConverters._

/** HEL-517 D2-D4: a newly fired alert always has its inbox entry, the rule lock leaves one active event, and the channels
 *  outside the database are told once and never waited for. */
class AlertInboxDeliverySpec extends AnyWordSpec with Matchers with AlertEvaluationServiceSupport {

  private val rows = Seq(Map[String, Any]("total" -> 10))

  private def fresh(): (OutputId, AlertRule) = {
    cleanDb(); seedUser()
    val output = seedOutput()
    (output, seedRule(output, "total", condition("gt", 5)))
  }

  private def count(query: String): Int = await(db.run(sql"#$query".as[Int].head))
  private def events: Int                = count("SELECT count(*) FROM alert_events")
  private def unread: Int                = count("SELECT count(*) FROM alert_inbox_entries WHERE read_at IS NULL AND dismissed_at IS NULL")
  private def entries: Int               = count("SELECT count(*) FROM alert_inbox_entries")

  /** Records what the dispatcher was told. */
  private final class Recording extends AlertDeliveryChannel {
    val seen = new ConcurrentLinkedQueue[AlertNotification]()
    def name: String = "recording"
    def deliver(n: AlertNotification): Future[Unit] = { seen.add(n); Future.unit }
  }

  private def engine(dispatcher: AlertDeliveryDispatcher): AlertEvaluationService =
    new AlertEvaluationService(arRepo, aeRepo, null, dispatcher)

  private def dispatcherOf(channels: AlertDeliveryChannel*): AlertDeliveryDispatcher =
    new AlertDeliveryDispatcher(channels, _ => Future.unit)

  private def logged[A](loggerClass: Class[_])(body: => A): (A, Vector[ILoggingEvent]) = {
    val logger   = LoggerFactory.getLogger(loggerClass).asInstanceOf[LogbackLogger]
    val appender = new ListAppender[ILoggingEvent]()
    appender.start(); logger.addAppender(appender)
    try { val a = body; (a, appender.list.asScala.toVector) }
    finally { logger.detachAppender(appender); appender.stop() }
  }

  "A newly fired alert" should {

    "be in the inbox as unread when everything after the store dies" in {
      val (output, _) = fresh()
      val dead = new AlertDeliveryDispatcher(Nil, _ => Future.unit) {
        override def newlyFired(n: AlertNotification): Unit = throw new RuntimeException("the dispatcher died")
      }
      await(engine(dead).evaluateForOutput(output, rows, None))
      events shouldBe 1
      unread shouldBe 1
    }

    "not be stored without its entry, and fire anew at the next breach" in {
      val (output, _) = fresh()
      await(db.run(sqlu"""CREATE FUNCTION hel517_refuse() RETURNS trigger LANGUAGE plpgsql
                          AS $$$$ BEGIN RAISE EXCEPTION 'entry refused'; END $$$$"""))
      await(db.run(sqlu"CREATE TRIGGER hel517_refuse BEFORE INSERT ON alert_inbox_entries FOR EACH ROW EXECUTE FUNCTION hel517_refuse()"))
      val (_, lines) =
        try logged(classOf[AlertEvaluationService])(await(svc.evaluateForOutput(output, rows, None)))
        finally {
          await(db.run(sqlu"DROP TRIGGER hel517_refuse ON alert_inbox_entries"))
          await(db.run(sqlu"DROP FUNCTION hel517_refuse()"))
        }
      events shouldBe 0
      entries shouldBe 0
      lines.map(_.getFormattedMessage).count(_.contains("evaluation failed for rule=")) shouldBe 1

      await(svc.evaluateForOutput(output, rows, None))
      events shouldBe 1
      unread shouldBe 1
    }

    "be one active event and one new firing when two evaluations run at once" in {
      val (output, _) = fresh()
      val channel = new Recording
      // Holds each insert open, so without the rule lock both evaluations would find no active event.
      await(db.run(sqlu"""CREATE FUNCTION hel517_slow() RETURNS trigger LANGUAGE plpgsql
                          AS $$$$ BEGIN PERFORM pg_sleep(0.5); RETURN NEW; END $$$$"""))
      await(db.run(sqlu"CREATE TRIGGER hel517_slow BEFORE INSERT ON alert_events FOR EACH ROW EXECUTE FUNCTION hel517_slow()"))
      try {
        val one = engine(dispatcherOf(channel)).evaluateForOutput(output, rows, None)
        val two = engine(dispatcherOf(channel)).evaluateForOutput(output, rows, None)
        await(one.zip(two))
      } finally {
        await(db.run(sqlu"DROP TRIGGER hel517_slow ON alert_events"))
        await(db.run(sqlu"DROP FUNCTION hel517_slow()"))
      }
      events shouldBe 1
      entries shouldBe 1
      channel.seen.size shouldBe 1
    }

    "keep its entry read on a re-fire, and be told to delivery once" in {
      val (output, _) = fresh()
      val channel = new Recording
      val service = engine(dispatcherOf(channel))
      await(service.evaluateForOutput(output, rows, None))
      await(db.run(sqlu"UPDATE alert_inbox_entries SET read_at = now(), announced_at = now()"))
      await(service.evaluateForOutput(output, rows, None))
      entries shouldBe 1
      unread shouldBe 0
      channel.seen.size shouldBe 1
    }

    "return unread and unannounced only once an ended snooze fires again" in {
      val (output, _) = fresh()
      val channel = new Recording
      val service = engine(dispatcherOf(channel))
      await(service.evaluateForOutput(output, rows, None))
      val event = channel.seen.peek().event
      await(aeRepo.applyTransition(event.id, AlertEventAction.Snooze(Instant.now().plusSeconds(3600)), user))
      await(db.run(sqlu"UPDATE alert_inbox_entries SET read_at = now(), dismissed_at = now(), announced_at = now()"))

      await(service.evaluateForOutput(output, rows, None))
      unread shouldBe 0
      channel.seen.size shouldBe 1

      await(db.run(sqlu"UPDATE alert_events SET snoozed_until = now() - interval '1 second'"))
      await(service.evaluateForOutput(output, rows, None))
      entries shouldBe 1
      unread shouldBe 1
      count("SELECT count(*) FROM alert_inbox_entries WHERE announced_at IS NULL") shouldBe 1
      val told = channel.seen.asScala.toVector
      told should have size 2
      told.last.firedAt shouldBe told.last.event.lastEvaluatedAt
      told.last.firedAt should not be told.last.event.firstFiredAt
    }

    "fail in bounded time, changing nothing, while another session holds the rule's lock" in {
      val (output, rule) = fresh()
      val holder = embeddedPostgres.getPostgresDatabase.getConnection
      try {
        holder.setAutoCommit(false)
        holder.createStatement().execute(s"SELECT pg_advisory_xact_lock(hashtext('alert-rule:${rule.id.value}'))")
        val (_, lines) = logged(classOf[AlertEvaluationService])(Await.result(svc.evaluateForOutput(output, rows, None), 10.seconds))
        events shouldBe 0
        lines.map(_.getFormattedMessage).count(_.contains(s"evaluation failed for rule=${rule.id.value}")) shouldBe 1
      } finally { holder.rollback(); holder.close() }
    }
  }

  "The delivery dispatcher" should {

    "not delay or fail the evaluation, isolate channels, and give up after three tries" in {
      val (output, rule) = fresh()
      val hanging = new AlertDeliveryChannel {
        def name: String = "hanging"
        def deliver(n: AlertNotification): Future[Unit] = Promise[Unit]().future
      }
      val tries = new ConcurrentLinkedQueue[String]()
      def broken(label: String, result: () => Future[Unit]) = new AlertDeliveryChannel {
        def name: String = label
        def deliver(n: AlertNotification): Future[Unit] = { tries.add(label); result() }
      }
      val throwing = broken("throwing", () => throw new IllegalStateException("boom"))
      val failing  = broken("failing", () => Future.failed(new IllegalStateException("boom")))
      val good     = new Recording
      val waits    = new ConcurrentLinkedQueue[FiniteDuration]()
      val dispatcher = new AlertDeliveryDispatcher(Seq(hanging, throwing, failing, good), d => { waits.add(d); Future.unit })

      val (_, lines) = logged(classOf[AlertDeliveryDispatcher]) {
        await(engine(dispatcher).evaluateForOutput(output, rows, None))
        val deadline = 5.seconds.fromNow
        while (tries.size < 6 && deadline.hasTimeLeft()) Thread.sleep(10)
        Thread.sleep(100)
      }
      good.seen.size shouldBe 1
      tries.asScala.toVector.sorted shouldBe Vector("failing", "failing", "failing", "throwing", "throwing", "throwing")
      waits.asScala.toVector.sorted shouldBe Vector(1.second, 1.second, 5.seconds, 5.seconds)
      val errors = lines.map(_.getFormattedMessage)
      errors should have size 2
      errors.count(_.contains("channel=failing")) shouldBe 1
      errors.foreach(_ should include(s"rule=${rule.id.value}"))
      unread shouldBe 1
    }
  }
}
