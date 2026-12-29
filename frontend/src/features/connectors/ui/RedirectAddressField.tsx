// HEL-2275: the address a person registers with their provider, shown whole with a way to copy it.

import { Copy } from "lucide-react";
import { useState } from "react";

import { FormField, TextField } from "../../../shared/ui/index";
import { ICON_SIZE } from "../../../shared/ui/iconSize";
import "./RedirectAddressField.css";

export function RedirectAddressCopy({ address }: { address: string }) {
  const [result, setResult] = useState("");

  async function handleCopy() {
    setResult("");
    try {
      await navigator.clipboard.writeText(address);
      setResult("Redirect address copied to clipboard.");
    } catch {
      setResult("Copy failed. Select the text and copy it manually.");
    }
  }

  return (
    <div className="redirect-address__copy">
      <button
        type="button"
        className="redirect-address__button tap-expand-44"
        aria-label="Copy the redirect address"
        onClick={() => void handleCopy()}
      >
        <Copy aria-hidden="true" size={ICON_SIZE.sm} />
        Copy
      </button>
      <span className="redirect-address__status" role="status">
        {result}
      </span>
    </div>
  );
}

export function RedirectAddressField({ address, idPrefix }: { address: string; idPrefix: string }) {
  return (
    <div>
      <FormField
        label="Redirect address"
        htmlFor={`${idPrefix}-redirect-address`}
        hint="Register this address with your provider."
      >
        <TextField id={`${idPrefix}-redirect-address`} mono value={address} readOnly />
      </FormField>
      <RedirectAddressCopy address={address} />
    </div>
  );
}
