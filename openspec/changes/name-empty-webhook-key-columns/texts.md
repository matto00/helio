# Texts (approved by the owner on 2026-12-31, form answer "Approve them", with the wording for "Keep the first row" matched to the rule the owner chose)

Shown in the "Duplicates" group of the source page, in the existing warning notice. `"shpo"` stands for the column's name.

| # | When | Text |
| --- | --- | --- |
| 1 | newest, one column | None of the stored rows has a value in the key column "shpo". Check the column name. Until it has a value, every new row is added and none is replaced. |
| 2 | newest, several columns | None of the stored rows has a value in the key column "shpo" or "ordr". Check the column names. Until each of them has a value, every new row is added and none is replaced. |
| 3, 5 | first, one column (among several, or the only one) | None of the stored rows has a value in the key column "shpo". Check the column name. Until it has a value, every new row is added. |
| 4, 6 | first, several columns (some or all) | None of the stored rows has a value in the key column "shpo" or "ordr". Check the column names. Until each of them has a value, every new row is added. |

Three names are listed as "a", "b" or "c". The numbers are those of the first proposal; 3 and 5, and 4 and 6, became the same text.

Removed: "None of the stored rows has a key. Check the column names." (shown once, right after a save, when every column was empty; the texts above cover it).

Existing sentences, unchanged words, now also used while a column has never had a value, whichever row is kept: "... its rows are added twice." in place of "... its rows
replace the ones with the same key ..." or "... its rows are left out if their keys are still stored. Rows without a key are added twice.", and "A repeat of an earlier delivery is added again." in place of
"... replaces the rows with the same key ..." or "... is left out if its keys are still stored.".

Left out in the edit form on the same condition (the saved columns, one of which has never had a value), because nothing is compared then: "New rows are compared with the stored ones."

API: the field `keyColumnsWithoutValue` in `dedupe`, a list of column names. No sentence.
