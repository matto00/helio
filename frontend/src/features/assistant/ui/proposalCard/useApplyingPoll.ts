import { useCallback, useEffect, useRef, useState } from "react";

import { useAppDispatch } from "../../../../hooks/reduxHooks";
import { pollConversation } from "../../state/converseRecovery";
import { outcomeRecorded } from "../../state/proposalOutcomesSlice";
import type { ProposalOutcome } from "../../proposalOutcomeTypes";
import type { AssistantConversationDetail } from "../../types";

// HEL-2043 D6: while a proposal's outcome is `applying` the card polls the conversation every 3 s for up to 300 s (the
// HEL-2038 cadence, the same `pollConversation`), and settles on whatever the server then holds. If the window ends still
// applying the card says so and offers "Check again". Leaving the conversation (unmount) stops the poll. It only reads.

function settled(toolUseId: string) {
  return (detail: AssistantConversationDetail): boolean => {
    const outcome = detail.proposalOutcomes?.find((o) => o.toolUseId === toolUseId);
    return outcome !== undefined && outcome.status !== "applying";
  };
}

export function useApplyingPoll(conversationId: string, toolUseId: string, applying: boolean) {
  const dispatch = useAppDispatch();
  // The poll run (its nonce) that ended still applying; a new run ("Check again") is not stalled until it ends too.
  const [stalledRun, setStalledRun] = useState<number | null>(null);
  const [restart, setRestart] = useState<{ nonce: number; immediate: boolean }>({
    nonce: 0,
    immediate: false,
  });
  const alive = useRef(true);
  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  useEffect(() => {
    if (!applying) return;
    let stopped = false;
    void pollConversation(conversationId, settled(toolUseId), {
      immediate: restart.immediate,
      isStopped: () => stopped || !alive.current,
    }).then((result) => {
      if (result.kind === "done") {
        const outcome: ProposalOutcome | undefined = result.detail.proposalOutcomes?.find(
          (o) => o.toolUseId === toolUseId,
        );
        if (outcome) dispatch(outcomeRecorded({ conversationId, outcome }));
      } else if (result.kind === "expired" || result.kind === "unreachable") {
        if (!stopped && alive.current) setStalledRun(restart.nonce);
      }
    });
    return () => {
      stopped = true;
    };
  }, [applying, conversationId, toolUseId, restart, dispatch]);

  /** "Check again": one read at once, then the poll runs again. */
  const checkAgain = useCallback(
    () => setRestart((r) => ({ nonce: r.nonce + 1, immediate: true })),
    [],
  );

  return { stalled: applying && stalledRun === restart.nonce, checkAgain };
}
