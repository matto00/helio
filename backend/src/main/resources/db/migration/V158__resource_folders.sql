-- HEL-2035: per-user folders for data sources, pipelines and connectors (the shell's lists and the overview pages).
--
-- One generic table pair with a resource kind, instead of three copies of V134. A folder belongs to exactly one user
-- (owner_id) and one kind. A filing row is the caller's own private placement of an item they can see; it never touches
-- the item or any grant. The composite FK (folder_id, owner_id, kind) -> resource_folders(id, owner_id, kind) makes
-- filing into another user's folder, or into a folder of another kind, impossible at the schema level, and the three
-- typed item columns keep real foreign keys so deleting an item removes every filing of it (no orphan sweep).
-- Both tables are FORCE ROW LEVEL SECURITY with a USING + WITH CHECK owner policy (proven in a NOBYPASSRLS session by
-- ResourceFolderRlsSpec). Dashboards stay on V134. Rollback = DROP both tables; nothing else is touched.

CREATE TABLE resource_folders (
    id         UUID PRIMARY KEY,
    owner_id   UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    kind       TEXT NOT NULL CHECK (kind IN ('source', 'pipeline', 'connector')),
    name       TEXT NOT NULL CHECK (char_length(btrim(name)) BETWEEN 1 AND 80),
    collapsed  BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (id, owner_id, kind)
);

CREATE UNIQUE INDEX resource_folders_owner_kind_name_uq ON resource_folders (owner_id, kind, lower(name));

CREATE TABLE resource_folder_assignments (
    owner_id       UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    kind           TEXT NOT NULL,
    folder_id      UUID NOT NULL,
    data_source_id TEXT NULL REFERENCES data_sources(id) ON DELETE CASCADE,
    pipeline_id    TEXT NULL REFERENCES pipelines(id) ON DELETE CASCADE,
    connector_id   UUID NULL REFERENCES connectors(id) ON DELETE CASCADE,
    CHECK (
        (kind = 'source'    AND data_source_id IS NOT NULL AND pipeline_id IS NULL AND connector_id IS NULL) OR
        (kind = 'pipeline'  AND pipeline_id    IS NOT NULL AND data_source_id IS NULL AND connector_id IS NULL) OR
        (kind = 'connector' AND connector_id   IS NOT NULL AND data_source_id IS NULL AND pipeline_id IS NULL)
    ),
    FOREIGN KEY (folder_id, owner_id, kind) REFERENCES resource_folders (id, owner_id, kind) ON DELETE CASCADE
);

CREATE UNIQUE INDEX resource_folder_assignments_source_uq
    ON resource_folder_assignments (owner_id, data_source_id) WHERE data_source_id IS NOT NULL;
CREATE UNIQUE INDEX resource_folder_assignments_pipeline_uq
    ON resource_folder_assignments (owner_id, pipeline_id) WHERE pipeline_id IS NOT NULL;
CREATE UNIQUE INDEX resource_folder_assignments_connector_uq
    ON resource_folder_assignments (owner_id, connector_id) WHERE connector_id IS NOT NULL;

CREATE INDEX resource_folder_assignments_folder_idx ON resource_folder_assignments (folder_id);
-- An item delete cascades its filings from the item side: index each item column so that scan is not sequential.
CREATE INDEX resource_folder_assignments_source_idx ON resource_folder_assignments (data_source_id) WHERE data_source_id IS NOT NULL;
CREATE INDEX resource_folder_assignments_pipeline_idx ON resource_folder_assignments (pipeline_id) WHERE pipeline_id IS NOT NULL;
CREATE INDEX resource_folder_assignments_connector_idx ON resource_folder_assignments (connector_id) WHERE connector_id IS NOT NULL;

ALTER TABLE resource_folders ENABLE ROW LEVEL SECURITY;
ALTER TABLE resource_folders FORCE ROW LEVEL SECURITY;

CREATE POLICY resource_folders_owner ON resource_folders
  USING (owner_id = current_setting('app.current_user_id')::uuid)
  WITH CHECK (owner_id = current_setting('app.current_user_id')::uuid);

ALTER TABLE resource_folder_assignments ENABLE ROW LEVEL SECURITY;
ALTER TABLE resource_folder_assignments FORCE ROW LEVEL SECURITY;

CREATE POLICY resource_folder_assignments_owner ON resource_folder_assignments
  USING (owner_id = current_setting('app.current_user_id')::uuid)
  WITH CHECK (owner_id = current_setting('app.current_user_id')::uuid);
