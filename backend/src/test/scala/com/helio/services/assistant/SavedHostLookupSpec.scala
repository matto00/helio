package com.helio.services.assistant

import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, ConnectorRepositorySupport, DataSourceHostProjection}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID

/** HEL-1862 design D4: the caller's saved hosts, owner-scoped and unpaged, read from the database. */
class SavedHostLookupSpec extends AnyWordSpec with Matchers with ConnectorRepositorySupport {

  private def lookup(c: DbContext = ctx): SavedHostLookup =
    new RepositorySavedHostLookup(new ConnectorRepository(c, credentialRepo), new DataSourceHostProjection(c))

  private def insertSource(owner: UserId, kind: String, config: String): String = {
    val id = UUID.randomUUID().toString
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($id::uuid, 'src', $kind, $config::jsonb, ${owner.value}::uuid, now(), now())"""
    ))
    id
  }

  private def sqlConfig(host: String, port: Int = 5432): String =
    s"""{"dialect":"postgresql","host":"$host","port":$port,"database":"app","user":"ro","password":"pw-never-logged","query":"SELECT 1"}"""

  "SavedHostLookup.load" should {

    "return the host of the LAST sql source when the caller owns more than one Page.MaxLimit page of them" in {
      val owner = freshUser()
      val many  = Page.MaxLimit + 20
      await(ctx.withSystemContext(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               SELECT gen_random_uuid(), 'bulk-' || g, 'sql',
                      jsonb_build_object('dialect','postgresql','host','bulk' || g || '.example.com','port',5432,
                                         'database','app','user','ro','password','x','query','SELECT 1'),
                      ${owner.value}::uuid, now(), now()
               FROM generate_series(1, $many) g"""
      ))

      val saved = await(lookup().load(AuthenticatedUser(owner)))

      saved.keys should contain(HostKey("bulk1.example.com", 5432))
      saved.keys should contain(HostKey(s"bulk$many.example.com", 5432))
      saved.keys.size shouldBe many
    }

    "return the owned connector ids and their base URL hosts" in {
      val owner = freshUser()
      val created = (1 to 3).map { i =>
        await(repo.create(owner, s"c$i", DataSourceKind.RestApi, s"https://API$i.Example.com/v1", "{}", "secret", s"cred$i"))
      }

      val saved = await(lookup().load(AuthenticatedUser(owner)))

      saved.ownedConnectorIds shouldBe created.map(c => UUID.fromString(c.id.value)).toSet
      saved.keys should contain allOf (HostKey("api1.example.com", 443), HostKey("api2.example.com", 443), HostKey("api3.example.com", 443))
    }

    "key a legacy rest_api source by its stored url and an http connector base on port 80" in {
      val owner = freshUser()
      insertSource(owner, "rest_api", """{"url":"https://legacy.example.com:8443/x","method":"GET"}""")
      await(repo.create(owner, "plain", DataSourceKind.RestApi, "http://plain.example.com/api", "{}", "secret", "cred"))

      val saved = await(lookup().load(AuthenticatedUser(owner)))

      saved.keys should contain(HostKey("legacy.example.com", 8443))
      saved.keys should contain(HostKey("plain.example.com", 80))
    }

    "not include another user's source or connector" in {
      val me    = freshUser()
      val other = freshUser()
      insertSource(other, "sql", sqlConfig("theirs.example.com"))
      val theirs = await(repo.create(other, "theirs", DataSourceKind.RestApi, "https://theirs-api.example.com", "{}", "secret", "cred"))
      insertSource(me, "sql", sqlConfig("mine.example.com"))

      val saved = await(lookup().load(AuthenticatedUser(me)))

      saved.keys should contain(HostKey("mine.example.com", 5432))
      saved.keys.map(_.host) should not contain "theirs.example.com"
      saved.keys.map(_.host) should not contain "theirs-api.example.com"
      saved.ownedConnectorIds should not contain UUID.fromString(theirs.id.value)
    }

    "not include another user's rows even where row level security does not filter (explicit owner predicate)" in {
      val me    = freshUser()
      val other = freshUser()
      insertSource(other, "sql", sqlConfig("rls-bypassed-theirs.example.com"))
      insertSource(me, "sql", sqlConfig("rls-bypassed-mine.example.com"))

      // BYPASSRLS on both pools: only the query's own owner_id predicate can keep the other user's row out.
      val bypass = new DbContext(privilegedDb, privilegedDb)
      val saved  = await(lookup(bypass).load(AuthenticatedUser(me)))

      saved.keys.map(_.host) should contain("rls-bypassed-mine.example.com")
      saved.keys.map(_.host) should not contain "rls-bypassed-theirs.example.com"
    }

    "contribute nothing for an undecodable config or a host that fails the SQL rule" in {
      val owner = freshUser()
      insertSource(owner, "sql", """{"not":"a sql config"}""")
      insertSource(owner, "sql", sqlConfig("db.example.com:5432,attacker.net"))
      insertSource(owner, "rest_api", "[]")
      insertSource(owner, "sql", sqlConfig("good.example.com"))

      val saved = await(lookup().load(AuthenticatedUser(owner)))

      saved.keys shouldBe Set(HostKey("good.example.com", 5432))
    }
  }
}
