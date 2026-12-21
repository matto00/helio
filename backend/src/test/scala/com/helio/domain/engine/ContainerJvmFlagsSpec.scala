package com.helio.domain.engine

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.file.{Files, Paths}
import scala.jdk.CollectionConverters._

/** HEL-1660 (owner ruling 7, AC7): the production container JVM exits on OutOfMemoryError so a damaged instance restarts instead of
 *  carrying on. The flag lives only in the `Dockerfile` ENTRYPOINT, so this reads it from there. */
class ContainerJvmFlagsSpec extends AnyWordSpec with Matchers {

  // sbt forks the test JVM in `backend/`; the Dockerfile sits at the repository root.
  private val entrypoint: Vector[String] =
    Files.readAllLines(Paths.get("..", "Dockerfile")).asScala.toVector.dropWhile(!_.startsWith("ENTRYPOINT"))

  "the Dockerfile ENTRYPOINT" should {
    "pass -XX:+ExitOnOutOfMemoryError to the JVM" in {
      entrypoint should not be empty
      entrypoint.exists(_.contains("\"-XX:+ExitOnOutOfMemoryError\"")) shouldBe true
    }

    // HEL-578: 3 GiB x 50% is the same 1,536 MB heap as 2 GiB x 75% was, so every budget sized on it stands; the other half
    // holds the Parquet child JVM. `check-cloud-run-cpu.mjs` checks the memory side of the same product.
    "keep the 1,536 MB heap the read budgets were sized against (50% of the 3 GiB container, 33.3% initial)" in {
      entrypoint.exists(_.contains("\"-XX:MaxRAMPercentage=50.0\"")) shouldBe true
      entrypoint.exists(_.contains("\"-XX:InitialRAMPercentage=33.3\"")) shouldBe true
    }
  }
}
