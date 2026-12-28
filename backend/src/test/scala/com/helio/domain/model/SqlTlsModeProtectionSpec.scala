package com.helio.domain.model

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2281 D1: only going from a mode to one that protects less is weakening. */
class SqlTlsModeProtectionSpec extends AnyWordSpec with Matchers {

  "SqlTlsMode.weakens" should {
    "be true for verify to insecure and for no other pair" in {
      import SqlTlsMode.{Insecure, Verify, weakens}
      val pairs = for (from <- Seq(Verify, Insecure); to <- Seq(Verify, Insecure)) yield (from, to)
      pairs.filter { case (from, to) => weakens(from, to) } shouldBe Seq((Verify, Insecure))
    }
  }
}
