package com.helio.domain.connectors

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Level, Logger => LogbackLogger}
import ch.qos.logback.core.read.ListAppender
import org.apache.pekko.http.scaladsl.model.{HttpResponse, StatusCodes, headers}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory

import java.security.PublicKey
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.Future
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

/** HEL-542 C3: with every logger at DEBUG (Pekko's included), across a successful read and every kind of failure, neither the private key nor any
 *  token appears in a captured log line, a `Left` message or a `toString`. A Pekko DEBUG line is the positive control, so the absence checks are not
 *  vacuous; a server that echoes the request is included, since that is how a token would come back. */
class SnowflakeSecretLeakSpec extends AnyWordSpec with Matchers with SnowflakeDriverSupport {

  "the key and the tokens" should {
    "stay out of every log line, message and toString" in {
      val root     = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
      val appender = new ListAppender[ILoggingEvent]()
      appender.start()
      val previous = root.getLevel
      root.setLevel(Level.DEBUG)
      root.addAppender(appender)
      val messages = ArrayBuffer.empty[String]
      val tokens   = ArrayBuffer.empty[String]
      try {
        def echo(status: Int)(s: Seen): HttpResponse = failure(status, "390144", s"token ${s.token} in request ${s.text}", s.handle)
        val scripts: Seq[Seen => Future[HttpResponse]] = Seq(
          standard(),
          s => Future.successful(echo(401)(s)),
          s => Future.successful(echo(403)(s)),
          s => Future.successful(echo(400)(s)),
          s => Future.successful(echo(500)(s)),
          standard(echo(422)),
          standard(echo(408)),
          standard(s => jsonReply(s"""{"code":"391908","message":"${s.token}","data":[]}""")),
          standard(s => jsonReply(s"""{"message":"${s.token}" """)),
          _ => Future.successful(HttpResponse(StatusCodes.Found, headers = List(headers.Location("http://127.0.0.1:1/")))),
          s => Future.successful(accepted(s.handle))
        )
        var successes = 0
        for ((sc, i) <- scripts.zipWithIndex) {
          reset(sc)
          // Only the last script never finishes and needs the deadline to end it; every other ends by its reply, however slow the machine.
          val d = new TestDriver(total = if (i == scripts.size - 1) 4.seconds else 30.seconds)
          run(d).fold(messages += _, _ => successes += 1)
          tokens ++= seenList.map(_.token)
        }
        successes shouldBe 1
        messages should have size (scripts.size - 1).toLong
        run(new TestDriver(origin = "http://127.0.0.1:1")).left.foreach(messages += _)
        Thread.sleep(500)

        val key     = SnowflakePrivateKey.parse(SnowflakeTestKeys.privatePem).toOption.get
        val strings = Seq(key.toString, cfg().toString)
        val lines    = appender.list.asScala.toList
        val captured = lines.map(e => e.getLoggerName + " " + e.getFormattedMessage + Option(e.getThrowableProxy).map(_.getMessage).getOrElse(""))
        withClue("positive control: a Pekko DEBUG line must have been captured: ")(lines.exists(e => e.getLoggerName.startsWith("org.apache.pekko") && e.getLevel == Level.DEBUG) shouldBe true)

        tokens.distinct should not be empty
        val forbidden = tokens.distinct.toSeq ++ tokens.distinct.map(_.split('.').last).toSeq ++ SnowflakeTestKeys.privateBody
        for (text <- captured ++ messages ++ strings; f <- forbidden) withClue(s"'${text.take(200)}' leaks '${f.take(12)}...': ")(text should not include f)
        // Remote text is capped below a token's length, so a leading part of one is what a missing scrub would show. Every token starts alike
        // (the header), so the part checked reaches into the claims.
        for (text <- messages; t <- tokens.distinct) withClue(s"'${text.take(200)}': ")(text should not include t.take(80))
      } finally {
        root.detachAppender(appender)
        root.setLevel(previous)
      }
    }
  }

  "every request" should {
    "carry a token and never the key" in {
      reset(standard())
      run(new TestDriver())
      for (s <- seenList) SnowflakeTestKeys.privateBody.foreach(line => s.text should not include line)
      seenList.map(_.token.count(_ == '.')).distinct shouldBe List(2)
    }
  }
}
