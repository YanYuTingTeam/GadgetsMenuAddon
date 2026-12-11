package com.aermini.gmenuaddon;

import java.time.Instant;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.cacheddata.Result;
import net.luckperms.api.node.Node;
import net.luckperms.api.util.Tristate;
import org.bukkit.entity.Player;

/** Loaded only on servers with the LuckPerms API. */
final class GlobalPermissionExpiry {
    private GlobalPermissionExpiry() {}

    static Instant lookup(Player player, String permission) {
        Result<Tristate, Node> result = LuckPermsProvider.get().getPlayerAdapter(Player.class)
                .getPermissionData(player).queryPermission(permission);
        Node node = result.node();
        return result.result() == Tristate.TRUE && node != null ? node.getExpiry() : null;
    }
}
