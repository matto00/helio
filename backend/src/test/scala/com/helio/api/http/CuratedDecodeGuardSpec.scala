package com.helio.api.http

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters._

/** HEL-1924 D3b: the fail-closed source guard. A request-body decode message must not interpolate input, so under
 *  `backend/src/main/scala`:
 *   - no plain `deserializationError(...)` / `DeserializationException(...)` call interpolates (`$`), except the listed
 *     non-request sites (stored data, write-only responses);
 *   - every `curatedDecodeError(...)` argument is a plain literal or an `s"..."` whose only interpolations are
 *     `${jsonKindName(...)}`, a count (`${xs.size}`) or a listed constant; any other form fails unless the call is on [[CuratedAllowlist]];
 *   - `CuratedDecodeMarker` is referenced only by the file that defines `curatedDecodeError`, so a curated exception
 *     cannot be built around the guard. */
class CuratedDecodeGuardSpec extends AnyWordSpec with Matchers {

  private def mainRoot: Path = {
    val candidates = Seq(Paths.get("src/main/scala/com/helio"), Paths.get("backend/src/main/scala/com/helio"))
    candidates.find(Files.isDirectory(_)).getOrElse(fail("cannot locate backend/src/main/scala/com/helio"))
  }

  private final case class Call(file: String, line: Int, name: String, arg: String)

  private def sources: Seq[(String, String)] =
    Files.walk(mainRoot).iterator().asScala.filter(_.toString.endsWith(".scala")).map(p => mainRoot.relativize(p).toString -> Files.readString(p)).toSeq

  /** Finds every `name(`, skipping text inside comments, and returns its balanced argument text (string literals respected). */
  private def calls(file: String, text: String, name: String): Seq[Call] = {
    val out = Seq.newBuilder[Call]
    var i   = 0
    while (i < text.length) {
      val idx = text.indexOf(name + "(", i)
      if (idx < 0) i = text.length
      else {
        val lineStart = text.lastIndexOf('\n', idx) + 1
        val prefix    = text.substring(lineStart, idx)
        val boundary  = idx == 0 || !(text.charAt(idx - 1).isLetterOrDigit || text.charAt(idx - 1) == '_')
        val trimmed   = prefix.trim
        val inComment = trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*") || prefix.contains("//")
        val isDef     = prefix.trim.endsWith("def")
        var j         = idx + name.length + 1
        var depth     = 1
        var inStr     = false
        val sb        = new StringBuilder
        while (j < text.length && depth > 0) {
          val c = text.charAt(j)
          if (inStr) {
            sb.append(c)
            if (c == '\\' && j + 1 < text.length) { j += 1; sb.append(text.charAt(j)) }
            else if (c == '"') inStr = false
          } else if (c == '"') { inStr = true; sb.append(c) }
          else if (c == '(') { depth += 1; sb.append(c) }
          else if (c == ')') { depth -= 1; if (depth > 0) sb.append(c) }
          else sb.append(c)
          j += 1
        }
        if (boundary && !inComment && !isDef) out += Call(file, text.substring(0, idx).count(_ == '\n') + 1, name, sb.toString.trim)
        i = idx + name.length + 1
      }
    }
    out.result()
  }

  private def allCalls(name: String): Seq[Call] = sources.flatMap { case (f, t) => calls(f, t, name) }

  /** Non-request-path interpolating sites, each with its reason (a snippet of the argument identifies the site). */
  private val PlainInterpolationAllowlist: Seq[(String, String, String)] = Seq(
    ("infrastructure/persistence/patchsets/PatchSetApplicationRepository.scala", "expected an ISO-8601 instant", "reads a stored column, never a request body"),
    ("infrastructure/persistence/assistant/AssistantConversationRepository.scala", "Unknown ClaudeContentBlock blockType", "reads a stored row, never a request body"),
    ("api/protocols/workspace/WorkspaceResourceSearchProtocol.scala", "WorkspaceResourceDetail resourceType", "a response-side type, never read from a request")
  )

  /** Interpolations a curated message may carry: a declared constant, never request text. */
  private val AllowedInterpolations: Set[String] = Set("PatchSetTargetKinds.AllList")

  /** `curatedDecodeError` calls whose argument is not a literal / generic-allowed-interpolation string, each with its
   *  reason. For an `s"..."` argument the entry also names the ONLY extra interpolation expressions it may carry, so an
   *  added `$other` on an allowlisted line still fails. An argument that is not an `s"..."` must equal the snippet or
   *  (long snippet) contain it. */
  private val CuratedAllowlist: Seq[(String, String, Set[String], String)] = Seq(
    ("domain/panels/DividerPanel.scala", "err", Set.empty, "RequestValidation's message, which carries no input after D4a"),
    ("domain/panels/ImagePanel.scala", "err", Set.empty, "RequestValidation's message, which carries no input after D4a"),
    ("domain/model/ChartAppearance.scala", "err", Set.empty, "RequestValidation's message, which carries no input after D4a"),
    ("domain/model/ChartAppearance.scala", "axisLabels.$axis", Set("axis"), "`axis` is the literal \"x\" or \"y\" the reader iterates, never request text"),
    ("api/protocols/panels/PanelProtocol.scala", "_", Set.empty, "PanelType.fromString's message, which carries no input after D3a"),
    ("domain/panels/PanelConfigCodec.scala", "OnlyOnOutputPanel", Set.empty, "a constant message"),
    ("domain/panels/PanelConfigCodec.scala", "_", Set.empty, "OutputControlSpec.validateList's message, which carries no input after D3a"),
    ("api/protocols/proposals/DashboardProposalProtocol.scala", "control '$key'", Set("key"), "`key` is a declared attribute name passed as a literal by the reader"),
    ("api/protocols/patchsets/PatchSetProtocol.scala", "recognizedOps", Set("""recognizedOps.mkString(", ")"""), "recognizedOps is a declared constant set"),
    ("api/protocols/patchsets/PatchSetProtocol.scala", "when op is '$op'", Set("op"), "runs after the op is validated against the declared set")
  )

  private def allowed(list: Seq[(String, String, Set[String], String)], c: Call): Boolean =
    list.exists { case (f, snippet, extra, _) =>
      c.file == f && (c.arg == snippet || (snippet.length > 4 && c.arg.contains(snippet))) &&
        Interp.findAllMatchIn(c.arg).forall { m =>
          val expr = Option(m.group(1)).getOrElse(m.group(2)).trim
          genericInterpolationOk(expr) || extra.contains(expr)
        }
    }

  private val Interp = """\$\{([^}]*)\}|\$([A-Za-z_][A-Za-z0-9_]*)""".r

  private def genericInterpolationOk(expr: String): Boolean =
    AllowedInterpolations.contains(expr) || expr.matches("""jsonKindName\(.*\)""") || expr.matches("""[a-z][A-Za-z]*\.size""")

  private def curatedArgOk(arg: String): Boolean = {
    val literal = """"(?:[^"\\]|\\.)*"""".r
    val s       = """s"(?:[^"\\]|\\.)*"""".r
    if (literal.pattern.matcher(arg).matches()) true
    else if (s.pattern.matcher(arg).matches()) {
      Interp.findAllMatchIn(arg).forall { m =>
        val expr = Option(m.group(1)).getOrElse(m.group(2)).trim
        genericInterpolationOk(expr)
      }
    } else false
  }

  "the request-path decode call sites" should {

    "see the call sites the guard is meant to cover (not vacuous)" in {
      (allCalls("deserializationError") ++ allCalls("curatedDecodeError")).size should be > 60
      allCalls("curatedDecodeError").size should be > 40
    }

    "interpolate nothing in a plain deserializationError / DeserializationException call" in {
      val offenders = (allCalls("deserializationError") ++ allCalls("DeserializationException"))
        .filter(_.arg.contains("$"))
        .filterNot(c => PlainInterpolationAllowlist.exists { case (f, s, _) => c.file == f && c.arg.contains(s) })
      withClue("interpolating plain decode errors (use curatedDecodeError with a jsonKindName, or drop the value):\n" +
        offenders.map(c => s"  ${c.file}:${c.line}  ${c.arg.take(110)}").mkString("\n") + "\n") {
        offenders shouldBe empty
      }
    }

    "pass only literals, jsonKindName and declared constants to curatedDecodeError" in {
      val offenders = allCalls("curatedDecodeError").filterNot(c => curatedArgOk(c.arg) || allowed(CuratedAllowlist, c))
      withClue("curatedDecodeError arguments outside the allowed forms:\n" +
        offenders.map(c => s"  ${c.file}:${c.line}  ${c.arg.take(110)}").mkString("\n") + "\n") {
        offenders shouldBe empty
      }
    }

    "reference CuratedDecodeMarker only in the file that defines curatedDecodeError" in {
      val definers = sources.collect { case (f, t) if t.contains("def curatedDecodeError") => f }
      definers should have size 1
      val users = sources.collect { case (f, t) if t.contains("CuratedDecodeMarker") => f }
      users.filterNot(definers.contains) shouldBe empty
    }
  }
}
