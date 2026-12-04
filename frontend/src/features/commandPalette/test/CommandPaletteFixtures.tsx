import { configureStore } from "@reduxjs/toolkit";
import { render } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";

import { CommandPaletteProvider } from "../CommandPaletteProvider";
import { GlobalCommandShortcuts } from "../GlobalCommandShortcuts";
import { useCommandActions } from "../hooks";
import { OverlayProvider } from "../../../shared/chrome/OverlayProvider";
import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { outputsReducer } from "../../pipelines/state/outputsSlice";
import { pipelinesReducer } from "../../pipelines/state/pipelinesSlice";
import { sourcesReducer } from "../../sources/state/sourcesSlice";
import type { CommandAction } from "../model/types";
import { CommandPalette } from "../ui/CommandPalette";

export function Registrant({ actions }: { actions: CommandAction[] }) {
  useCommandActions(actions);
  return null;
}

// HEL-519 — `CommandPalette` now reads `state.dashboards`/`sources`/`pipelines` (recents' title
// lookup) and the router (`useResourceNavigator`), so every render here needs a real Provider +
// Router, not just the palette's own context. A fresh store per render keeps tests isolated from
// each other's dispatched state.
export function renderPalette(actions: CommandAction[] = [], initialPath = "/") {
  const onOpenQuickLauncher = jest.fn();
  const store = configureStore({
    reducer: {
      dashboards: dashboardsReducer,
      sources: sourcesReducer,
      pipelines: pipelinesReducer,
      outputs: outputsReducer,
    },
  });
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[initialPath]}>
        <OverlayProvider>
          <CommandPaletteProvider>
            <GlobalCommandShortcuts onOpenQuickLauncher={onOpenQuickLauncher} />
            <Registrant actions={actions} />
            <button type="button">Prior focus target</button>
            <CommandPalette />
          </CommandPaletteProvider>
        </OverlayProvider>
      </MemoryRouter>
    </Provider>,
  );
  return { onOpenQuickLauncher, store };
}

export function makeAction(id: string, title: string, run: () => void = jest.fn()): CommandAction {
  return { id, title, run };
}

// `role="dialog"` queries are unreliable for a `<dialog>` that has no `open` attribute (jsdom's
// UA stylesheet renders it `display: none`, which most accessible-name/role machinery treats as
// absent even with `hidden: true`) — use the DOM node directly for open/closed assertions.
export function getDialog(): HTMLDialogElement {
  return document.querySelector(".command-palette") as HTMLDialogElement;
}
