package com.helio.domain.connectors

import com.helio.domain.model.{SnowflakeSourceConfig, UserId}
import org.scalatest.Suite

import java.net.InetAddress
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.Success

/** HEL-542: a driver pointed at the loopback fake, with its own pools so a spec can see that everything it took is given back. */
trait SnowflakeDriverSupport extends SnowflakeStub { this: Suite =>

  protected class Pools {
    val body  = new WeightedReadPool(64L * 1024 * 1024)
    val slots = new PrincipalSlots(4)
    val rows  = new WeightedReadPool(352L * 1024 * 1024)
    val reads = new DefaultReadPools(body = body, slots = slots, acquireTimeout = 2.seconds)

    def held: (Long, Int, Long) = (body.inUse, slots.held(caller.id.value), rows.inUse)
  }

  protected class TestDriver(
      val pools: Pools = new Pools,
      flag: Option[Boolean] = Some(true),
      total: FiniteDuration = 30.seconds,
      interactive: FiniteDuration = 15.seconds,
      limits: SnowflakeLimits = SnowflakeLimits.Default,
      keyText: => String = SnowflakeTestKeys.privatePem,
      origin: => String = stubOrigin
  ) extends SnowflakeConnectorDriver(
        null,
        _ => Future.successful(flag),
        (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))),
        (_, _) => false,
        total,
        interactive,
        pools.rows,
        pools.reads,
        limits
      )(sfSystem) {
    @volatile var keyLoads: Int             = 0
    @volatile var meter: SnowflakeMeter     = _
    @volatile var kept: SnowflakeHeldRows   = _
    override protected def apiBase(a: SnowflakeAccount): String = origin
    override protected def loadKey(c: SnowflakeSourceConfig, o: UserId): Future[Either[String, SnowflakePrivateKey]] = {
      keyLoads += 1
      Future.successful(SnowflakePrivateKey.parse(keyText))
    }
    override private[connectors] def meterCreated(m: SnowflakeMeter): Unit = meter = m
    override private[connectors] def heldCreated(h: SnowflakeHeldRows): Unit = kept = h
  }

  /** Past any deadline a spec gives a driver, so a slow machine fails on an assertion, not here. */
  protected def await[A](f: Future[A]): A = Await.result(f, 150.seconds)

  protected def run(d: SnowflakeConnectorDriver, c: SnowflakeSourceConfig = cfg(), max: Int = 100): Either[String, FetchOutcome] =
    await(d.fetchInUnit(c, max, caller.id, null))

  /** Waits for a condition that a release or a fire-and-forget request reaches shortly after the answer. */
  protected def eventually(condition: => Boolean, within: FiniteDuration = 8.seconds): Boolean = {
    val deadline = within.fromNow
    while (!condition && deadline.hasTimeLeft()) Thread.sleep(20)
    condition
  }
}
