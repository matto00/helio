# HEL-2035: Organize sources, pipelines and connectors into folders, like dashboards

## Description

Dashboards can be organized into folders in the side list (HEL-1574). Sources, pipelines and connectors cannot. The owner wants to organize all three the same way.

### What changes

* Sources, pipelines and connectors each get folders that work like dashboard folders: create, rename and delete a folder, move an item into or out of one, and collapse or expand.
* Same interactions and look as dashboard folders, on the list pages and in the side lists.
* Folders are per user and saved on the server.

## Acceptance criteria

- [ ] A user can create a folder and move a source, pipeline or connector into it. After a reload and on another device, the item is still in that folder.
- [ ] Deleting a folder never deletes the items in it: they move back to the top level.
- [ ] Folder and item access follows the item's existing rules. A grantee never sees the owner's folders, and an item shared with them appears unfoldered.
- [ ] Schemas and the client/server seam test cover the new folder fields and routes, and RLS policies cover any new table.
- [ ] Interactions match dashboard folders, including drag to move and keyboard access.

## Agent notes

Look first at how dashboard folders are built (`create-dashboard-folder-request.schema.json`, `update-dashboard-folder-request.schema.json` and their routes). Decide whether one generic folder table with a resource kind fits better than three copies. This may be large enough to split by resource; size it in Concertino rounds per CONTRIBUTING.md.
