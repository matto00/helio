import { useLayoutEffect, useRef, type RefObject } from "react";

import { useSampleOffer } from "../hooks/useSampleOffer";
import "./SampleNotLoaded.css";

export const VIEWER_SAMPLE_TEXT = "People who can edit this pipeline can load one.";

interface SampleReadButtonProps {
  pipelineId: string;
  sourceIds: readonly string[];
  /** Takes the focus when the button goes away while it has it (the region's heading). */
  focusRef?: RefObject<HTMLElement | null>;
}

/** HEL-2288 (design.md D7): the one button that reads a source which bills for every read, with the reason of a failed
 *  read above it. Nothing is read again until it is pressed. */
export function SampleReadButton({ pipelineId, sourceIds, focusRef }: SampleReadButtonProps) {
  const { label, reading, errors, announce, load } = useSampleOffer(pipelineId, sourceIds);
  const buttonRef = useRef<HTMLButtonElement>(null);

  useLayoutEffect(() => {
    const button = buttonRef.current;
    const target = focusRef;
    return () => {
      if (button !== null && document.activeElement === button) target?.current?.focus();
    };
  }, [focusRef]);

  return (
    <div className="sample-read">
      {errors.map((message) => (
        <p key={message} className="sample-read__error" role={announce ? "alert" : undefined}>
          {message}
        </p>
      ))}
      {/* `aria-disabled`, not `disabled`: a disabled button drops the focus to the page body. */}
      <button
        ref={buttonRef}
        type="button"
        className="sample-read__button"
        aria-disabled={reading || undefined}
        onClick={reading ? undefined : load}
      >
        {label}
      </button>
    </div>
  );
}
