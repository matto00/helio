// HEL-2275: the sign-in settings of an OAuth 2.0 sign-in connector: the authorization URL, then the fields the client-credentials type has
// too. The client secret is the credential input of the form that renders these.

import { FormField, TextField } from "../../../shared/ui/index";
import type { AuthorizationCodeFields } from "../authorizationCode";
import { ClientCredentialsInputs } from "./ClientCredentialsInputs";

interface AuthorizationCodeInputsProps {
  value: AuthorizationCodeFields;
  onChange: (value: AuthorizationCodeFields) => void;
  idPrefix: string;
  disabled?: boolean;
  readOnly?: boolean;
}

export function AuthorizationCodeInputs({
  value,
  onChange,
  idPrefix,
  disabled,
  readOnly,
}: AuthorizationCodeInputsProps) {
  return (
    <>
      <FormField
        label="Authorization URL"
        htmlFor={`${idPrefix}-authorization-url`}
        hint={
          readOnly
            ? undefined
            : "Where you sign in. Extra parameters your provider asks for can go in the address."
        }
      >
        <TextField
          id={`${idPrefix}-authorization-url`}
          type="url"
          value={value.authorizationUrl}
          onChange={(e) => onChange({ ...value, authorizationUrl: e.target.value })}
          placeholder={readOnly ? undefined : "https://auth.example.com/authorize"}
          readOnly={readOnly}
          disabled={disabled || readOnly}
        />
      </FormField>
      <ClientCredentialsInputs
        value={value}
        onChange={(next) => onChange({ ...value, ...next })}
        idPrefix={idPrefix}
        disabled={disabled}
        readOnly={readOnly}
      />
    </>
  );
}
