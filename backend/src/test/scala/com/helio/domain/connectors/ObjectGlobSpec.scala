package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.prop.TableDrivenPropertyChecks

import scala.collection.mutable
import scala.util.Random

/** HEL-583 task 7.1: the glob language. */
class ObjectGlobSpec extends AnyWordSpec with Matchers with TableDrivenPropertyChecks {

  private def matches(pattern: String, key: String): Boolean = ObjectGlob.compile(pattern).matches(key)

  /** The language written the obvious (memoised, not linear-bounded) way, over code points: the reference the bit-parallel matcher is compared with. */
  private def reference(pattern: String, key: String): Boolean = {
    val p    = pattern.codePoints().toArray
    val k    = key.codePoints().toArray
    val memo = mutable.Map.empty[(Int, Int), Boolean]
    def at(i: Int, j: Int): Boolean = memo.getOrElseUpdate((i, j), {
      if (i == p.length) j == k.length
      else if (p(i) == '*') {
        var end = i
        while (end < p.length && p(end) == '*') end += 1
        at(end, j) || (j < k.length && (end - i > 1 || k(j) != '/') && at(i, j + 1))
      } else j < k.length && (if (p(i) == '?') k(j) != '/' else p(i) == k(j)) && at(i + 1, j + 1)
    })
    at(0, 0)
  }

  "a glob" should {
    "keep '*' and '?' inside one path segment and let '**' cross" in {
      forAll(Table(
        ("pattern", "key", "matches"),
        ("exports/*.csv", "exports/a.csv", true),
        ("exports/*.csv", "exports/.csv", true),
        ("exports/*.csv", "exports/old/b.csv", false),
        ("exports/**.csv", "exports/old/b.csv", true),
        ("exports/**.csv", "exports/a.csv", true),
        ("exports/**/*.csv", "exports/a.csv", false),
        ("exports/**/*.csv", "exports/old/deep/a.csv", true),
        ("a?c", "abc", true),
        ("a?c", "a/c", false),
        ("a?c", "ac", false),
        ("*", "a/b", false),
        ("**", "a/b", true),
        ("a[1].csv", "a[1].csv", true),
        ("a[1].csv", "a1.csv", false),
        ("a.c", "abc", false),
        ("a\\*c", "a\\xyzc", true),
        ("data.csv", "data.csv.bak", false),
        ("data.csv", "my/data.csv", false)
      )) { (pattern, key, expected) => matches(pattern, key) shouldBe expected }
    }

    "count one code point as one character, a surrogate pair included" in {
      matches("a?b", "a\ud83d\ude00b") shouldBe true
      matches("a??b", "a\ud83d\ude00b") shouldBe false
      matches("*\ud83d\ude00.csv", "x\ud83d\ude00.csv") shouldBe true
      matches("é?.csv", "é€.csv") shouldBe true
    }

    "work past 64 states" in {
      val name = "n" * 150
      matches(s"$name*.csv", s"${name}tail.csv") shouldBe true
      matches(s"$name*.csv", s"${name.drop(1)}.csv") shouldBe false
      matches(s"*${"?" * 130}", "x" * 129) shouldBe false
      matches(s"*${"?" * 130}", "x" * 130) shouldBe true
    }

    "agree with the reference matcher on generated patterns and keys" in {
      val random   = new Random(583L)
      def pick(alphabet: Vector[String], max: Int) = Vector.fill(random.nextInt(max + 1))(alphabet(random.nextInt(alphabet.size))).mkString
      val patterns = Vector("a", "b", "/", "*", "**", "?", "\ud83d\ude00")
      val keys     = Vector("a", "b", "/", "\ud83d\ude00")
      var hits = 0
      (1 to 20000).foreach { _ =>
        val pattern = pick(patterns, 7)
        val key     = pick(keys, 9)
        val wanted  = reference(pattern, key)
        if (wanted) hits += 1
        withClue(s"pattern=$pattern key=$key: ")(matches(pattern, key) shouldBe wanted)
      }
      hits should be > 500
    }

    "give the text before the first wildcard as what to list" in {
      ObjectGlob.staticPrefix("exports/2026-*.csv") shouldBe "exports/2026-"
      ObjectGlob.staticPrefix("**/a.csv") shouldBe ""
      ObjectGlob.staticPrefix("plain/name.csv") shouldBe "plain/name.csv"
    }

    "match the most keys one read may list, with a hostile pattern, well inside the read's deadline" in {
      // 1,023 bytes of alternating stars and one letter against 1,024-byte keys of that letter: the shape a backtracking matcher cannot finish.
      val glob = ObjectGlob.compile("*a" * 511 + "b")
      val keys = Vector.fill(10000)("a" * 1024)
      val started = System.nanoTime()
      keys.count(glob.matches) shouldBe 0
      val millis = (System.nanoTime() - started) / 1000000L
      info(s"10,000 keys of 1,024 bytes against a 1,023-byte pattern: $millis ms")
      millis should be < 10000L
    }
  }
}
