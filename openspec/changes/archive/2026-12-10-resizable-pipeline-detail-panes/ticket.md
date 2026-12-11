# HEL-2033: Resizable panes on the pipeline detail page, sized to fit the viewport

## Description

The pipeline detail page has fixed panes. Some content runs past the bottom of the screen, and then the whole page scrolls instead of the pane. The owner wants to size each pane to fit what they are looking at.

## What changes

* **Steps list pane:** resizable horizontally.
* **Step detail pane and step row (preview) pane:** resizable vertically against each other.
* **Output pane:** resizable horizontally, so a chart can be made larger.
* Each pane has sensible minimum and maximum sizes, so it can never be dragged to nothing or push another pane off screen.
* The page fits the viewport. Content that is too tall scrolls inside its own pane, and the outer container never scrolls.
* Sizes are remembered per user, at least in local storage, and can be reset with a double-click on a handle.

## Acceptance criteria

- [ ] All four panes resize with a drag handle that can also be used by keyboard (arrow keys on a focused handle) and has an accessible label.
- [ ] At desktop widths, no layout or content makes the page's outer container scroll. A test or e2e probe shows that the outer scroll height equals its client height with a long step list and a tall step config.
- [ ] Minimum and maximum sizes hold, and resizing the window clamps stored sizes back into range.
- [ ] Making the Output pane larger also makes its chart larger, and the chart resizes as the handle is dragged.
- [ ] Phone widths keep today's stacked layout, with no resize handles.
