package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{BigQuerySourceConfig, UserId}
import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.scalatest.Suite
import spray.json._

import java.net.InetAddress
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.Success

/** HEL-2211: what the BigQuery read-limit specs share: a driver on injected pools, paged scripts for both modes, and the pool readings. */
trait BigQueryReadSupport extends BigQueryStub { this: Suite =>

  /** The pools one test injects: request body and parse pools, the owner slots, and the rows pool. */
  final class Pools(
      val body: WeightedReadPool = new WeightedReadPool(SourceReadLimits.DefaultReadBodyPoolBytes),
      val parse: WeightedReadPool = new WeightedReadPool(SourceReadLimits.DefaultReadPoolBytes),
      val slots: PrincipalSlots = new PrincipalSlots(),
      val rows: WeightedReadPool = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, SourceReadLimits.SourceRowsFairnessMillis),
      acquireTimeout: FiniteDuration = 30.seconds,
      budgetBytes: Long = SourceReadLimits.DefaultReadBudgetBytes
  ) {
    val reads: DefaultReadPools = new DefaultReadPools(body, parse, slots, acquireTimeout, budgetBytes)

    /** Everything a finished read must have given back. */
    def inUse: (Long, Long, Long, Int, Long) = (body.inUse, parse.inUse, rows.inUse, slots.principalsTracked, slots.held(caller.id.value).toLong)
    def idle: Boolean = inUse == ((0L, 0L, 0L, 0, 0L))
  }

  protected class PooledDriver(
      pools: Pools = new Pools(),
      budget: Long = SourceReadLimits.BigQueryReadBudgetBytes,
      total: FiniteDuration = 30.seconds,
      onHeld: BigQueryHeldRows => Unit = _ => ()
  ) extends BigQueryConnectorDriver(null, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, total, pools.reads, pools.rows, budget, flagOn)(bqSystem) {
    override private[connectors] def heldCreated(held: BigQueryHeldRows): Unit = onHeld(held)
    override protected def apiBase: String = apiBaseUrl
    override protected def loadKey(config: BigQuerySourceConfig, ownerId: UserId): Future[Either[String, ServiceAccountKey]] =
      Future.successful(ServiceAccountKey.parse(validKeyJson))
    override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
  }

  protected val textSchema: String = schemaOf(field("a", "STRING"), field("n", "INT64"))
  protected val tableConfig: BigQuerySourceConfig = cfg(query = None, dataset = Some("ds"), table = Some("t"))

  protected def textRow(i: Int, chars: Int = 5): String = rowOf(Some(s"v$i" + ("x" * chars)), Some(i.toString))

  /** The rows of page `n` (1-based), `perPage` of them, numbered across pages. */
  protected def pageRows(n: Int, perPage: Int, chars: Int = 5): String = rowsOf(((n - 1) * perPage + 1 to n * perPage).map(textRow(_, chars)): _*)

  protected def tokenOf(s: Seen): Option[String] = s.query.split("&").collectFirst { case p if p.startsWith("pageToken=") => p.stripPrefix("pageToken=") }
  protected def pageNumber(s: Seen): Int = tokenOf(s).fold(1)(_.stripPrefix("p").toInt + 1)
  protected def isQueryPage(s: Seen): Boolean = (s.method == "POST" && !s.isDryRun) || (s.method == "GET" && s.path.contains("/queries/"))
  protected def isTablePage(s: Seen): Boolean = s.path.endsWith("/data")
  protected def pageRequests: Int = seenList.count(s => isQueryPage(s) || isTablePage(s))

  /** A query-mode script: `page(n)` is the JSON of page `n` (without the token, added here while `n < pages`); `onPage` sees each page request first. */
  protected def queryScript(pages: Int, onPage: Seen => Unit = _ => ())(page: Int => (String, String)): Seen => HttpResponse = s =>
    if (s.method == "POST" && s.isDryRun) dryRun(Some("SELECT"), 10)
    else {
      onPage(s)
      val n             = pageNumber(s)
      val (schema, rows) = page(n)
      val token         = if (n < pages) s""","pageToken":"p$n"""" else ""
      jsonOk(s"""{"jobComplete":true,"jobReference":{"projectId":"my-project","jobId":"j1","location":"EU"},"schema":$schema,"rows":$rows,"totalRows":"1000"$token}""")
    }

  protected def tableScript(pages: Int, onPage: Seen => Unit = _ => ())(page: Int => String): Seen => HttpResponse = s =>
    if (isTablePage(s)) {
      onPage(s)
      val n     = pageNumber(s)
      val token = if (n < pages) s""","pageToken":"p$n"""" else ""
      jsonOk(s"""{"rows":${page(n)},"totalRows":"1000"$token}""")
    } else jsonOk(s"""{"type":"TABLE","schema":$textSchema}""")

  protected def reset(f: Seen => HttpResponse): Unit = { seen.clear(); script = f }

  protected def fetch(d: BigQueryConnectorDriver, config: BigQuerySourceConfig, maxRows: Int = 100, hold: RowsHold = null): Either[String, FetchOutcome] =
    Await.result(d.fetchInUnit(config, maxRows, caller.id, hold), 60.seconds)

  /** Waits (up to 10 s) for the pools to be back at zero: a request still in flight at a deadline gives its reservations back when it ends. */
  protected def awaitIdle(pools: Pools): Unit = {
    val until = System.nanoTime() + 10000000000L
    while (!pools.idle && System.nanoTime() < until) Thread.sleep(50)
  }
}
