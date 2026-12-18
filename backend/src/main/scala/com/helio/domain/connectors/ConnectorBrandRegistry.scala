package com.helio.domain.connectors

import com.helio.domain.connectors.{ConnectorAuthType => Auth}

/** The static, ordered brand list the picker renders (HEL-2181). Order is picker order. The eight shipped brands are
 *  generic, one per source kind, with plain icons: no third-party logo ships until its connector exists.
 *
 *  Reads `ConnectorRegistry` only through [[violations]] (a lazy call), so it adds no initialisation cycle with
 *  `DataSourceKind.All`. */
object ConnectorBrandRegistry {

  private def generic(
      kind: String,
      displayName: String,
      transport: ConnectorTransport,
      authTypes: Vector[ConnectorAuthType],
      iconKey: String
  ): ConnectorBrand =
    ConnectorBrand(kind, displayName, kind, transport, authTypes, BrandIcon.Generic(iconKey), None, LogoUsage.NoThirdPartyMark)

  val all: Vector[ConnectorBrand] = Vector(
    generic("rest_api", "REST API", ConnectorTransport.Http, Vector(Auth.NoAuth, Auth.Bearer, Auth.ApiKey), "globe"),
    generic("csv", "CSV File", ConnectorTransport.File, Vector(Auth.NoAuth), "file-spreadsheet"),
    generic("dataset", "Manual", ConnectorTransport.Manual, Vector(Auth.NoAuth), "table"),
    generic("sql", "SQL Database", ConnectorTransport.Sql, Vector(Auth.Basic), "database"),
    generic("text", "Text/Markdown", ConnectorTransport.File, Vector(Auth.NoAuth), "file-text"),
    generic("pdf", "PDF", ConnectorTransport.File, Vector(Auth.NoAuth), "file"),
    generic("image", "Image", ConnectorTransport.File, Vector(Auth.NoAuth), "image"),
    // HEL-527: no Google logo ships (Google Cloud's brand rules were not checked for this use), so a generic icon.
    generic("bigquery", "Google BigQuery", ConnectorTransport.Http, Vector(Auth.ServiceAccount), "warehouse")
  )

  /** Every broken invariant in `brands`, as readable messages; empty when the list is sound. The invariant test runs
   *  this over [[all]]; a unit test feeds it broken lists to prove each rule can fail. */
  def violations(brands: Vector[ConnectorBrand]): Vector[String] = {
    val dupes = brands.groupBy(_.id).collect { case (id, bs) if bs.size > 1 => s"duplicate brand id '$id'" }.toVector
    val perBrand = brands.flatMap { b =>
      val kindProblem = ConnectorRegistry.all.find(_.kind == b.kind) match {
        case None => Vector(s"brand '${b.id}' names unknown kind '${b.kind}'")
        case Some(meta) if meta.transport != b.transport =>
          Vector(s"brand '${b.id}' transport ${b.transport.wire} differs from kind '${b.kind}' transport ${meta.transport.wire}")
        case Some(_) => Vector.empty
      }
      val logoProblem = (b.icon, b.logoUsage) match {
        case (_: BrandIcon.Logo, _: LogoUsage.Checked) => Vector.empty
        case (_: BrandIcon.Logo, _)                    => Vector(s"brand '${b.id}' ships a logo with no checked usage record")
        case _                                         => Vector.empty
      }
      val authProblem = if (b.authTypes.isEmpty) Vector(s"brand '${b.id}' declares no auth type") else Vector.empty
      kindProblem ++ logoProblem ++ authProblem
    }
    dupes ++ perBrand
  }
}
