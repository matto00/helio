## ADDED Requirements

### Requirement: The active conversation opens at and follows the latest message
When a conversation is opened or switched to, the page SHALL come to rest at the end of its
transcript, with the latest message and the composer in view, on desktop and phone widths. The
rest position SHALL hold while content below renders late (a proposal card, markdown, images),
until the user scrolls away from the bottom. A new turn SHALL scroll into view only when the user
was already near the bottom; a user reading older messages SHALL NOT be moved. On phone widths
the rest position SHALL leave the composer's Send button clear of the floating bottom nav (the
element at the button's centre is the button itself), achieved by the scroll rest position, not by
changing `--bottom-nav-height`.

#### Scenario: Opening a long conversation lands on the latest message
- **WHEN** the user opens `/chat` on a conversation whose transcript is taller than the viewport
- **THEN** once it has loaded, the last message and the composer are within the visible area of
  the page scroll container

#### Scenario: Switching conversations lands on the latest message
- **WHEN** the user switches from one long conversation to another (including one with the same
  number of turns)
- **THEN** the second conversation's last message and the composer are in view

#### Scenario: Late content keeps the rest position at the bottom
- **WHEN** content below the latest message grows after the conversation has rendered, and the
  user has not scrolled away
- **THEN** the page stays at the bottom, with the last message and the composer in view

#### Scenario: A new turn does not interrupt reading older messages
- **WHEN** a new turn arrives while the user has scrolled up away from the bottom
- **THEN** the scroll position does not move
- **WHEN** a new turn arrives while the user is near the bottom
- **THEN** the new turn scrolls into view

#### Scenario: The phone Send button rests above the bottom nav
- **WHEN** a long conversation is opened at a phone width (375 px and 430 px), in light and dark
  themes
- **THEN** `document.elementFromPoint` at the Send button's centre returns the Send button (or a
  descendant of it), not the bottom nav
