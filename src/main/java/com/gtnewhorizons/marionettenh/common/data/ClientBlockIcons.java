package com.gtnewhorizons.marionettenh.common.data;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.util.IIcon;

/**
 * Block icons only exist on the client, so this stays out of Dumps and is only touched when the dump runs on one.
 */
final class ClientBlockIcons {

    private ClientBlockIcons() {}

    /** Side 2 icon for each meta, written as "meta=icon". Metas that share the meta 0 icon are left out. */
    static List<String> icons(Block block) {
        List<String> out = new ArrayList<>();
        String first = null;
        for (int meta = 0; meta < 16; meta++) {
            String icon;
            try {
                IIcon i = block.getIcon(2, meta);
                icon = i == null ? null : i.getIconName();
            } catch (RuntimeException | LinkageError e) {
                icon = "!" + e.getClass()
                    .getSimpleName();
            }
            if (meta == 0) first = icon;
            else if (icon == null ? first == null : icon.equals(first)) continue;
            out.add(meta + "=" + icon);
        }
        return out;
    }
}
