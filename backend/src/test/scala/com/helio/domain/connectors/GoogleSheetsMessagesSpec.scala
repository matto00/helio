package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.features.FeatureFlags
import com.helio.services.{ServiceError, SourceReadRefusal}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import scala.collection.mutable

/** The fixed texts of a Google Sheets read, their statuses, and the two guards against a text that is written but not registered: every text
 *  of [[GoogleSheetsMessages]] read by reflection, and every sentence literal in the files that produce a Sheets read's errors. */
class GoogleSheetsMessagesSpec extends AnyWordSpec with Matchers {

  private val Where = "on the source's page, under Sources"

  private val refused = Seq(
    s"Google Sheets access was revoked or expired. The source's owner can reconnect Google Sheets $Where",
    s"Google Sheets is not connected. The source's owner can connect Google Sheets $Where",
    "The Google account of the source's owner can't open this sheet. The source's owner can share the sheet with that account, or preview the source under Sources and reconnect Google Sheets with an account that can open it",
    "Google Sheets can't find this sheet; it may have been deleted. The source's owner can restore it in Google Drive, or choose another sheet in the source's settings, under Sources",
    "Google Sheets can't read this tab and range. The source's owner can check both in the source's settings, under Sources. An Excel file has to be saved as a Google Sheet first",
    "The header cells 1 and 3 have the same name. Each column needs its own name",
    FeatureFlags.GoogleSheetsOffMessage,
    "This connector's OAuth provider is not supported",
    "Google Sheets reads are not configured on this server",
    "A Google Sheets connector may only read from the Google Sheets API",
    "Google Sheets sources are read-only: only GET requests are allowed",
    "Google Sheets sources are read-only: a request body is not allowed",
    "Google Sheets sources do not support pagination",
    "The sheet's first row is not a list of column names",
    "The sheet's values are not a list of rows",
    "The sheet's row 12 is not a list of cells",
    "The header cell 3 is not text, a number or a boolean",
    "The header cell 1 is empty"
  )
  private val unavailable = "Google Sheets is unavailable right now; try again shortly"
  private val tooMany     = "Google Sheets is getting too many requests right now; try again in a few minutes"

  /** Names of constants that are a part of a message and never a whole one. */
  private val PartsOfAMessage = Set("WhereToConnect")

  private val Scanned = Seq(
    "services/googlesheets/GoogleSheetsConnectorTokenSource.scala",
    "services/googlesheets/GoogleSheetsTokenWiring.scala",
    "domain/connectors/GoogleSheetsRequestGuard.scala",
    "domain/connectors/RestConnectorResolver.scala",
    "domain/connectors/RestRowShape.scala"
  )

  /** Every sentence those files may still write: the resolver's plain Connector and client-credentials texts, and log lines. */
  private val Exempt = Set(
    "Connector not found",
    "Connector ${c.name} is a '${c.kind}' Connector; a REST source requires a '${DataSourceKind.RestApi}' Connector",
    "Connector ${c.name} is pending completion; a human must supply its credential before it can be used",
    "OAuth client credentials reads are not configured on this server",
    "Connector credential not found",
    "Google Sheets connector token lookup failed ({})",
    "A header row was refused: {}"
  )

  /** The string literals of Scala source, comments left out. A `//` inside a string is text, not a comment. */
  private def literals(source: String): Vector[String] = {
    val found = mutable.ArrayBuffer.empty[String]
    var i     = 0
    var block = 0
    def at(s: String): Boolean = source.startsWith(s, i)
    while (i < source.length) {
      if (at("/*")) { block += 1; i += 2 }
      else if (block > 0) { if (at("*/")) { block -= 1; i += 2 } else i += 1 }
      else if (at("//")) { while (i < source.length && source.charAt(i) != '\n') i += 1 }
      else if (at("'\"'")) i += 3
      else if (at("\"\"\"")) {
        val end = source.indexOf("\"\"\"", i + 3)
        found += source.substring(i + 3, end)
        i = end + 3
      } else if (at("\"")) {
        val start = i + 1
        i = start
        while (source.charAt(i) != '"') i += (if (source.charAt(i) == '\\') 2 else 1)
        found += source.substring(start, i)
        i += 1
      } else i += 1
    }
    found.toVector
  }

  private def statusOf(text: String): Option[Int] = SourceReadRefusal.fromConnectorError(text).map {
    case _: ServiceError.UnprocessableEntity => 422
    case _: ServiceError.ServiceUnavailable  => 503
    case other                               => fail(s"unexpected refusal $other")
  }

  "a Sheets read text" should {
    "be shown as written and answer 422 when someone has to act on it" in {
      refused.foreach { text =>
        withClue(text) {
          SourceReadLimits.isLimitError(text) shouldBe true
          statusOf(text) shouldBe Some(422)
        }
      }
    }

    "answer 503 when Google Sheets is unavailable" in {
      SourceReadLimits.isLimitError(unavailable) shouldBe true
      statusOf(unavailable) shouldBe Some(503)
    }

    "answer 503 when Google Sheets is getting too many requests" in {
      SourceReadLimits.isLimitError(tooMany) shouldBe true
      statusOf(tooMany) shouldBe Some(503)
    }

    "stay unregistered when it quotes the sheet or Google, or only contains one of ours" in {
      Seq(
        "The header row has a duplicate column 'salary'",
        "HTTP 403: {\"error\":\"denied\"}",
        s"HTTP 500: ${GoogleSheetsMessages.Reconnect}",
        GoogleSheetsMessages.NotConnected + " and more",
        "The header cell x is empty",
        "The header cells salary and salary have the same name. Each column needs its own name",
        "The sheet's row 2 is not a list of cells: secret"
      ).foreach(text => withClue(text)(SourceReadLimits.isLimitError(text) shouldBe false))
    }
  }

  /** Every text the object declares, by reflection, with the name it is declared under. */
  private def declaredTexts: Seq[(String, String)] = {
    val module  = GoogleSheetsMessages.getClass
    val strings = classOf[String]
    val fields = module.getDeclaredFields.toSeq.filter(_.getType == strings).map { f =>
      f.setAccessible(true)
      f.getName -> f.get(GoogleSheetsMessages).asInstanceOf[String]
    }
    val methods = module.getDeclaredMethods.toSeq.filter(m => m.getReturnType == strings).map { m =>
      m.setAccessible(true)
      val args: Seq[AnyRef] = m.getParameterTypes.toSeq.map {
        case t if t == classOf[Int] => Int.box(7)
        case t                      => fail(s"a text builder this spec cannot call: ${m.getName}($t)")
      }
      m.getName -> m.invoke(GoogleSheetsMessages, args: _*).asInstanceOf[String]
    }
    (fields ++ methods).filterNot { case (name, _) => PartsOfAMessage(name.split('$').last) }
  }

  "GoogleSheetsMessages" should {
    // The source's page looks for these words to decide whether to offer Reconnect (`GoogleSheetsConnectionNotice`).
    "say to reconnect Google Sheets in exactly the two texts that reconnecting can cure" in {
      declaredTexts.map(_._2).filter(_.contains("reconnect Google Sheets")).toSet shouldBe
        Set(GoogleSheetsMessages.Reconnect, GoogleSheetsMessages.NoAccess)
    }

    "recognise every text it declares" in {
      val texts = declaredTexts
      texts.map(_._2).distinct.size shouldBe refused.size + 2
      texts.foreach { case (name, text) => withClue(s"$name = $text: ")(GoogleSheetsMessages.isMessage(text) shouldBe true) }
    }

    "be the only place the producers of a Sheets read write a sentence" in {
      val sentences = Scanned.flatMap { file =>
        val path = Paths.get("src/main/scala/com/helio", file)
        literals(new String(Files.readAllBytes(path), StandardCharsets.UTF_8)).filter(_.count(_ == ' ') >= 2).map(file -> _)
      }
      sentences.filterNot { case (_, text) => Exempt(text) } shouldBe empty
      (Exempt -- sentences.map(_._2)) shouldBe empty
    }

    "scan past a // inside a string" in {
      val source = "val a = \"https://x.test/y one two\"; val b = \"three four five\" // \"not this one\"\n/* \"nor this one\" */"
      literals(source) shouldBe Vector("https://x.test/y one two", "three four five")
    }
  }
}
