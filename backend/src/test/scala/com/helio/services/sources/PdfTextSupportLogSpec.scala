package com.helio.services.sources

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.{ILoggingEvent, ThrowableProxyUtil}
import ch.qos.logback.core.read.ListAppender
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory

import scala.jdk.CollectionConverters._

/** A guard, not a red test (it passes on the code before HEL-2203): the three malformed shapes below make PDFBox raise structural messages that
 *  do not quote the file, so `PdfTextSupport` keeps logging the exception. It fails if a PDFBox upgrade starts quoting file text for them. */
class PdfTextSupportLogSpec extends AnyWordSpec with Matchers {

  private val FakeToken = "tok-HEL2203-PDF-FAKE-5b2e"

  private def malformed: Map[String, String] = Map(
    "a header and a body that never ends"       -> s"%PDF-1.4\n1 0 obj\n<< /Type /Catalog /Marker ($FakeToken) >>\nendobj\n",
    "an object that is not closed"              -> s"%PDF-1.4\n1 0 obj\n<< /Type /Catalog /Marker ($FakeToken) >>\nendobj\nxref\n0 1\n0000000000 65535 f \ntrailer\n<< /Root 1 0 R /Marker ($FakeToken) >>\nstartxref\n9\n%%EOF",
    "an object whose end keyword is something else" -> s"%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\n$FakeToken\n2 0 obj\n<< >>\nendobj\ntrailer\n<< /Root 1 0 R >>\nstartxref\n0\n%%EOF"
  )

  "PdfTextSupport.validate" should {
    "log no text of a malformed PDF (guard: passes before HEL-2203)" in {
      val appender = new ListAppender[ILoggingEvent]()
      appender.start()
      val logger = LoggerFactory.getLogger(PdfTextSupport.getClass).asInstanceOf[Logger]
      logger.addAppender(appender)
      try {
        malformed.values.foreach(text => PdfTextSupport.validate(text.getBytes("UTF-8")) shouldBe a[Left[_, _]])
        val logged = appender.list.asScala.map(e => e.getFormattedMessage + "\n" + Option(e.getThrowableProxy).map(ThrowableProxyUtil.asString).getOrElse("")).mkString("\n")
        logged should include("File is not a valid PDF")
        logged should not include FakeToken
      } finally logger.detachAppender(appender)
    }
  }
}
