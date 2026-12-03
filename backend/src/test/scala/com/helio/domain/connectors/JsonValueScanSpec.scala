package com.helio.domain.connectors

import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1012 D11: the streaming JSON-value count. Keys are not values; every scalar, object and array is. */
class JsonValueScanSpec extends AnyWordSpec with Matchers {

  private def count(json: String, stopAbove: Long = Long.MaxValue): Long = JsonValueScan.count(ByteString.fromString(json), stopAbove)

  "JsonValueScan.count" should {
    "count scalars, objects and arrays but not object keys" in {
      count("""{"a":1,"b":[true,null,"x"],"c":{"d":"e"}}""") shouldBe 8L // root, 1, array, true, null, "x", object c, "e"
      count("[]") shouldBe 1L
      count("[1,2,3]") shouldBe 4L
      count("""["a","b"]""") shouldBe 3L
      count("42") shouldBe 1L
    }

    "ignore structural characters, colons and escaped quotes inside strings" in {
      count("""["a,b","c:d","e\"f]g",{"k":"[{"}]""") shouldBe 6L
    }

    "count multi-character tokens once and tolerate whitespace" in {
      count(" [ 123 , -4.5e10 ,\n true ,\tnull ] ") shouldBe 5L
    }

    "stop as soon as the count passes the budget" in {
      count("[" + ("1," * 100000) + "1]", stopAbove = 10L) shouldBe 11L
      count("[1,2,3]", stopAbove = 4L) shouldBe 4L
    }

    "scan a body larger than its buffer with the same count" in {
      val body = (1 to 50000).map(i => s"""{"id":$i,"s":"v$i"}""").mkString("[", ",", "]")
      count(body) shouldBe 1L + 50000L * 3L
    }
  }
}
