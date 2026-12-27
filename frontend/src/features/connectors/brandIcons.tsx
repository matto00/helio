import {
  Cloud,
  Database,
  File,
  FileSpreadsheet,
  FileText,
  Globe,
  HardDrive,
  ImageIcon,
  Plug,
  Radio,
  Sheet,
  Table,
  Warehouse,
  Webhook,
  type LucideIcon,
} from "lucide-react";

import { ICON_SIZE } from "../../shared/ui/iconSize";

// HEL-2181: generic brand icon keys (the backend's `BrandIcon.Generic`) -> lucide icons. An unknown key renders the
// `Plug` fallback, never a broken image. A third-party logo brand adds its SVG under `src/assets/connector-logos/`
// and one line here (see the connectors README, "how to add a connector").
const GENERIC_ICONS: Record<string, LucideIcon> = {
  globe: Globe,
  "file-spreadsheet": FileSpreadsheet,
  table: Table,
  database: Database,
  "file-text": FileText,
  file: File,
  image: ImageIcon,
  warehouse: Warehouse,
  sheet: Sheet,
  cloud: Cloud,
  "hard-drive": HardDrive,
  webhook: Webhook,
  radio: Radio,
};

export function isKnownBrandIconKey(key: string): boolean {
  return Object.prototype.hasOwnProperty.call(GENERIC_ICONS, key);
}

/** The decorative icon for a brand's tile; the tile's label is its accessible name. */
export function BrandIconGlyph({ iconKey }: { iconKey: string }) {
  const Icon = isKnownBrandIconKey(iconKey) ? GENERIC_ICONS[iconKey] : Plug;
  return <Icon size={ICON_SIZE.lg} aria-hidden="true" />;
}
