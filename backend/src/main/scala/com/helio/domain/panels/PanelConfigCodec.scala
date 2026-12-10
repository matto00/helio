package com.helio.domain.panels

import com.helio.domain.json.CuratedDecode.{curatedDecodeError}
import com.helio.api.http.BodyDecodeErrors
import com.helio.domain.model.Panel
import org.slf4j.LoggerFactory
import spray.json._
import spray.json.DefaultJsonProtocol._

/** Dispatcher between the wire-side `(type, config: JsValue)` shape and the
 *  per-subtype typed [[Panel]] / `*Config` / `*Config.Patch` ADTs:
 *  `encodeConfig` (responses), `decodeCreateConfig` (create paths, e.g.
 *  panel create and dashboard snapshot import) and `applyConfigPatch`
 *  (config-patch paths).
 *
 *  Each of these matches on every panel kind by hand, and this file is not
 *  the only place that does: `PanelServiceHelpers` and
 *  `DashboardSnapshotRepository` match on every one of this object's
 *  `*Create` results, and `PanelRowMapper` maps `panels.kind` to a subtype
 *  itself. See
 *  `PanelKind.All` (Panel.scala) for the wider drift surface and a re-derive
 *  command. */
object PanelConfigCodec {

  private val log = LoggerFactory.getLogger(getClass)


  /** Encode a `Panel`'s typed config as the wire `config` field. The
   *  per-subtype `RootJsonFormat[*Config]` produced by `jsonFormatN` is the
   *  canonical writer; this method just narrows on the subtype. */
  def encodeConfig(panel: Panel): JsValue = panel match {
    case t:  TextPanel      => t.config.toJson
    case m:  MarkdownPanel  => m.config.toJson
    case i:  ImagePanel      => i.config.toJson
    case d:  DividerPanel    => d.config.toJson
    case op: OutputPanel     => op.config.toJson
    case f:  FormPanel       => f.config.toJson
    case g:  GroupPanel      => g.config.toJson
    case other              => curatedDecodeError("Unknown panel kind for encode")
  }


  /** Sealed marker for a per-subtype `*Config` carried through the service
   *  layer at create time. Each variant wraps the typed config from one
   *  subtype's companion. */
  sealed trait CreateConfig
  final case class TextCreate(config: TextPanelConfig)         extends CreateConfig
  final case class MarkdownCreate(config: MarkdownPanelConfig) extends CreateConfig
  final case class ImageCreate(config: ImagePanelConfig)       extends CreateConfig
  final case class DividerCreate(config: DividerPanelConfig)   extends CreateConfig
  final case class OutputCreate(config: OutputPanelConfig)         extends CreateConfig
  final case class FormCreate(config: FormPanelConfig)             extends CreateConfig
  final case class GroupCreate(config: GroupPanelConfig)           extends CreateConfig

  /** Decode a create-side typed config from `(kind, config?)`. `decode(None)`
   *  yields the subtype's `Empty` config (codec read-path tolerance rule). */
  def decodeCreateConfig(kind: String, json: Option[JsValue]): Either[String, CreateConfig] = {
    val payload = json.getOrElse(JsObject.empty)
    if (kind != OutputPanel.Kind && hasControlsKey(payload)) Left(OutputControlSpec.OnlyOnOutputPanel)
    else kind match {
      case TextPanel.Kind     => safe(TextCreate(TextPanelConfig.decodeCreate(payload)))
      case MarkdownPanel.Kind => safe(MarkdownCreate(MarkdownPanelConfig.decodeCreate(payload)))
      case ImagePanel.Kind    => safe(ImageCreate(ImagePanelConfig.decodeCreate(payload)))
      case DividerPanel.Kind  => safe(DividerCreate(DividerPanelConfig.decodeCreate(payload)))
      case OutputPanel.Kind     => safe(OutputCreate(OutputPanelConfig.decodeCreate(payload)))
      case FormPanel.Kind      => safe(FormCreate(FormPanelConfig.decodeCreate(payload)))
      case GroupPanel.Kind     => safe(GroupCreate(GroupPanelConfig.decodeCreate(payload)))
      case unknown            =>
        Left(s"Unknown panel type: '$unknown'. Valid values: ${Panel.Registry.keySet.toSeq.sorted.mkString(", ")}")
    }
  }


  /** Apply a wire-shape `(config: JsValue)` patch to the stored panel,
   *  preserving absent-vs-null semantics per the subtype's `Patch.decode`.
   *  Returns the resulting typed `Panel`. */
  def applyConfigPatch(existing: Panel, json: JsValue): Either[String, Panel] =
    safe(applyConfigPatchUnsafe(existing, json))

  /** HEL-1203: `controls` belongs to an output panel only. Rejecting any PRESENCE of the key
   *  (including `[]`/`null`) elsewhere keeps a caller's controls from being silently dropped. */
  private def hasControlsKey(json: JsValue): Boolean = json match {
    case JsObject(fields) => fields.contains("controls")
    case _                => false
  }

  private def applyConfigPatchUnsafe(existing: Panel, json: JsValue): Panel = {
    if (!existing.isInstanceOf[OutputPanel] && hasControlsKey(json))
      curatedDecodeError(OutputControlSpec.OnlyOnOutputPanel)
    existing match {
      case t:  TextPanel     => t.applyPatch(TextPanelConfig.Patch.decode(json))
      case m:  MarkdownPanel => m.applyPatch(MarkdownPanelConfig.Patch.decode(json))
      case i:  ImagePanel      => i.applyPatch(ImagePanelConfig.Patch.decode(json))
      case d:  DividerPanel    => d.applyPatch(DividerPanelConfig.Patch.decode(json))
      case op: OutputPanel     => applyOutputPatch(op, json)
      case f:  FormPanel       => f.applyPatch(FormPanelConfig.Patch.decode(json))
      case g:  GroupPanel      => g.applyPatch(GroupPanelConfig.Patch.decode(json))
      case other               => curatedDecodeError("Unknown panel kind for patch")
    }
  }

  /** Only the patch-SUPPLIED controls are checked: a legacy persisted duplicate must not lock an
   *  unrelated edit that omits `controls` (HEL-1189 D4). */
  private def applyOutputPatch(op: OutputPanel, json: JsValue): Panel = {
    val patch = OutputPanelConfig.Patch.decode(json)
    patch.controls.foreach(cs => OutputControlSpec.validateList(cs).left.foreach(curatedDecodeError(_)))
    op.applyPatch(patch)
  }


  private def safe[A](thunk: => A): Either[String, A] =
    try Right(thunk)
    catch {
      // HEL-1924: a decode message reaches the client only through
      // `BodyDecodeErrors.clientMessage`, which keeps text raised via
      // `curatedDecodeError(...)` in this package (static, or the JSON kind of
      // the value) and replaces any other with a fixed sentence.
      case d: DeserializationException => Left(BodyDecodeErrors.clientMessage(d))
      // Any other Throwable (e.g. a coding bug surfacing as NPE/ClassCastException)
      // is NOT curated and must not reach the client body (HEL-311).
      case e: Throwable =>
        log.error("config decode failed", e)
        Left("config decode failed")
    }
}
