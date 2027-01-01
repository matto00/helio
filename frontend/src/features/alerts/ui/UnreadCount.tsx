import "./UnreadCount.css";

/** The unread alert count as a pill. Decorative: the control it sits on says the number in its name. */
export function UnreadCount({ count, className }: { count: number; className?: string }) {
  if (count <= 0) return null;
  return (
    <span className={className ? `unread-count ${className}` : "unread-count"} aria-hidden="true">
      {count > 99 ? "99+" : count}
    </span>
  );
}
