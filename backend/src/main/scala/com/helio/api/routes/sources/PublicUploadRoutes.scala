package com.helio.api.routes.sources

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.{ContentType, ContentTypes, HttpEntity, HttpResponse, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.{`Cache-Control`, CacheDirective, CacheDirectives}
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import com.helio.api._
import com.helio.api.protocols.IdParsing.ImageUploadIdSegment
import com.helio.services.sources.ImageUploadService

import scala.concurrent.ExecutionContextExecutor

/** Unauthenticated byte-serving endpoint for uploaded panel-literal images
 *  (HEL-246): `GET /api/uploads/image/:id`. Mounted alongside
 *  `PublicDashboardRoutes` under `optionalAuthenticate` in `ApiRoutes` —
 *  a plain `<img src>` cannot carry the Bearer token the rest of the API
 *  requires, so the UUID id itself is the access capability (matching the
 *  pre-existing trust model where any external `imageUrl` was already
 *  fetched with no auth check). See design.md Decision 2.
 *
 *  Caching (HEL-2105): uploads are immutable under their id, so a `200` carries
 *  `Cache-Control: private, max-age=2592000, immutable` (browser cache only, 30 days).
 *  Every other outcome (404, 5xx) carries no `Cache-Control` from this route: the
 *  header is attached on the success `complete` only, never around the route. */
final class PublicUploadRoutes(
    imageUploadService: ImageUploadService
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val executionContext: ExecutionContextExecutor = system.executionContext

  val routes: Route =
    pathPrefix("uploads" / "image" / ImageUploadIdSegment) { id =>
      get {
        onSuccess(imageUploadService.find(id)) {
          case None =>
            complete(StatusCodes.NotFound, ErrorResponse("Not found"))
          case Some((upload, bytes)) =>
            complete(
              HttpResponse(
                entity  = HttpEntity(parseContentType(upload.mimeType), bytes),
                headers = List(`Cache-Control`(ImageCacheDirectives))
              )
            )
        }
      }
    }

  /** `private, max-age=2592000, immutable`: uploads never change under an id, so a browser
   *  may reuse the bytes for 30 days; `private` keeps shared caches (proxy/CDN) out. */
  private val ImageMaxAgeSeconds: Long = 30L * 24 * 60 * 60

  /** Pekko's Scala model has no `immutable` directive, so it is a custom one. */
  private val ImmutableDirective: CacheDirective = CacheDirective.CustomCacheDirective("immutable", None)

  private val ImageCacheDirectives: List[CacheDirective] =
    List(CacheDirectives.`private`(), CacheDirectives.`max-age`(ImageMaxAgeSeconds), ImmutableDirective)

  /** `mimeType` always comes from `ImageUploadService`'s own controlled
   *  literal map (`image/png`, `image/jpeg`, `image/gif`, `image/webp`), so
   *  this always parses — the fallback exists only as a defensive default. */
  private def parseContentType(mimeType: String): ContentType =
    ContentType.parse(mimeType).getOrElse(ContentTypes.`application/octet-stream`)
}
