package com.helio.api.routes.sources

import com.helio.domain.connectors.{DefaultReadPools, PrincipalSlots, WeightedReadPool}
import com.helio.domain.model.{DataSourceId, UserId, UserTier}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.sources.{WebhookIngestService, WebhookIngestSettings, WebhookRefusal, WebhookSignedIngestService}
import com.helio.services.sources.signing.{FlatBuffer, GitHubSignatureScheme, UnverifiedBodyPool, UnverifiedHold}
import com.helio.testsupport.{FeatureFlagTestSupport, Reply, WebhookSigningFixture}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.util.ByteString

import java.lang.ref.WeakReference
import java.net.InetAddress
import java.nio.charset.StandardCharsets.UTF_8
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future, Promise}

/** HEL-2271 task 5.5 (design D4a): an exit that does not store holds nothing while its note waits on the database, the per-source limit
 *  comes first, and the statements one source can cause are bounded. The repository here blocks and counts every note. */
class WebhookSignedNoteSpec extends WebhookSigningFixture {

  private val Mib = 1024L * 1024

  private val refusals = new AtomicInteger(0)
  private val setups   = new AtomicInteger(0)
  private val limits   = new AtomicInteger(0)
  @volatile private var gate: Promise[Unit] = Promise.successful(())

  private def statements: Int = refusals.get + setups.get + limits.get

  private var repo: DataSourceRepository = _

  override protected def dataSourceRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): DataSourceRepository = {
    repo = new DataSourceRepository(ctx)(ec) {
      override def noteWebhookRefusal(owner: UserId, id: DataSourceId, credentialId: UUID, reason: String, at: Instant): Future[Unit] = {
        refusals.incrementAndGet()
        gate.future.flatMap(_ => super.noteWebhookRefusal(owner, id, credentialId, reason, at))(ec)
      }
      override def noteWebhookSetupCheck(owner: UserId, id: DataSourceId, credentialId: UUID, at: Instant): Future[Boolean] = {
        setups.incrementAndGet()
        gate.future.flatMap(_ => super.noteWebhookSetupCheck(owner, id, credentialId, at))(ec)
      }
      override def noteWebhookLimited(owner: UserId, id: DataSourceId, credentialId: UUID, at: Instant): Future[Unit] = {
        limits.incrementAndGet()
        gate.future.flatMap(_ => super.noteWebhookLimited(owner, id, credentialId, at))(ec)
      }
    }
    repo
  }

  private val pool = new UnverifiedBodyPool()

  override protected def unverifiedPool: UnverifiedBodyPool = pool

  /** Runs `test` with every note blocked, and counts from zero; the notes are let through afterwards. */
  private def blocked[T](test: => T): T = {
    Vector(refusals, setups, limits).foreach(_.set(0))
    gate = Promise[Unit]()
    try test finally { gate.trySuccess(()); () }
  }

  private def eventually(check: => Boolean, what: => String): Unit = {
    val deadline = 8.seconds.fromNow
    while (!check && deadline.hasTimeLeft()) Thread.sleep(20)
    assert(check, what)
  }

  /** Holds the whole of `owner`'s cap, as eight waiting megabytes of theirs would. */
  private def capped[T](owner: String)(test: => T): T = {
    val hold: UnverifiedHold = Await.result(pool.admit("cap-holder")(ExecutionContext.global), 2.seconds).get
    hold.releaseSlot()
    hold.reserve(pool.ownerCap - UnverifiedBodyPool.InitialBytes) shouldBe true
    hold.claimFor(owner) shouldBe true
    try test finally hold.release()
  }

  private val Sender = "203.0.113.40"
  private lazy val Large = Vector.fill(128)(s"""{"v":"${"x" * 15000}"}""").mkString("[", ",", "]")

  private def deliver(id: String, secret: String, json: String): Future[Reply] =
    sendF(signed(id, githubHeaders(secret, json), json)
      .addAttribute(AttributeKeys.remoteAddress, RemoteAddress(InetAddress.getByName(Sender))))

  "an owner over their byte cap, while every note waits on the database" should {
    "hold nothing, leave another owner's delivery accepted, and send at most 31 statements for one source" in {
      val (mine, mySecret)      = newSigned("github")
      val (theirs, theirSecret) = newSigned("github", user = userB)
      capped(userA) {
        val base = pool.bytes.inUse
        base shouldBe pool.ownerCap
        blocked {
          val pending = (1 to 31).map { n =>
            val reply = deliver(mine, mySecret, Large)
            eventually(statements == n, s"delivery $n reached no note: $statements")
            eventually(pool.bytes.inUse == base, s"delivery $n still holds ${(pool.bytes.inUse - base) / Mib} MiB")
            pool.ownerHeld(userA) shouldBe pool.ownerCap
            reply
          }
          // Thirty cap refusals counted by the per-source limit, then the limit's one note.
          (refusals.get, limits.get) shouldBe ((30, 1))
          (32 to 40).foreach(_ => Await.result(deliver(mine, mySecret, Large), 5.seconds).status shouldBe 429)
          statements shouldBe 31
          Await.result(deliver(theirs, theirSecret, Large), 5.seconds).status shouldBe 200
          pending.count(_.isCompleted) shouldBe 0
          gate.success(())
          pending.map(Await.result(_, 20.seconds).status).groupBy(identity).view.mapValues(_.size).toMap shouldBe Map(503 -> 30, 429 -> 1)
        }
      }
    }
  }

  // ── Every exit of the table that waits on the database, at the service, so the body's array can be watched ──

  private def service(perMinute: Int, readPools: DefaultReadPools = new DefaultReadPools()): WebhookSignedIngestService = {
    implicit val ec: ExecutionContext = ExecutionContext.global
    val featureGate = FeatureFlagTestSupport.gate(featureFlagsFor, UserTier.Owner)
    val settings    = WebhookIngestSettings(deliveriesPerMinute = perMinute, readPools = readPools)
    new WebhookSignedIngestService(repo, featureGate, new WebhookIngestService(repo, featureGate, settings), masterKeys, pool)
  }

  /** One verified delivery whose body array and buffer are only watched, never kept by this spec. */
  private def watched(
      target: WebhookSignedIngestService, id: String, secret: String, json: String, ping: Boolean = false
  ): (Future[Either[WebhookRefusal, Any]], () => Boolean) = {
    var body: WeakReference[Array[Byte]] = null
    var buffer: WeakReference[FlatBuffer] = null
    val presented = GitHubSignatureScheme.present("sha256=" + hmacHex(secret, json.getBytes(UTF_8)), Instant.now()).get
    val outcome = target.deliver(id, GitHubSignatureScheme, presented, "net", setupCheck = ping, (b, _) => {
      val array = json.getBytes(UTF_8)
      body = new WeakReference(array)
      buffer = new WeakReference(b)
      Future.successful(Right(ByteString.fromArrayUnsafe(array)))
    })
    outcome -> (() => { System.gc(); body != null && body.get == null && buffer.get == null })
  }

  private def holdsNothing(owner: String, collected: () => Boolean, baseOwner: Long = 0L): Unit = {
    eventually(pool.bytes.inUse == baseOwner && pool.slots.principalsTracked == 0, s"the pool still holds ${pool.bytes.inUse - baseOwner} bytes")
    pool.ownerHeld(owner) shouldBe baseOwner
    eventually(collected(), "the body is still reachable while its note waits")
  }

  private val Rows = """[{"a":1}]"""

  "each exit that does not store" should {
    def exit(name: String, counter: AtomicInteger, status: Option[Int], perMinute: Int = 30, json: String = Rows,
             ping: Boolean = false, spent: Int = 0, pools: => DefaultReadPools = new DefaultReadPools()): Unit =
      s"release everything before its statement, and keep no body: $name" in {
        val (id, secret) = newSigned("github")
        val target       = service(perMinute, pools)
        (1 to spent).foreach(_ => Await.result(watched(target, id, secret, Rows)._1, 20.seconds))
        blocked {
          val (outcome, collected) = watched(target, id, secret, json, ping)
          eventually(counter.get == 1, "no note was sent")
          holdsNothing(userA, collected)
          outcome.isCompleted shouldBe false
          gate.success(())
          Await.result(outcome, 20.seconds).left.toOption.map(_.status) shouldBe status
        }
      }

    def full: DefaultReadPools = {
      val body = new WeightedReadPool(2L * Mib)
      Await.result(body.acquire(body.capacity, 1.second).future, 2.seconds) shouldBe true
      new DefaultReadPools(body, new WeightedReadPool(64L * Mib), new PrincipalSlots())
    }

    exit("the per-source limit", limits, Some(429), perMinute = 1, spent = 1)
    exit("the setup check", setups, None, ping = true)
    exit("the wait for shared capacity", refusals, Some(503), pools = full)
    exit("a body that is not JSON", refusals, Some(400), json = "[")
    exit("content that is refused", refusals, Some(422), json = "1")

    "release everything before its statement, and keep no body: the byte cap" in {
      val (id, secret) = newSigned("github")
      val target       = service(30)
      capped(userA) {
        blocked {
          val (outcome, collected) = watched(target, id, secret, Rows)
          eventually(refusals.get == 1, "no note was sent")
          holdsNothing(userA, collected, pool.ownerCap)
          gate.success(())
          Await.result(outcome, 20.seconds).left.toOption.map(_.status) shouldBe Some(503)
        }
      }
    }
  }
}
