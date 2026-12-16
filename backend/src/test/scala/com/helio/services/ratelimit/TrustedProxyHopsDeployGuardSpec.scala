package com.helio.services.ratelimit

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.file.{Files, Path, Paths}

/** HEL-837: both deploy paths must set the trusted-hop count. Losing it on Cloud Run turns every request into an
 *  address-less one (fail-open), so the deploy files are pinned here. */
class TrustedProxyHopsDeployGuardSpec extends AnyWordSpec with Matchers {

  private def repoFile(relative: String): String = {
    val candidates: Seq[Path] = Seq(Paths.get(relative), Paths.get("..").resolve(relative))
    Files.readString(candidates.find(Files.exists(_)).getOrElse(fail(s"cannot find $relative")))
  }

  /** The variable set to exactly `1`: the value must end there (so `=10` or `=1x` does not pass). */
  private val SetToOne = s"${ClientIpSource.HopsVariable}=1(?![0-9A-Za-z._-])"

  "the deploy configuration" should {
    "set the trusted proxy hop count in the CD workflow" in {
      repoFile(".github/workflows/cd-backend.yml") should include regex SetToOne
    }
    "set the trusted proxy hop count in the manual deploy script" in {
      repoFile("infra/deploy-backend.sh") should include regex SetToOne
    }
  }
}
