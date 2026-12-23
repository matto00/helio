package com.helio.services

import com.helio.api.protocols.patchsets.{Edit, PatchSet, PatchSetApplyResponse, PatchSetPreviewResponse}
import com.helio.domain.model.AuthenticatedUser
import com.helio.testsupport.TestSchemaUnits

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2215 (specs only): the REQUIRED-parameter entry points of the patch-set services without their `SchemaUnit`; see
 *  `com.helio.services.sources`'s package object. */
package object patchsets {

  implicit class PatchSetApplyServiceNoUnit(private val s: patchsets.PatchSetApplyService) extends AnyVal {
    def apply(patchSet: PatchSet, user: AuthenticatedUser): Future[Either[ServiceError, PatchSetApplyResponse]] =
      s.apply(patchSet, user, TestSchemaUnits.unit())
    def checkStale(patchSet: PatchSet, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
      s.checkStale(patchSet, user, TestSchemaUnits.unit())
  }

  implicit class PatchSetPreviewServiceNoUnit(private val s: patchsets.PatchSetPreviewService) extends AnyVal {
    def preview(patchSet: PatchSet, user: AuthenticatedUser): Future[Either[ServiceError, PatchSetPreviewResponse]] =
      s.preview(patchSet, user, TestSchemaUnits.unit())
  }

  /** The resolver entry point, for the spec that drives it directly (`PatchSetPreviewOutputContextSpec`). */
  implicit class PatchSetApplyResolversNoUnit(private val r: patchsets.PatchSetApplyResolvers.type) extends AnyVal {
    def resolveAll(edits: Vector[Edit], user: AuthenticatedUser, ctx: patchsets.PatchSetApplyContext)(implicit ec: ExecutionContext): Future[Either[ServiceError, Vector[patchsets.ResolvedEdit]]] =
      r.resolveAll(edits, user, ctx, TestSchemaUnits.unit())
  }
}
