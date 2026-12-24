package com.helio.api.routes.sources

import com.helio.testsupport.{CountingDataSource, TwoUserRlsApiFixture}
import org.apache.pekko.http.scaladsl.model.{HttpEntity, HttpMethods, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2239 D5: an ordinary sources page is an ordinary response and costs the same number of statements however many sources it holds. */
class SourceListStatementCountSpec extends TwoUserRlsApiFixture {

  private val statements = new AtomicInteger(0)

  override protected def wrapPool(role: Option[String], ds: DataSource): DataSource =
    if (role.isDefined) CountingDataSource.wrap(ds, statements) else ds

  private def seed(owner: String, count: Int): Unit = (1 to count).foreach { n =>
    val id = UUID.randomUUID().toString
    Await.result(privilegedDb.run(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
             VALUES ($id, ${s"n-$n"}, 'dataset', '{}'::jsonb, $owner::uuid, now(), now(),
                     (SELECT jsonb_agg(jsonb_build_object('name', 'c' || i, 'type', 'integer') ORDER BY i) FROM generate_series(1, 100) AS g(i)))"""
    ), 30.seconds)
  }

  private def listed(owner: String): Int = {
    statements.set(0)
    val response = Await.result(Route.toFunction(routes)(system)(req(HttpMethods.GET, "/api/data-sources?limit=200", owner)), 60.seconds)
    response.status shouldBe StatusCodes.OK
    response.entity shouldBe a[HttpEntity.Strict]
    statements.get
  }

  "an ordinary sources page" should {
    "use as many statements for 200 sources as for 2" in {
      seed(userA, 2)
      val two = listed(userA)
      seed(userA, 198)
      listed(userA) shouldBe two
      two should be > 0
    }
  }
}
