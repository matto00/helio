// HEL-595: the sign-in settings of an OAuth 2.0 client-credentials connector. The client secret is the credential input of the form that
// renders these, not one of them.

import { FormField, Select, TextField } from "../../../shared/ui/index";
import type { ClientCredentialsFields } from "../clientCredentials";
import type { ClientAuthMethod } from "../types/connector";

export const CLIENT_AUTH_OPTIONS = [
  { value: "basic", label: "Basic header" },
  { value: "body", label: "Request body" },
];

interface ClientCredentialsInputsProps {
  value: ClientCredentialsFields;
  onChange: (value: ClientCredentialsFields) => void;
  idPrefix: string;
  disabled?: boolean;
  readOnly?: boolean;
}

export function ClientCredentialsInputs({
  value,
  onChange,
  idPrefix,
  disabled,
  readOnly,
}: ClientCredentialsInputsProps) {
  // A shown-only setting looks like the app's other fixed values (the replace-credential form's auth type): the shared disabled style.
  const fixed = disabled || readOnly;

  return (
    <>
      <FormField
        label="Token URL"
        htmlFor={`${idPrefix}-token-url`}
        hint={readOnly ? undefined : "Where Helio signs in. It must use https."}
      >
        <TextField
          id={`${idPrefix}-token-url`}
          type="url"
          value={value.tokenUrl}
          onChange={(e) => onChange({ ...value, tokenUrl: e.target.value })}
          placeholder={readOnly ? undefined : "https://auth.example.com/oauth/token"}
          readOnly={readOnly}
          disabled={fixed}
        />
      </FormField>
      <FormField label="Client ID" htmlFor={`${idPrefix}-client-id`}>
        <TextField
          id={`${idPrefix}-client-id`}
          mono
          value={value.clientId}
          onChange={(e) => onChange({ ...value, clientId: e.target.value })}
          autoComplete="off"
          readOnly={readOnly}
          disabled={fixed}
        />
      </FormField>
      <FormField label="Scope (optional)" htmlFor={`${idPrefix}-scope`}>
        <TextField
          id={`${idPrefix}-scope`}
          value={value.scope}
          onChange={(e) => onChange({ ...value, scope: e.target.value })}
          placeholder={readOnly ? undefined : "read:invoices read:customers"}
          readOnly={readOnly}
          disabled={fixed}
        />
      </FormField>
      <FormField label="Send client ID and secret as" htmlFor={`${idPrefix}-client-auth`}>
        {readOnly ? (
          <TextField
            id={`${idPrefix}-client-auth`}
            value={CLIENT_AUTH_OPTIONS.find((o) => o.value === value.clientAuth)?.label ?? ""}
            readOnly
            disabled
          />
        ) : (
          <Select
            value={value.clientAuth}
            options={CLIENT_AUTH_OPTIONS}
            onChange={(clientAuth) =>
              onChange({ ...value, clientAuth: clientAuth as ClientAuthMethod })
            }
            ariaLabel="Send client ID and secret as"
            disabled={disabled}
          />
        )}
      </FormField>
    </>
  );
}
