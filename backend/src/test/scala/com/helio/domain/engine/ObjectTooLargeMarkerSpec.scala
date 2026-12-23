package com.helio.domain.engine

import com.helio.services.sources.formats.{ObjectFormat, ObjectFormatLimits}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-564: `SourceReadLimits.ObjectTooLargeMarker` is the fixed middle of every `ObjectFormatLimits.message`, and `isLimitError` classifies a
 *  read refusal by it. This pins the two together: rewording the format message without the marker would turn a 422 limit refusal into a 502. */
class ObjectTooLargeMarkerSpec extends AnyWordSpec with Matchers {

  private val formats = Seq(ObjectFormat.Csv, ObjectFormat.Json, ObjectFormat.Ndjson, ObjectFormat.Parquet)

  "ObjectTooLargeMarker" should {
    "appear in the limit message of every object format, and make it a read limit" in {
      formats.foreach { f =>
        val message = ObjectFormatLimits.message(f, ObjectFormatLimits.Caps.Default)
        withClue(s"${f.label}: ")(message should include(SourceReadLimits.ObjectTooLargeMarker))
        withClue(s"${f.label}: ")(SourceReadLimits.isLimitError(message) shouldBe true)
      }
    }

    "not make an ordinary upstream failure a read limit" in {
      SourceReadLimits.isLimitError("Cloud Storage returned an error (HTTP 503)") shouldBe false
    }
  }
}
