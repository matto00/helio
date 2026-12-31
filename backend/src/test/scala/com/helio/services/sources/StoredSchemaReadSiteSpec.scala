package com.helio.services.sources

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.File
import scala.io.Source

/** HEL-2239 D8: a source's stored column list can be Sleeper-sized (hundreds of MiB parsed), so every place that selects the column or reads a source's
 *  `.inferredSchema` is listed here with why it is safe. A new one fails this spec until it is added with its reason: read the list through
 *  `StoredSchemaLists` (or `SourceListReads`), which claim what they hold, and never through a row read, which carries none.
 *
 *  A source-text scan of `backend/src/main` (the pattern of `RestSourceConstructionSiteSpec`), not a structural check: comments are dropped, and a line
 *  counts when it names the column (`inferred_schema`) or selects a member called `inferredSchema`. The count per file is exact. */
class StoredSchemaReadSiteSpec extends AnyWordSpec with Matchers {

  private val pattern = "\\.inferredSchema\\b|inferred_schema".r

  private def counts(line: String): Boolean = {
    val text = line.trim
    if (text.startsWith("*") || text.startsWith("/*") || text.startsWith("//")) false
    else pattern.findFirstIn(text.indexOf("//") match { case -1 => text; case i => text.substring(0, i) }).isDefined
  }

  private val Written   = "answers a source this request has just created or written, whose list it already holds"
  private val Responses = "a member of a response object, not a stored source"
  private val Sql       = "SQL: counts, projects or compares the column in the database, never handing the whole document to the JVM"
  private val Writes    = "writes the column, or attaches the list just written to the source it answers"
  private val Held      = "a list this request already read under a claim (or within the ordinary size) through StoredSchemaLists"

  /** File (under `com/helio/`) -> (lines that match, why they are safe). */
  private val allowed: Map[String, (Int, String)] = Map(
    "api/routes/SchemaShells.scala"                                  -> (5 -> Responses),
    "api/routes/SourceListBody.scala"                                -> (1 -> "the nullability of one probe entry"),
    "api/routes/sources/DataSourcePreviewRoutes.scala"               -> (1 -> s"$Held: the refresh's answer"),
    "api/routes/sources/DataSourceRoutes.scala"                      -> (9 -> Written),
    "api/routes/sources/SourcePreviewRoutes.scala"                   -> (1 -> Written),
    "domain/connectors/BigQueryConnectorDriver.scala"                -> (2 -> "a function of that name on BigQueryTypes"),
    "domain/connectors/SnowflakeConnectorDriver.scala"               -> (1 -> "a function of that name on SnowflakeTypes"),
    "infrastructure/persistence/pipelines/PipelineDriftOps.scala"    -> (1 -> Sql),
    "infrastructure/persistence/pipelines/PipelineLastRunOps.scala"  -> (1 -> Sql),
    "infrastructure/persistence/sources/DataSourceAppendOps.scala"   -> (1 -> Writes),
    "infrastructure/persistence/sources/DataSourceListPageOps.scala" -> (4 -> Sql),
    // The explicit whole-column reads here are only the fallbacks for a list of a shape that does not map, which fail as they always did.
    "infrastructure/persistence/sources/DataSourceReadOps.scala"     -> (3 -> "the run read's shape check and its bad-shape fallback"),
    "infrastructure/persistence/sources/DataSourceRepository.scala"  -> (1 -> "the column's definition; it is not in the row projection"),
    "infrastructure/persistence/sources/DataSourceRowOps.scala"      -> (2 -> Writes),
    "infrastructure/persistence/sources/DataSourceSchemaOps.scala"   -> (1 -> Writes),
    // HEL-2279: read only when an incremental SQL source holds rows, whose list `ColumnMerge` bounded as they were stored.
    "infrastructure/persistence/sources/DataSourceSqlSettingsOps.scala" -> (1 -> "a pulled source's list: merged, then written"),
    "infrastructure/persistence/sources/DataSourceStoredSchemaOps.scala" -> (4 -> s"$Sql; one bad-shape fallback"),
    // HEL-606: a webhook source's list is bounded where it is stored: one delivery's (1,000 columns, names inside a 2 MiB body) in `replace`
    // mode, `ColumnMerge`'s 1,000 columns and 640,000 name characters in `incremental` mode.
    "infrastructure/persistence/sources/DataSourceWebhookModeOps.scala"  -> (1 -> "a webhook list, bounded by ingest, read to check a mode switch"),
    // HEL-609: the append (merge, then write) moved here from the webhook store.
    "infrastructure/persistence/sources/DataSourceRowAppendOps.scala"    -> (2 -> "a webhook list, bounded by ingest: merged, then written"),
    "infrastructure/persistence/sources/DataSourceWriteOps.scala"    -> (3 -> Writes),
    "infrastructure/persistence/sources/StoredSchemaTypeWarnings.scala" -> (1 -> Sql),
    "services/patchsets/PatchSetApplyForward.scala"                  -> (1 -> Written),
    "services/patchsets/PatchSetPreviewSourceProjection.scala"       -> (1 -> Written),
    "services/patchsets/PatchSetSourceStates.scala"                  -> (1 -> Held),
    "services/patchsets/PatchSetTargetFingerprint.scala"             -> (1 -> s"$Held: the resolved prior source"),
    "services/pipelines/PipelineAnalyzeProjection.scala"             -> (1 -> s"$Held: the roots analyze attached"),
    "services/pipelines/PipelineRootWrites.scala"                    -> (1 -> Written),
    "services/pipelines/PipelineStepOwnership.scala"                 -> (1 -> s"$Held: the resolver the caller passes in attached it"),
    "services/pipelines/ProposalResolveOps.scala"                    -> (2 -> Written),
    "services/sources/CreateSourceEnvelope.scala"                    -> (2 -> s"$Held: the previous list, or the one just saved"),
    "services/sources/SourceConfigEditService.scala"                 -> (3 -> s"$Held: the previous list"),
    "services/sources/WebhookConfigEdit.scala"                       -> (2 -> s"$Held: a webhook source's list, claimed before the edit is saved")
  )

  private def mainRoot(): File = {
    def search(dir: File, left: Int): File =
      if (new File(dir, "backend/src/main").isDirectory) new File(dir, "backend/src/main/scala/com/helio")
      else if (left <= 0 || dir.getParentFile == null) fail("could not locate backend/src/main")
      else search(dir.getParentFile, left - 1)
    search(new File(".").getCanonicalFile, 5)
  }

  private def scalaFiles(dir: File): Vector[File] =
    Option(dir.listFiles()).map(_.toVector).getOrElse(Vector.empty).flatMap { f =>
      if (f.isDirectory) scalaFiles(f) else if (f.getName.endsWith(".scala")) Vector(f) else Vector.empty
    }

  "reads of a source's stored column list in backend/src/main" should {
    "be exactly the listed ones" in {
      val root  = mainRoot()
      val found = scalaFiles(root).flatMap { file =>
        val source = Source.fromFile(file, "UTF-8")
        val lines  = try source.getLines().count(counts) finally source.close()
        Option.when(lines > 0)(file.getAbsolutePath.stripPrefix(root.getAbsolutePath + File.separator) -> lines)
      }.toMap
      val listed = allowed.map { case (file, (n, _)) => file -> n }
      withClue(s"unlisted or changed: ${(found.toSet diff listed.toSet).toVector.sorted}; listed but gone: ${(listed.toSet diff found.toSet).toVector.sorted}") {
        found shouldBe listed
      }
      allowed.values.map(_._2).count(_.trim.isEmpty) shouldBe 0
    }

    "count a select and a column name, and not a named argument or a comment (the scan's own probe)" in {
      counts("      Some(ds.inferredSchema)") shouldBe true
      counts("      sqlu\"SELECT inferred_schema FROM data_sources\"") shouldBe true
      counts("      inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = false)") shouldBe false
      counts("   *  reads `ds.inferredSchema`") shouldBe false
      counts("      val x = 1 // ds.inferredSchema") shouldBe false
    }
  }
}
