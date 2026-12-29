# Correction to the run's event log

The event `escalation.answered` at `t=1798547524629` (escalation `HEL-2306-1798546935349-c306f4`, "list-files-and-rerun") says
`"answer_source":"human"`. That is wrong. The ruling came from the driver agent, not from the owner. The orchestrator recorded
it with the wrong channel. The log itself was not edited. The question was only whether the touched files may be listed by name
before the squash is run again; no review gate depends on it.
