package com.helio.api.routes.sources

import com.helio.domain.model.UserTier
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.auth.{MasterKeyError, MasterKeyProvider, WrappedKey}
import com.helio.services.sources.{WebhookIngestService, WebhookIngestSettings, WebhookRefusal, WebhookSignedIngestService}
import com.helio.services.sources.signing.{FlatBuffer, GitHubSignatureScheme, PresentedSignature, SecretPolicy, UnverifiedBodyPool, WebhookSignatureScheme}
import com.helio.testsupport.{FeatureFlagTestSupport, WebhookSigningFixture}
import org.apache.pekko.util.ByteString
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** HEL-2271 (design D3 step 4, C2): every request that reaches verification costs one decrypt and one HMAC over its whole body, whatever
 *  the lookup found, so the time of the 401 says nothing about the source. The work is COUNTED, never timed. */
class WebhookSignedWorkSpec extends WebhookSigningFixture {

  /** GitHub's scheme, noting the bytes of every HMAC it computes. */
  private final class CountingScheme extends WebhookSignatureScheme {
    val hashed = new ConcurrentLinkedQueue[Integer]()
    val id     = GitHubSignatureScheme.id
    val header = GitHubSignatureScheme.header
    val secretPolicy: SecretPolicy                                          = GitHubSignatureScheme.secretPolicy
    def present(value: String, now: Instant): Option[PresentedSignature] = GitHubSignatureScheme.present(value, now)
    override def matches(presented: PresentedSignature, secret: Array[Byte], body: ByteString): Boolean = {
      hashed.add(body.length)
      super.matches(presented, secret, body)
    }
  }

  /** The fixture's keys, counting the unwraps: one per decrypt attempted. */
  private val unwraps = new AtomicInteger(0)
  private val counted = new MasterKeyProvider {
    def wrapDataKey(dataKey: Array[Byte]): Either[MasterKeyError, WrappedKey] = masterKeys.wrapDataKey(dataKey)
    def unwrapDataKey(wrapped: WrappedKey): Either[MasterKeyError, Array[Byte]] = {
      unwraps.incrementAndGet()
      masterKeys.unwrapDataKey(wrapped)
    }
  }

  private val Body = ByteString("""[{"a":1}]""")

  private lazy val service = {
    implicit val ec: ExecutionContext = ExecutionContext.global
    val repo = new DataSourceRepository(ctx)(ec)
    val gate = FeatureFlagTestSupport.gate(featureFlagsFor, UserTier.Owner)
    new WebhookSignedIngestService(repo, gate, new WebhookIngestService(repo, gate, WebhookIngestSettings()), counted,
      new UnverifiedBodyPool())
  }

  /** (answer status, bytes of each HMAC, decrypts) of one wrongly signed delivery to `pathId`. */
  private def work(pathId: String): (Int, Vector[Int], Int) = {
    val scheme    = new CountingScheme
    val presented = PresentedSignature(Array.emptyByteArray, Vector(new Array[Byte](32)))
    unwraps.set(0)
    val outcome = Await.result(
      service.deliver(pathId, scheme, presented, "net", setupCheck = false,
        (buffer: FlatBuffer, _: UnverifiedBodyPool) => Future.successful(Right(buffer.append(Body).result()): Either[WebhookRefusal, ByteString])),
      20.seconds)
    (outcome.left.map(_.status).left.getOrElse(200), scheme.hashed.asScala.toVector.map(_.intValue), unwraps.get)
  }

  "a signed request that does not verify" should {
    "cost one HMAC over the whole body and one decrypt, whatever it names" in {
      val targets = Vector(
        "a source with a secret" -> newSigned("github")._1,
        "a source with no secret" -> createSigned("github"),
        "a source of the other service" -> newSigned("stripe")._1,
        "a token source" -> newHook()._1,
        "an unknown id" -> UUID.randomUUID().toString,
        "an id Helio never mints" -> "%00"
      )
      val measured = targets.map { case (name, id) => name -> work(id) }
      measured shouldBe targets.map { case (name, _) => name -> ((401, Vector(Body.length), 1)) }
    }

    // The failed decrypt of the broken row, and the throwaway one that stands in for a good row's.
    "cost the same HMAC for a secret that cannot be decrypted, and still one whole decrypt" in {
      val (id, _) = newSigned("github")
      privileged(sqlu"UPDATE connector_credentials SET ciphertext = decode('00112233', 'hex') WHERE name = ${"webhook:" + id}")
      work(id) shouldBe ((401, Vector(Body.length), 2))
    }
  }
}
