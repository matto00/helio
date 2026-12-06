package com.helio.services.auth

import com.helio.api.protocols.auth.{LoginRequest, RegisterRequest}
import com.helio.domain.util.SystemClock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{LoginAttemptRepository, OAuthStateRepository, UserRepository}
import com.helio.services.ServiceError
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-499 D4 (4.6) MEASUREMENT harness, not a CI test: runs only when `HELIO_LOGIN_TIMING=1` (otherwise every test is
 *  cancelled). Drives the real [[AuthService]] with the production-default throttle and takes interleaved samples of five
 *  cases, asserting the status of EVERY sample (401 for cases 1-3, 429 for 4-5), then compares medians. */
class LoginTimingMeasurementSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val enabled = sys.env.get("HELIO_LOGIN_TIMING").contains("1")
  private val Samples = 40
  private val Warmup  = 6

  private var pg: EmbeddedPostgres     = _
  private var db: JdbcBackend.Database = _
  private var service: AuthService     = _
  private var attempts: LoginAttemptRepository = _

  override def beforeAll(): Unit = if (enabled) {
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    val ctx = new DbContext(db, db)
    attempts = new LoginAttemptRepository(ctx)
    service = new AuthService(
      new UserRepository(db), UserTierConfig(Set.empty, UserTierConfig.DefaultBetaDailyMessageLimit),
      stateStore = new OAuthStateRepository(ctx),
      loginThrottle = Some(new LoginThrottle(attempts, LoginThrottleConfig.Defaults, SystemClock))
    )
  }
  override def afterAll(): Unit = if (enabled) { db.close(); pg.close() }

  private def await[T](f: Future[T]): T = Await.result(f, 30.seconds)
  private def uniq(p: String) = s"$p-${UUID.randomUUID().toString.take(8)}@timing.test"
  private def lock(email: String): Unit = {
    val key = LoginThrottle.emailKey(email)
    (1 to 5).foreach(_ => await(attempts.admit(key, SystemClock.now(), LoginThrottleConfig.Defaults)))
  }

  private def median(xs: Seq[Double]): Double = xs.sorted.apply(xs.size / 2)
  private def p90(xs: Seq[Double]): Double    = xs.sorted.apply((xs.size * 9) / 10)

  "login failure timing" should {
    "be indistinguishable across unknown / wrong password / Google-only, and across locked existing / locked unknown" in {
      assume(enabled, "set HELIO_LOGIN_TIMING=1 to run the measurement")
      val n = Samples + Warmup
      val existing = (1 to n).map { _ => val e = uniq("pw"); await(service.register(RegisterRequest(e, "password123", None))); e }
      val googleOnly = (1 to n).map { _ =>
        val e = uniq("g"); await(db.run(sqlu"INSERT INTO users (id, email, google_id) VALUES (gen_random_uuid(), $e, ${uniq("sub")})")); e
      }
      val unknown       = (1 to n).map(_ => uniq("none"))
      val lockedExisting = (1 to n).map { _ => val e = uniq("lx"); await(service.register(RegisterRequest(e, "password123", None))); lock(e); e }
      val lockedUnknown = (1 to n).map { _ => val e = uniq("lu"); lock(e); e }

      val names = Vector("1 unknown email (401)", "2 wrong password (401)", "3 Google-only (401)", "4 locked existing (429)", "5 locked unknown (429)")
      val times  = Array.fill(5)(Vector.empty[Double])
      val status = Array.fill(5)(Map.empty[Int, Int])
      def run(i: Int, k: Int): Unit = {
        val (email, pw) = i match {
          case 0 => (unknown(k), "password123")
          case 1 => (existing(k), "wrong-password")
          case 2 => (googleOnly(k), "password123")
          case 3 => (lockedExisting(k), "password123")
          case _ => (lockedUnknown(k), "password123")
        }
        val t0  = System.nanoTime()
        val res = await(service.login(LoginRequest(email, pw)))
        val ms  = (System.nanoTime() - t0) / 1e6
        val code = res match {
          case Left(_: ServiceError.Unauthorized)       => 401
          case Left(_: ServiceError.TooManyRequests)    => 429
          case other                                    => fail(s"case ${names(i)} sample $k: unexpected $other")
        }
        if (k >= Warmup) { times(i) = times(i) :+ ms; status(i) = status(i).updated(code, status(i).getOrElse(code, 0) + 1) }
      }
      (0 until n).foreach(k => (0 until 5).foreach(i => run(i, k)))

      val expected = Vector(401, 401, 401, 429, 429)
      println("TIMING-REPORT case | samples | statuses | median ms | p90 ms")
      names.indices.foreach { i =>
        println(f"TIMING-REPORT ${names(i)} | ${times(i).size} | ${status(i)} | ${median(times(i))}%.2f | ${p90(times(i))}%.2f")
        status(i) shouldBe Map(expected(i) -> Samples)
      }
      def within(a: Double, b: Double, relTol: Double, absMs: Double) = math.abs(a - b) <= math.max(relTol * math.max(a, b), absMs)
      val m = times.map(median)
      withClue(s"401 medians ${m.take(3).toList}: ")(
        (within(m(0), m(1), 0.05, 0.0) && within(m(1), m(2), 0.05, 0.0) && within(m(0), m(2), 0.05, 0.0)) shouldBe true)
      withClue(s"429 medians ${m.drop(3).toList}: ")(within(m(3), m(4), 0.05, 1.0) shouldBe true)
    }
  }
}
