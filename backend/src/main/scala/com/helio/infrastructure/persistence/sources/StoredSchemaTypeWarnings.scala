package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.PipelineAnalyzeService
import com.helio.domain.model.DataFieldType
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.ExecutionContext

/** HEL-2215 D8: the unknown-type WARN `schemaFieldJsonFormat.read` logs for each stored element whose type is not canonical even after
 *  `canonicalizeLegacy`, without parsing the stored column. One SQL statement returns only those elements' `name` and raw `type` (a small result),
 *  and each is logged with the format's own line from its own logger, so a run's log is the same as when the column was parsed. The caller runs
 *  this only for a column whose shape the format reads (an array of objects with a string `name` and `type`). */
private[persistence] object StoredSchemaTypeWarnings {

  /** The elements of source `id`'s stored column (restricted to `ownerId` when given) that carry an unrecognised type, in element order. */
  def offenders(id: String, ownerId: Option[String]): DBIO[Vector[(String, String)]] = {
    val canonical = DataFieldType.CanonicalWireValues.map(v => s"'$v'").mkString(",")
    val anyOwner  = ownerId.isEmpty
    val owner     = ownerId.getOrElse("00000000-0000-0000-0000-000000000000")
    sql"""SELECT e.v->>'name', e.v->>'type'
          FROM data_sources d, jsonb_array_elements(CASE WHEN jsonb_typeof(d.inferred_schema) = 'array' THEN d.inferred_schema ELSE '[]'::jsonb END) WITH ORDINALITY e(v, ord)
          WHERE d.id = $id AND ($anyOwner OR d.owner_id = $owner::uuid)
            AND (CASE e.v->>'type' WHEN 'number' THEN 'float' WHEN 'double' THEN 'float' WHEN 'long' THEN 'integer' WHEN 'date' THEN 'timestamp'
                      ELSE e.v->>'type' END) NOT IN (#$canonical)
          ORDER BY e.ord""".as[(String, String)].map(_.toVector)(ExecutionContext.parasitic)
  }

  def log(found: Vector[(String, String)]): Unit = found.foreach { case (name, raw) => PipelineAnalyzeService.warnUnrecognizedType(name, raw) }
}
