package com.helio.services.sources

import com.helio.domain.connectors.JsonValueScan
import com.helio.domain.engine.SourceReadLimits
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-604: a delivery's parse reservation covers what reading it holds. Deterministic: the peaks are the measured ones of
 *  `measurements.md`, so this fails when the estimate drops, not when the reader starts holding more. */
class WebhookEstimateSpec extends AnyWordSpec with Matchers {

  private val MiB = 1024L * 1024L

  private def shared(body: ByteString): Long = {
    val n = JsonValueScan.scanWide(body, Long.MaxValue / 4)
    SourceReadLimits.estimateParseBytes(n.values, n.keys, body.length.toLong, n.width)
  }

  private def estimate(body: ByteString): Long = WebhookPayloadReader.estimate(body)

  "a delivery's estimate" should {
    "cover the measured peak of each shape, with 1.10 to spare where numbers are what it holds" in {
      // Worst of six samples, MiB of live heap including the body.
      for ((name, body, peak, margin) <- Vector(
          ("densest numbers", WebhookShapes.densest, 140.7, 1.10),
          ("many keys", WebhookShapes.manyKeys, 58.8, 1.10),
          ("long numbers", WebhookShapes.longNumbers, 13.9, 1.10),
          ("largest strings", WebhookShapes.strings, 13.1, 1.10),
          ("one long string of wide characters", WebhookShapes.wideCharString, 17.9, 1.0),
          ("one row of one string", WebhookShapes.oneString, 8.0, 1.10),
          ("wide rows", WebhookShapes.wideRows, 52.4, 1.10)
        ))withClue(f"$name: estimate ${estimate(body).toDouble / MiB}%.1f MiB against a peak of $peak: ")(
        estimate(body).toDouble should be >= peak * margin * MiB
      )
    }

    "add 6 bytes per body byte, 64 per number and 2 per character of it, and nothing for digits in names or strings" in {
      def buffers(b: ByteString): Long = 6L * b.length
      val body = ByteString("""{"a1":[1,-2.5e+10,true,null,"3 \" 4",false],"5":{"b":123456}}""")
      estimate(body) - shared(body) - buffers(body) shouldBe 3 * 64 + 2 * ("1".length + "-2.5e+10".length + "123456".length)
      val text = ByteString("""[{"k9":"123","e":"\\"}]""")
      estimate(text) shouldBe shared(text) + buffers(text)
    }

    // No body at the 2 MiB limit can come near the per-delivery budget: the most numbers it can hold is one in every two bytes, the most
    // keys (each also a distinct key of the widest object) one in every four.
    "stay under the per-delivery budget for every body the size limit admits" in {
      val bytes = WebhookPayloadReader.MaxBodyBytes.toLong
      val bound = SourceReadLimits.estimateParseBytes(bytes / 2, bytes / 4, bytes, bytes / 4) + 64 * (bytes / 2) + 2 * bytes + 6 * bytes
      bound should be < SourceReadLimits.DefaultReadBudgetBytes

      // The dearest shape per byte: an empty name and a one-digit value in every five bytes.
      val keys = ByteString(Vector.fill((bytes.toInt - 2) / 5)(""""":1""").mkString("{", ",", "}"))
      val all  = WebhookShapes.all :+ ("empty names" -> keys)
      for ((name, body) <- all) {
        body.length should be <= bytes.toInt
        withClue(name)(estimate(body) should (be <= bound and be < SourceReadLimits.DefaultReadBudgetBytes))
      }
      // A reservation larger than the whole parse pool could never be granted: the delivery would be answered busy for ever.
      bound should be < SourceReadLimits.DefaultReadPoolBytes
      info(f"largest estimate ${all.map(s => estimate(s._2)).max.toDouble / MiB}%.1f MiB, bound ${bound.toDouble / MiB}%.1f MiB, budget ${SourceReadLimits.DefaultReadBudgetBytes / MiB} MiB")
    }

    // How many deliveries the parse pool holds at once: the number a sender feels, so a change of price shows up here.
    "let the parse pool hold two of the densest deliveries at once, and many ordinary ones" in {
      val pool = SourceReadLimits.DefaultReadPoolBytes
      pool / estimate(WebhookShapes.densest) shouldBe 2
      pool / shared(WebhookShapes.densest) shouldBe 4 // before numbers were priced
      val ordinary = WebhookShapes.ordinary
      pool / estimate(ordinary) should be > 100L
      info(f"ordinary delivery: ${ordinary.length} bytes, estimate ${estimate(ordinary).toDouble / MiB}%.2f MiB (before ${shared(ordinary).toDouble / MiB}%.2f), " +
        s"${pool / estimate(ordinary)} at once (before ${pool / shared(ordinary)})")
    }
  }
}
