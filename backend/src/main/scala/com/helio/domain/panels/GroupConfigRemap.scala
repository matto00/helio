package com.helio.domain.panels

/** Carrying a group's config to a new dashboard (duplicate, import; HEL-2028 design D9): member ids are remapped through
 *  the new panel-id map and an id with no new counterpart is DROPPED. A stored group may list a panel that was deleted
 *  without any panel-service code running (the Output-delete cascade), so an unmapped id is normal, never an error, and a
 *  source panel id must never be carried across to the copy. */
object GroupConfigRemap {

  def remap(config: GroupPanelConfig, newId: String => Option[String]): GroupPanelConfig =
    config.copy(members = config.members.flatMap(m => newId(m.panelId).map(id => m.copy(panelId = id))))

  /** An imported group's shape: at most 8 distinct members, known roles and arrangement. Unlike a create, fewer than two
   *  members is accepted (a group may legitimately end up with fewer live members; see design D3). */
  def validateImportShape(config: GroupPanelConfig): Either[String, Unit] =
    if (config.members.size > GroupPanelConfig.MaxMembers) Left(s"A group needs 2 to 8 members, got ${config.members.size}")
    else if (config.members.map(_.panelId).distinct.size != config.members.size)
      Left("A panel appears more than once in the group's members")
    else if (config.members.flatMap(_.role).exists(r => !GroupMember.RoleSet.contains(r)))
      Left(s"Unknown member role. Valid values: ${GroupMember.Roles.mkString(", ")}")
    else if (!GroupPanelConfig.Arrangements.contains(config.arrangement))
      Left(s"Unknown arrangement. Valid values: ${GroupPanelConfig.Arrangements.mkString(", ")}")
    else Right(())
}
