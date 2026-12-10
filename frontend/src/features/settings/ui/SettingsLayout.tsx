// The one layout system for every Settings section: a section intro (heading + optional description) and
// label/control rows -- a mono eyebrow label in a fixed left column, the control on the right, stacking below 768px.
// The pattern started in Appearance (HEL-1572); every section now uses it so the page reads as one surface. Flat: no
// section card, no raised background, sections separated by a hairline. Styles live in SettingsPage.css.

import type { ReactNode } from "react";

interface SettingsSectionProps {
  title: string;
  /** Id of the `<h2>`; the section is labelled by it. */
  headingId: string;
  description?: ReactNode;
  /** Optional anchor id (e.g. `beta-access`, the hash `useScrollToHashSection` scrolls to). */
  id?: string;
  /** Extra class on the `<section>` (a stable hook such as `appearance`). */
  className?: string;
  children: ReactNode;
}

export function SettingsSection({
  title,
  headingId,
  description,
  id,
  className,
  children,
}: SettingsSectionProps) {
  const classes = ["settings-section", className ?? null].filter(Boolean).join(" ");
  return (
    <section id={id} className={classes} aria-labelledby={headingId}>
      <div className="settings-section__intro">
        <h2 id={headingId} className="settings-section__heading">
          {title}
        </h2>
        {description ? <p className="settings-section__description">{description}</p> : null}
      </div>
      {children}
    </section>
  );
}

interface SettingsRowProps {
  /** Visible label text; omit for a row that only aligns its content with the control column (e.g. a Save action). */
  label?: string;
  /** When set the label is a real `<label for>` naming that control; otherwise a plain span (a group that carries
   *  its own accessible name, like a radiogroup, or a list of controls). */
  htmlFor?: string;
  /** Extra class on the label (a stable test hook such as `appearance__label`). */
  labelClassName?: string;
  children: ReactNode;
}

export function SettingsRow({ label, htmlFor, labelClassName, children }: SettingsRowProps) {
  const labelClasses = ["eyebrow", "settings-row__label", labelClassName ?? null]
    .filter(Boolean)
    .join(" ");
  return (
    <div className="settings-row">
      {label === undefined ? (
        <span className="settings-row__label settings-row__label--empty" aria-hidden="true" />
      ) : htmlFor ? (
        <label className={labelClasses} htmlFor={htmlFor}>
          {label}
        </label>
      ) : (
        <span className={labelClasses}>{label}</span>
      )}
      <div className="settings-row__control">{children}</div>
    </div>
  );
}
