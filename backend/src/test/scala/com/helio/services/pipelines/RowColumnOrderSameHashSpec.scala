package com.helio.services.pipelines

import com.helio.testsupport.{RequestCpu, SameHashNames}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2234 probe P4: ordering one stored row of 16,000 same-hash column names (every Output rows read does this) costs a fraction of one hashed map of those names. */
class RowColumnOrderSameHashSpec extends AnyWordSpec with Matchers {

  private val same  = SameHashNames.sameHash(RequestCpu.Probe)
  private val plain = SameHashNames.plain(RequestCpu.Probe)

  private def stored(names: Seq[String]): JsObject = RequestCpu.jsonObject(names.map(n => n -> (JsNumber(1): JsValue)))

  "RowColumnOrder.orderRow (P4)" should {
    "order a 16,000-column same-hash row in a fraction of a hashed map of its names" in {
      val row    = stored(same)
      val schema = same.take(100).toVector
      RowColumnOrder.orderRow(schema, stored(plain.take(2000)))
      RequestCpu.belowHashedMap("P4 orderRow, 16,000 same-hash columns", same, 0.25)(RowColumnOrder.orderRow(schema, row).fields should have size RequestCpu.Probe)
    }
    "control: an ordinary row" in {
      val row = stored(plain)
      RequestCpu.belowHashedMap("P4 control, 16,000 ordinary columns", same)(RowColumnOrder.orderRow(plain.take(100).toVector, row).fields should have size RequestCpu.Probe)
    }
  }
}
