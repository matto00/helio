package com.helio.domain.connectors

import com.helio.domain.engine.{SourceReadLimitException, SourceReadLimits}
import com.helio.domain.model.{DataSourceId, SqlSource, SqlSourceConfig, UserId}
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.SqlTestTls
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.lang.reflect.{InvocationHandler, InvocationTargetException, Method, Proxy}
import java.net.InetAddress
import java.sql.Connection
import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}
import scala.util.{Failure, Success, Try}

/** HEL-2346: a run over several SQL sources, as the engine claims for it: one group claim, the largest source first, every figure of
 *  production divided by 32. The pool's highest use is taken with the run as it is, and with the same reads on connections that carry
 *  no checked stream, so that nothing beside the kept rows is charged. */
class PgAnswerRunSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private val MiB    = 1024L * 1024L
  private val caps   = SqlReadCaps.default.copy(fetchRows = 16, fetchBufferBytes = MiB, budgetBytes = 6 * MiB)
  private val PoolOf = 11 * MiB

  private var pg: EmbeddedPostgres = _
  override def beforeAll(): Unit = pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
  override def afterAll(): Unit  = pg.close()

  private val resolveLocal: String => Try[Array[InetAddress]] = _ => Success(Array(InetAddress.getByName("127.0.0.1")))
  private val admitAll: (String, InetAddress) => Boolean       = (_, _) => false

  private final case class Root(name: String, query: String, rows: Int) {
    def claim: Long = SourceReadLimits.sqlClaimBytes(rows + 1, caps.fetchBufferBytes, caps.budgetBytes)
    def source: SqlSource = SqlSource(DataSourceId(s"s-$name"), name, UserId("u-run"), Instant.now(), Instant.now(),
      SqlTestTls.insecure(SqlSourceConfig("postgresql", "localhost", pg.getPort, "postgres", "postgres", "postgres", query)))
  }

  private def numbers(name: String, columns: Int, rows: Int) =
    Root(name, s"SELECT ${(1 to columns).map(i => s"g * $i AS c$i").mkString(", ")} FROM generate_series(1, $rows) g", rows)

  private def texts(name: String, length: Int, rows: Int) =
    Root(name, s"SELECT repeat('x', $length) AS t FROM generate_series(1, $rows)", rows)

  private final class Peak(pool: WeightedReadPool) extends RowsHold(pool, ClaimBudget.request(), true) {
    var highest = 0L
    private def seen[T](value: T): T = { highest = math.max(highest, heldBytes); value }
    override private[connectors] def grow(need: Long, fromFree: Long): Boolean = seen(super.grow(need, fromFree))
    override private[connectors] def borrow(bytes: Long): Option[Long]        = seen(super.borrow(bytes))
    def claimed(bytes: Long): Boolean = seen(Await.result(claim(bytes), 10.seconds))
  }

  /** The connection behind a proxy, which Helio does not know as one it opened: nothing is charged for what its driver holds. */
  private def unknown(conn: Connection): Connection = {
    val handler: InvocationHandler = (proxy: AnyRef, method: Method, args: Array[AnyRef]) =>
      method.getName match {
        // Its own identity: forwarding these would find the connection behind it.
        case "equals"   => Boolean.box(proxy eq args(0))
        case "hashCode" => Int.box(System.identityHashCode(proxy))
        case _ =>
          try method.invoke(conn, Option(args).getOrElse(Array.empty[AnyRef]): _*)
          catch { case e: InvocationTargetException => throw e.getCause }
      }
    Proxy.newProxyInstance(getClass.getClassLoader, Array(classOf[Connection]), handler).asInstanceOf[Connection]
  }

  /** The rows of each source, or why it was refused, and the pool's highest use. */
  private def run(roots: Seq[Root], counted: Boolean): (Seq[Either[String, Int]], Long) = {
    val pool     = new WeightedReadPool(PoolOf)
    val unit     = new Peak(pool)
    val registry = new SqlPoolRegistry(opener = (c, r, b) => {
      val conn = SqlConnectorDriver.connect(c, r, b, caps = caps)
      if (counted) conn else unknown(conn)
    })
    try {
      unit.claimed(math.min(roots.map(_.claim).sum, PoolOf)) shouldBe true
      val results = roots.sortBy(-_.claim).map { root =>
        val read = SqlConnectorDriver.fetchPooled(root.source, root.rows, resolveLocal, admitAll, registry, caps, unit)
        Try(Await.result(read, 60.seconds)) match {
          case Success(outcome)                     => outcome.map(_.rows.size)
          case Failure(e: SourceReadLimitException) => Left(if (e.busy) "busy" else e.getMessage)
          case Failure(other)                       => throw other
        }
      }
      (results, unit.highest)
    } finally {
      unit.close()
      pool.inUse shouldBe 0L
    }
  }

  "A run over several SQL sources" should {
    "use no more of the pool than before for number tables and ASCII text" in {
      val ordinary = Seq(
        "number tables"                 -> Seq(numbers("a", 40, 100), numbers("b", 40, 100), numbers("c", 40, 100)),
        "wide number tables"            -> Seq(numbers("a", 200, 60), numbers("b", 200, 60), numbers("c", 200, 60)),
        "number tables and ASCII text"  -> Seq(numbers("a", 40, 100), texts("t", 2000, 200), numbers("c", 40, 100)),
        "ASCII text"                    -> Seq(texts("t", 2000, 300), texts("u", 100, 400))
      )
      ordinary.foreach { case (name, roots) =>
        val (without, before) = run(roots, counted = false)
        val (now, after)      = run(roots, counted = true)
        info(f"$name: highest use without $before%,d, with $after%,d")
        now shouldBe without
        now shouldBe roots.sortBy(-_.claim).map(r => Right(r.rows))
        after shouldBe before
      }
    }

  }
}
