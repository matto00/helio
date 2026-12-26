// HEL-604: a copy action whose result is announced: the status line is always mounted, so a screen reader hears the text arrive.

import { Copy } from "lucide-react";
import { useState } from "react";

import { ICON_SIZE } from "../../../../shared/ui/iconSize";

interface CopyButtonProps {
  value: string;
  /** What was copied, e.g. "Token": names the button and opens the announcement. */
  what: string;
  label: string;
}

export function CopyButton({ value, what, label }: CopyButtonProps) {
  const [result, setResult] = useState("");

  async function handleCopy() {
    setResult("");
    try {
      await navigator.clipboard.writeText(value);
      setResult(`${what} copied to clipboard.`);
    } catch {
      setResult("Copy failed. Select the text and copy it manually.");
    }
  }

  return (
    <>
      <button
        type="button"
        className="webhook-delivery__btn"
        aria-label={label}
        onClick={() => void handleCopy()}
      >
        <Copy aria-hidden="true" size={ICON_SIZE.sm} />
        Copy
      </button>
      <span className="webhook-delivery__copy-status" role="status">
        {result}
      </span>
    </>
  );
}
