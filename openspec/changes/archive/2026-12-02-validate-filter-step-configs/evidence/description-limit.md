# Task 0.3: MCP client description limit (HEL-1766)

Primary source: the installed Claude Code binary, /home/matt/.local/share/claude/versions/2.1.333 (read-only `grep -a`).
Found in the bundle:

    function Jle(e=!1){return s.CLAUDE_CODE_MAX_MCP_DESCRIPTION_LENGTH??(e?Z3r:Q3r)}
    ...,Q3r=4096  ,Z3r=16384
    HCi: if (r.description.length <= Jle()) return; ... (warn/truncate)
    Ae(): description: a.length<=Math.min(m,p5r) ? a : E(a, Math.min(m,p5r-F.length))  with F="… [truncated]"

So in 2.1.333 an MCP tool description is capped at 4096 characters (16384 when the tool is deferred through tool
search), overridable with CLAUDE_CODE_MAX_MCP_DESCRIPTION_LENGTH, and cut with a "... [truncated]" marker.
Design D4's "believed 2048" is NOT corroborated by this version (an older Claude Code may have used 2048; no primary
source for that was found, so it is unverified). Other MCP clients may differ and were not measured.

Measured (description-lengths-before.txt): add_pipeline_step is 19,032 characters, over even the 16,384 deferred cap, and
`filter` has NO config doc in it at all (only appears in the type list at char 63). So the ticket's "cut off" is two
causes: our own text never documented filter/rename/groupBy/cast/aggregate/splittext/extractheadings/chunkbytokencount,
and the description is long enough to be truncated by the client.

Decision: the test limits each step-writing description's PREFIX (type list + describe_step_type pointer) to 2048
characters, stricter than the measured 4096, so it also survives the older 2048 cap if that existed.
