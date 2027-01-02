// HEL-562: the last Settings section: one button, and the dialog that says what deleting does.

import { useState } from "react";

import { DeleteAccountDialog } from "./DeleteAccountDialog";
import { SettingsRow, SettingsSection } from "./SettingsLayout";
import "./DeleteAccountSection.css";

export function DeleteAccountSection() {
  const [open, setOpen] = useState(false);

  return (
    <SettingsSection
      id="delete-account"
      title="Delete account"
      headingId="settings-delete-account-heading"
      description="Delete your account and everything in it."
    >
      <SettingsRow>
        <button
          type="button"
          className="ui-modal-btn ui-modal-btn--danger"
          onClick={() => setOpen(true)}
        >
          Delete account
        </button>
      </SettingsRow>
      {open && <DeleteAccountDialog onClose={() => setOpen(false)} />}
    </SettingsSection>
  );
}
