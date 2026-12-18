// Source-type picker inside AddSourceModal (HEL-2181): one tile per connector brand, selecting a brand id. Replaces
// the "Source type" button row (SourceTypeToggle). The modal mounts it ONCE for the configure step, so changing the
// selection never remounts it or drops focus.

import { BrandIconGlyph } from "../../connectors/brandIcons";
import type { ConnectorBrand } from "../../connectors/connectorBrands";
import { TileRadioGroup } from "../../../shared/ui/TileRadioGroup";

interface SourceBrandPickerProps {
  brands: readonly ConnectorBrand[];
  /** The selected brand's id. */
  value: string;
  onChange: (brandId: string) => void;
}

export function SourceBrandPicker({ brands, value, onChange }: SourceBrandPickerProps) {
  return (
    <div className="add-source-modal__field">
      <span className="add-source-modal__label">Source type</span>
      <TileRadioGroup
        label="Source type"
        options={brands.map((brand) => ({
          value: brand.id,
          label: brand.displayName,
          icon: <BrandIconGlyph iconKey={brand.icon.key} />,
        }))}
        value={value}
        onChange={onChange}
      />
    </div>
  );
}
