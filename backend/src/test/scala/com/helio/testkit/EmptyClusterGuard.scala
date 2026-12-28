package com.helio.testkit

import scala.util.matching.Regex

/** HEL-2301 guard: who may ask for an empty cluster, and who must. A default start hands out an already
 *  migrated database, where a staged migration (`.target(...)`) silently does nothing, so its test passes
 *  without testing anything; and a class that quietly asks for an empty cluster replays every migration.
 *  The reviewed files are in [[EmptyClusterList]].
 *
 *  Known gap: a class can still create a second database on its server and migrate that one in full. */
object EmptyClusterGuard {

  /** `alsoCopies` is the reason the file may ALSO call the default start. */
  final case class Entry(reason: String, alsoCopies: Option[String] = None)

  // Spelled by concatenation so this file does not itself match the patterns it enforces.
  private val Ver       = "Verified" + "Embedded" + "Postgres"
  private val emptyCall = new Regex(Ver + """\s*\.\s*startEmpty\b""")
  private val copyCall  = new Regex(Ver + """\s*\.\s*start\s*\(""") // `startWith` is empty unless given a source
  private val flyway    = new Regex("""\bFlyway\b""")
  // Flyway's `target(...)`, and the method passed on as in `version.foreach(config.target)`; a plain field
  // called `target` is neither.
  private val target    = new Regex("""\.\s*target\s*\(|\bforeach\s*\(\s*[A-Za-z][A-Za-z0-9_]*\s*\.\s*target\s*\)""")

  /** `sources` maps each test source's path (relative to the scan root) to its text. `startedBy` names, for a
   *  support file that stages a migration on a database it does not start, the listed files that start it. */
  def violations(
      sources: Map[String, String],
      listed: Map[String, Entry],
      startedBy: Map[String, Seq[String]]
  ): Vector[String] = {
    val code   = sources.map { case (path, text) => path -> EmbeddedPostgresGuardLexer.stripComments(text).getOrElse(text) }
    val empty  = code.collect { case (path, c) if emptyCall.findFirstIn(c).isDefined => path }.toSet
    val copies = code.collect { case (path, c) if copyCall.findFirstIn(c).isDefined => path }.toSet
    val staged = code.collect { case (path, c) if flyway.findFirstIn(c).isDefined && target.findFirstIn(c).isDefined => path }.toSet

    val unlisted = (empty -- listed.keySet).map(p => s"$p calls startEmpty and is not in EmptyClusterList")
    val stale    = (listed.keySet -- empty).map(p => s"$p is in EmptyClusterList but does not call startEmpty")
    val mixed = empty.intersect(copies).filter(p => listed.get(p).exists(_.alsoCopies.isEmpty))
      .map(p => s"$p calls both startEmpty and the default start: a staged migration could run on the copy")
    val staleMixed = listed.collect {
      case (p, Entry(_, Some(_))) if empty.contains(p) && !copies.contains(p) => s"$p no longer calls the default start; drop its alsoCopies reason"
    }
    val onCopy = (staged -- empty -- startedBy.keySet)
      .map(p => s"$p migrates to a chosen version without calling startEmpty: on a copy that migration does nothing")
    val staleStartedBy = startedBy.flatMap { case (support, starters) =>
      val notStaged = if (staged.contains(support)) Nil else Seq(s"$support is in startedBy but stages no migration")
      notStaged ++ starters.filterNot(empty.contains).map(s => s"$support: its starting file $s does not call startEmpty")
    }
    (unlisted.toVector ++ stale ++ mixed ++ staleMixed ++ onCopy ++ staleStartedBy).sorted
  }
}
