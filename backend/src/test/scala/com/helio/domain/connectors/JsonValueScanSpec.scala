package com.helio.domain.connectors

import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1012 D11: the streaming JSON-value count. Keys are not values; every scalar, object and array is. */
class JsonValueScanSpec extends AnyWordSpec with Matchers {

  private def count(json: String, stopAbove: Long = Long.MaxValue): Long = JsonValueScan.count(ByteString.fromString(json), stopAbove)

  private def counts(json: String): JsonValueScan.Counts = JsonValueScan.scan(ByteString.fromString(json), Long.MaxValue / 4)

  "JsonValueScan.scan keys (HEL-1961)" should {
    "count the keys of a flat object, and none for arrays and scalars" in {
      counts("""{"a":1,"b":"x","c":null}""") shouldBe JsonValueScan.Counts(values = 4L, keys = 3L)
      counts("[1,2,3]").keys shouldBe 0L
      counts("42").keys shouldBe 0L
    }

    "count the keys of nested objects and of objects inside arrays" in {
      counts("""{"a":{"b":{"c":1}},"d":[{"e":1},{"f":2,"g":3}]}""").keys shouldBe 7L
    }

    "count a key containing escaped quotes, colons and brackets once" in {
      counts("""{"a\"b:c]":1,"d":2}""") shouldBe JsonValueScan.Counts(values = 3L, keys = 2L)
    }

    "count a key followed by whitespace before the colon" in {
      counts("{\"a\" :1,\"b\"\n\t: 2}") shouldBe JsonValueScan.Counts(values = 3L, keys = 2L)
    }

    "not count string values, even ones that look like keys, as keys" in {
      counts("""["a:b","c",{"k":"v:w"}]""") shouldBe JsonValueScan.Counts(values = 5L, keys = 1L)
    }

    "count an empty object as a value with no keys" in {
      counts("{}") shouldBe JsonValueScan.Counts(values = 1L, keys = 0L)
      counts("""{"a":{}}""") shouldBe JsonValueScan.Counts(values = 2L, keys = 1L)
    }

    "keep counting keys across the 8 KiB buffer boundary" in {
      val body = (1 to 50000).map(i => s"""{"id":$i,"s":"v$i"}""").mkString("[", ",", "]")
      counts(body) shouldBe JsonValueScan.Counts(values = 1L + 50000L * 3L, keys = 100000L)
    }
  }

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
