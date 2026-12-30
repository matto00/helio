// The credential the edit form asks for when the typed base URL moves the Connector, and whether it is asked for at all.

import { useState } from "react";

import { originOf, sameOrigin } from "../connectorOrigin";

interface AskedCredentialInput {
  /** The stored base URL as it is now. */
  storedUrl: string;
  typedUrl: string;
  /** The typed URL is another address than the stored one. */
  moves: boolean;
  /** Whether this Connector holds a credential that can be sent with a move. */
  eligible: boolean;
}

export function useAskedCredential({ storedUrl, typedUrl, moves, eligible }: AskedCredentialInput) {
  const [credential, setCredential] = useState("");
  // Every origin asked for, not only the last: editing a host passes through other ones.
  const [askedFor, setAskedFor] = useState<readonly string[]>([]);

  const origin = originOf(typedUrl);
  // The stored address can become the typed one (a reread, a list refresh): the typed credential is still to be saved.
  const asks =
    eligible && (moves || (askedFor.includes(origin) && sameOrigin(storedUrl, typedUrl)));

  if (eligible && moves && !askedFor.includes(origin)) setAskedFor([...askedFor, origin]);
  // A field that is not shown holds nothing.
  if (!asks && credential !== "") setCredential("");

  return { asks, credential, setCredential };
}
