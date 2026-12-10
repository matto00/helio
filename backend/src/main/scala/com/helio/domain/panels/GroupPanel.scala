package com.helio.domain.panels

import com.helio.domain.json.CuratedDecode.{curatedDecodeError, jsonKindName}
import com.helio.domain.model.{DashboardId, Panel, PanelAppearance, PanelId, ResourceMeta, UserId}
import spray.json._

/** One member of a [[GroupPanelConfig]]: the member panel's id and an optional role. No position or size is ever
 *  stored: the layout is worked out when the group is drawn. */
final case class GroupMember(panelId: String, role: Option[String] = None)

object GroupMember {
  val Roles: Vector[String]    = Vector("hero", "headline", "body", "detail", "supporting")
  val RoleSet: Set[String]     = Roles.toSet
  private val AllowedKeys      = Set("panelId", "role")

  implicit val format: RootJsonFormat[GroupMember] = new RootJsonFormat[GroupMember] {
    def write(m: GroupMember): JsValue =
      JsObject(Map("panelId" -> JsString(m.panelId)) ++ m.role.map("role" -> JsString(_)))

    def read(json: JsValue): GroupMember = json match {
      case JsObject(fields) =>
        if ((fields.keySet -- AllowedKeys).nonEmpty) curatedDecodeError("Unrecognized group member attribute")
        val id = fields.get("panelId") match {
          case Some(JsString(s)) => s
          case _                 => curatedDecodeError("Each group member needs a panelId string")
        }
        val role = fields.get("role") match {
          case None | Some(JsNull) => None
          case Some(JsString(s))   => Some(s)
          case Some(x)             => curatedDecodeError(s"role must be a string, got ${jsonKindName(x)}")
        }
        GroupMember(id, role)
      case x => curatedDecodeError(s"A group member must be an object, got ${jsonKindName(x)}")
    }
  }
}

/** Stored config of a [[GroupPanel]] (`panels.group_config`): the member list and the arrangement. */
final case class GroupPanelConfig(members: Vector[GroupMember], arrangement: String)

object GroupPanelConfig {
  val DefaultArrangement: String       = "auto"
  val Arrangements: Vector[String]     = Vector("auto", "stack", "media-left", "media-right", "overlay")
  val MinMembers: Int                  = 2
  val MaxMembers: Int                  = 8
  val Empty: GroupPanelConfig          = GroupPanelConfig(Vector.empty, DefaultArrangement)
  private val AllowedKeys: Set[String] = Set("members", "arrangement")

  implicit val format: RootJsonFormat[GroupPanelConfig] = new RootJsonFormat[GroupPanelConfig] {
    def write(c: GroupPanelConfig): JsValue = JsObject(
      "members"     -> JsArray(c.members.map(_.toJson)),
      "arrangement" -> JsString(c.arrangement)
    )

    def read(json: JsValue): GroupPanelConfig = json match {
      case JsObject(fields) =>
        if ((fields.keySet -- AllowedKeys).nonEmpty) curatedDecodeError("Unrecognized group config attribute")
        val members = fields.get("members") match {
          case Some(JsArray(items)) => items.map(_.convertTo[GroupMember])
          case None                 => Vector.empty[GroupMember]
          case Some(x)              => curatedDecodeError(s"members must be an array, got ${jsonKindName(x)}")
        }
        val arrangement = fields.get("arrangement") match {
          case None | Some(JsNull) => DefaultArrangement
          case Some(JsString(s))   => s
          case Some(x)             => curatedDecodeError(s"arrangement must be a string, got ${jsonKindName(x)}")
        }
        GroupPanelConfig(members, arrangement)
      case _ => Empty
    }
  }

  def decode(json: JsValue): GroupPanelConfig = json.convertTo[GroupPanelConfig]

  def decodeCreate(json: JsValue): GroupPanelConfig = decode(json)

  /** Update patch: an absent `members` means "membership unchanged" and skips membership validation entirely. */
  final case class Patch(members: Option[Vector[GroupMember]], arrangement: Option[String]) {
    def isEmpty: Boolean = members.isEmpty && arrangement.isEmpty
  }

  object Patch {
    val Empty: Patch = Patch(None, None)

    def decode(json: JsValue): Patch = json match {
      case JsObject(fields) =>
        if ((fields.keySet -- AllowedKeys).nonEmpty) curatedDecodeError("Unrecognized group config attribute")
        val members = fields.get("members") match {
          case None                 => None
          case Some(JsArray(items)) => Some(items.map(_.convertTo[GroupMember]))
          case Some(x)              => curatedDecodeError(s"members must be an array, got ${jsonKindName(x)}")
        }
        val arrangement = fields.get("arrangement") match {
          case None              => None
          case Some(JsString(s)) => Some(s)
          case Some(x)           => curatedDecodeError(s"arrangement must be a string, got ${jsonKindName(x)}")
        }
        Patch(members, arrangement)
      case _ => Empty
    }
  }
}

/** A panel that holds 2 to 8 other panels and lays them out by role. Shape checks live here; membership checks
 *  (live, same dashboard, not a group, in no other group) run inside the repository write transaction. */
final case class GroupPanel(
    id: PanelId,
    dashboardId: DashboardId,
    title: String,
    meta: ResourceMeta,
    appearance: PanelAppearance,
    ownerId: UserId,
    config: GroupPanelConfig
) extends Panel {
  val kind: String = GroupPanel.Kind

  def memberIds: Vector[String] = config.members.map(_.panelId)

  def validateConfig: Either[String, Unit] = GroupPanel.validateShape(config)

  def applyPatch(patch: GroupPanelConfig.Patch): GroupPanel =
    copy(config = GroupPanelConfig(
      members     = patch.members.getOrElse(config.members),
      arrangement = patch.arrangement.getOrElse(config.arrangement)
    ))
}

object GroupPanel {
  val Kind: String = "group"

  val NotFoundMessage: String      = "Member panel not found on this dashboard"
  val NestedMessage: String        = "Groups cannot be nested: a group cannot be a member of another group"
  val AlreadyGroupedMessage: String = "A panel is already in a group; a panel can belong to at most one group"
  val DuplicateNotSupported: String = "Duplicating a group is not supported yet"
  val BatchMembersMessage: String   = "A group's members cannot be changed in a batch update; use PATCH /api/panels/{id}"
  val MultipleHeroWarning: String  = "More than one member has the hero role; the group draws the first as the main visual"

  /** Pure shape check: 2..8 distinct members, role and arrangement enums, no self-reference. */
  def validateShape(config: GroupPanelConfig, selfId: Option[String] = None): Either[String, Unit] = {
    val ids = config.members.map(_.panelId)
    if (config.members.size < GroupPanelConfig.MinMembers || config.members.size > GroupPanelConfig.MaxMembers)
      Left(s"A group needs 2 to 8 members, got ${config.members.size}")
    else if (ids.exists(_.trim.isEmpty)) Left("A group member panelId must not be blank")
    else if (ids.distinct.size != ids.size) Left("A panel appears more than once in the group's members")
    else if (selfId.exists(ids.contains)) Left("A group cannot contain itself")
    else config.members.flatMap(_.role).find(r => !GroupMember.RoleSet.contains(r)) match {
      case Some(_) => Left(s"Unknown member role. Valid values: ${GroupMember.Roles.mkString(", ")}")
      case None =>
        if (!GroupPanelConfig.Arrangements.contains(config.arrangement))
          Left(s"Unknown arrangement. Valid values: ${GroupPanelConfig.Arrangements.mkString(", ")}")
        else Right(())
    }
  }

  /** Warnings that never refuse a write: more than one hero. */
  def warnings(config: GroupPanelConfig): Vector[String] =
    if (config.members.count(_.role.contains("hero")) > 1) Vector(MultipleHeroWarning) else Vector.empty

  val companion: Panel.Companion = new Panel.Companion {
    val kind: String                           = Kind
    def readConfigFromWire(json: JsValue): Any = GroupPanelConfig.decode(json)
    def writeConfigToWire(config: Any): JsValue =
      config.asInstanceOf[GroupPanelConfig].toJson
  }
}
