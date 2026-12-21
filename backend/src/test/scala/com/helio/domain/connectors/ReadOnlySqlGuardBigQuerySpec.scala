package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-527: the `bigquery` dialect of the shared guard (mysql scanners: backtick identifiers, `#` comments) plus EXPORT. */
class ReadOnlySqlGuardBigQuerySpec extends AnyWordSpec with Matchers {

  private def check(q: String) = ReadOnlySqlGuard.check(q, "bigquery")

  "the bigquery dialect" should {
    "accept plain selects and backtick-quoted identifiers" in {
      check("SELECT a, b FROM ds.t WHERE a > 1") shouldBe Right(())
      check("SELECT a FROM `my-project.ds.t`") shouldBe Right(())
      check("SELECT a FROM ds.t # trailing comment") shouldBe Right(())
    }
    "refuse DDL and DML" in {
      for (q <- Seq("DELETE FROM ds.t WHERE true", "INSERT INTO ds.t VALUES (1)", "UPDATE ds.t SET a = 1 WHERE true", "CREATE TABLE ds.x AS SELECT 1", "DROP TABLE ds.t", "TRUNCATE TABLE ds.t"))
        check(q).isLeft shouldBe true
    }
    "refuse scripting, MERGE, EXECUTE and CALL" in {
      for (q <- Seq("MERGE ds.t USING ds.s ON true WHEN MATCHED THEN DELETE", "DECLARE x INT64", "BEGIN SELECT 1; END", "EXECUTE IMMEDIATE 'select 1'", "CALL ds.proc()"))
        check(q).isLeft shouldBe true
    }
    "refuse EXPORT DATA" in {
      check("EXPORT DATA OPTIONS(uri='gs://b/x') AS SELECT 1").isLeft shouldBe true
    }
    "refuse stacked statements" in {
      check("SELECT 1; SELECT 2").isLeft shouldBe true
    }
    "document the known limitation: an identifier holding a whole-word update/delete/create is refused" in {
      check("SELECT a FROM `p.update-logs.t`").isLeft shouldBe true
    }
  }
}
