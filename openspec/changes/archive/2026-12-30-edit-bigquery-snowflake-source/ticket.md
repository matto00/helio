# HEL-2321: BigQuery and Snowflake sources: let the user edit a saved source's settings

## Description

Priority: Medium. Labels: Follow-up.

A saved BigQuery or Snowflake source can't be edited, so changing its query or row cap means creating a new source and rebuilding what uses it. HEL-2316 does this for GCS and S3 files, and corrects the BigQuery and Snowflake messages that advise a lower row cap.

Before launch or after is the owner's choice: nothing is broken without it once the messages are correct.

origin_kind: followup
origin_ticket: HEL-2316

## Done when

* The query, the row cap and the other settings that don't decide where the stored key is used can be changed in the app, over the API and through helio-mcp, along the path HEL-2316 uses.
* An edit reads no billed data without the user asking for it (the rule from HEL-2288). Say in the plan how the columns are found again, and what it costs.
* The read-only checks on a query hold for an edited query too.
* The messages can then advise changing the row cap again.

## Comment (driver agent, 2026-12-28)

Written by the driver agent. The owner chose "Before launch" in a form on 2026-12-28, so this moved to the Connectors milestone. Start after HEL-2316 has merged, and follow the pattern it built for GCS and S3 sources.

## Comment by the driver, 2026-12-29 (on Linear; driver rulings, not the owner's)

1. Settings that stay fixed. BigQuery: project, location, dataset, service account key, and whether the source reads a table or a query. Snowflake: account, user, role, warehouse, private key. A request that sends one gets a 400 naming the field.
2. Finding the columns again, BigQuery: the server asks for a dry run, or for the table's description. A row cap edit asks nothing. If the reply holds no columns, the edit is saved, the old columns stay, and the user is told. Only a live account can prove this, so it is a check before the flag goes on.
3. Finding the columns again, Snowflake: the edit itself never contacts Snowflake. In the app, "Save and re-read" says that the re-read can start the warehouse, and pressing it is the user asking. Over the API the caller uses the existing refresh route. So "along the path HEL-2316 uses" is met with a second request for Snowflake.
4. helio-mcp has no refresh tool. After an agent edits a Snowflake query, the old columns stay until someone re-reads them. The tool's description and the contract say so. A new option on the tool is out of scope.
5. HEL-2288's rule "every billed kind refuses an edit" becomes "an edit in the app drops the loaded sample".
6. No live BigQuery or Snowflake account is used. The PR says so.

Open for the owner, before this lands: an access token with full access could change the query, and so read anything the stored key's service account or role may read, at the owner's cost. The lane builds it that way, as saved SQL sources already work (HEL-1907) and as this ticket asks.

## Comment 2 by the driver, 2026-12-29 (on Linear; a driver ruling, not the owner's)

No "Re-read columns" button in this plan, unless the owner asks for one. The old columns can stay after an agent or API edit of a Snowflake query, after a failed Snowflake re-read, or when BigQuery's free dry run returns no columns. Then the user edits the query again and saves, or a caller uses the existing refresh route. The texts and the contract say what really works, and name no control that the app doesn't have.

The owner is asked in the morning whether to add a button to the edit form of these two kinds. It would state the cost before it reads.

Wording fix for the first comment: a Snowflake key can read what its role may read, plus the user's default secondary roles, because Helio doesn't switch those off.

## Owner decisions, 2026-12-29 (form answers; written down by the driver)

1. "May a full-access token of the source's owner change a saved query?" Answer: "Yes (Recommended)". Named risk: a leaked token could read anything the stored key can read, at the owner's cost. For Snowflake that is the role plus the user's default secondary roles.
2. "Should the edit form of BigQuery and Snowflake sources get a "Re-read columns" button?" Answer: "Yes, cost shown first (Recommended)". Before it reads, it says that Snowflake may start the warehouse, or that BigQuery runs the query and bills for it (at most 1 GiB).
This replaces the driver's note of the same day that left the button out.
3. Three tests about reads that can cost money are replaced (BilledSourceConfigEditRoutesSpec "refuse an edit of a source's query"; BigQueryFlagServiceSpec "answer the create-a-new-source 400 while it is on"; SourceReadLimitClassificationSpec "say a saved source can't be changed"). Answer: "Yes, replace them (Recommended)". Successors in removed-tests.json.
