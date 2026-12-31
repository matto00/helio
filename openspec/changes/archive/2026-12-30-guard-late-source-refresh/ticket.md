# HEL-2330: Editing a source while a refresh still runs can store the old settings' columns

## Description

A refresh that ends after the user has edited the source never overwrites the columns found for the newer settings.

**Why:** A refresh reads the source with the settings it loaded at its start and stores the columns at its end. If the user edits the source in
between, the columns of the old settings are stored after the new ones. This affects every source type that can be edited. Reported by the
HEL-2321 lane.

## Done when

- A late refresh never overwrites the columns found for newer settings. Shown red first. (fails today)
- It holds on two backend instances too.
- The user who started the late refresh gets a clear answer.

## Metadata

Bug, Medium. Decide: none. Surfaces: none. origin_kind: followup. origin_ticket: HEL-2321.
