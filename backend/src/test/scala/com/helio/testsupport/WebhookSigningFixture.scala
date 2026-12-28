package com.helio.testsupport

import com.helio.services.auth.{EnvMasterKeyProvider, MasterKeyError, MasterKeyProvider, WrappedKey}
import com.helio.services.sources.WebhookIngestSettings
import com.helio.services.sources.signing.UnverifiedBodyPool
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.util.ByteString
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.{Base64, UUID}
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** HEL-2271: master keys a spec can switch (rotation) or take away. Every key here is made up. */
final class SwitchableMasterKeys(initial: MasterKeyProvider) extends MasterKeyProvider {
  @volatile var current: MasterKeyProvider = initial
  @volatile var missing: Boolean           = false

  def wrapDataKey(dataKey: Array[Byte]): Either[MasterKeyError, WrappedKey] =
    if (missing) Left(MasterKeyError.NoKeyConfigured) else current.wrapDataKey(dataKey)

  def unwrapDataKey(wrapped: WrappedKey): Either[MasterKeyError, Array[Byte]] =
    if (missing) Left(MasterKeyError.NoKeyConfigured) else current.unwrapDataKey(wrapped)
}

object SwitchableMasterKeys {
  def key(fill: Char): String = Base64.getEncoder.encodeToString(Array.fill[Byte](32)(fill.toByte))

  def provider(current: (String, Char), previous: Option[(String, Char)] = None): EnvMasterKeyProvider =
    new EnvMasterKeyProvider(
      Map(EnvMasterKeyProvider.CurrentKeyEnvVar -> key(current._2), EnvMasterKeyProvider.CurrentKeyIdEnvVar -> current._1) ++
        previous.toSeq.flatMap { case (id, fill) =>
          Seq(EnvMasterKeyProvider.PreviousKeyEnvVar -> key(fill), EnvMasterKeyProvider.PreviousKeyIdEnvVar -> id)
        }
    )
}

/** HEL-2271: signed sources over the full route tree. The signing here is the test's own, independent of the server's. */
abstract class WebhookSigningFixture extends WebhookIngestFixture {

  protected val masterKeys = new SwitchableMasterKeys(SwitchableMasterKeys.provider("k1" -> 'a'))

  protected def unverifiedPool: UnverifiedBodyPool = null

  protected def deliveriesPerMinute: Int = WebhookIngestSettings.DefaultDeliveriesPerMinute

  override protected def webhookIngestSettings: Option[WebhookIngestSettings] =
    Some(WebhookIngestSettings(deliveriesPerMinute = deliveriesPerMinute, unverified = unverifiedPool, masterKeys = masterKeys))

  /** Joined from parts, so no scanner takes it for a real Stripe secret. */
  protected def stripeSecret(): String = "whsec" + "_" + UUID.randomUUID().toString.replace("-", "")

  protected def createSigned(service: String, rootSelector: Option[String] = None, user: String = userA): String = {
    val config = Map("service" -> JsString(service): (String, JsValue)) ++ rootSelector.map(s => "rootSelector" -> (JsString(s): JsValue))
    val body   = JsObject("name" -> JsString(s"$service hook"), "type" -> JsString("webhook"), "config" -> JsObject(config)).compactPrint
    val reply  = send(req(HttpMethods.POST, "/api/sources", user, Some(body)))
    assert(reply.status == 201, s"create answered ${reply.status}: ${reply.body}")
    reply.json.fields("source").asJsObject.fields("id").asInstanceOf[JsString].value
  }

  protected def secretReply(sourceId: String, secret: Option[String], user: String = userA): Reply =
    send(req(HttpMethods.POST, s"/api/data-sources/$sourceId/signing-secret", user,
      secret.map(s => JsObject("secret" -> JsString(s)).compactPrint)))

  /** A fresh source of `service` with its secret; answers (id, secret). */
  protected def newSigned(service: String, rootSelector: Option[String] = None, user: String = userA): (String, String) = {
    val id     = createSigned(service, rootSelector, user)
    val pasted = if (service == "stripe") Some(stripeSecret()) else None
    val reply  = secretReply(id, pasted, user)
    assert(reply.status == 201, s"secret create answered ${reply.status}: ${reply.body}")
    id -> pasted.getOrElse(reply.json.fields("secret").asInstanceOf[JsString].value)
  }

  protected def hmacHex(secret: String, bytes: Array[Byte]): String = {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"))
    mac.doFinal(bytes).map(b => f"${b & 0xff}%02x").mkString
  }

  protected def githubHeaders(secret: String, body: String, event: String = "issues"): Seq[HttpHeader] = Seq(
    RawHeader("X-Hub-Signature-256", "sha256=" + hmacHex(secret, body.getBytes(StandardCharsets.UTF_8))),
    RawHeader("X-GitHub-Event", event)
  )

  protected def stripeHeaders(secret: String, body: String, t: Long = Instant.now().getEpochSecond): Seq[HttpHeader] =
    Seq(RawHeader("Stripe-Signature", s"t=$t,v1=${hmacHex(secret, s"$t.$body".getBytes(StandardCharsets.UTF_8))}"))

  protected def headersFor(service: String, secret: String, body: String): Seq[HttpHeader] =
    if (service == "stripe") stripeHeaders(secret, body) else githubHeaders(secret, body)

  protected def signed(sourceId: String, headers: Seq[HttpHeader], body: String,
                       contentType: ContentType = ContentTypes.`application/json`): HttpRequest = {
    val entity = HttpEntity(contentType.asInstanceOf[ContentType.NonBinary], ByteString(body))
    headers.foldLeft(HttpRequest(HttpMethods.POST, ingestUri(sourceId), entity = entity))(_ addHeader _)
  }

  protected def postSigned(service: String, sourceId: String, secret: String, body: String): Reply =
    send(signed(sourceId, headersFor(service, secret, body), body))

  protected def comparable(r: Reply): (Int, String, Vector[(String, String)]) =
    (r.status, r.body, r.headers.filterNot(_._1.equalsIgnoreCase("date")))

  protected def privileged[T](action: DBIO[T]): T = await(privilegedDb.run(action))

  protected def signingLinks(sourceId: String): Int =
    privileged(sql"SELECT count(*) FROM webhook_signing_secrets WHERE data_source_id = $sourceId".as[Int].head)

  protected def secretRows(sourceId: String): Int =
    privileged(sql"SELECT count(*) FROM connector_credentials WHERE name = ${"webhook:" + sourceId}".as[Int].head)

  protected def statusOf(sourceId: String, user: String = userA): JsObject = {
    val reply = send(req(HttpMethods.GET, s"/api/data-sources/$sourceId/ingest-token", user))
    assert(reply.status == 200, s"status answered ${reply.status}: ${reply.body}")
    reply.json
  }
}
