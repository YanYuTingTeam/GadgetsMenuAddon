package com.aermini.gmenuaddon;

import java.util.concurrent.CompletableFuture;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.data.DataMutateResult;
import net.luckperms.api.model.data.NodeMap;
import net.luckperms.api.model.user.User;
import net.luckperms.api.model.user.UserManager;
import net.luckperms.api.node.NodeEqualityPredicate;
import net.luckperms.api.node.types.PermissionNode;
import net.luckperms.api.util.Tristate;
import org.bukkit.entity.Player;

/** The built-in LP grant command assigns a permanent, unscoped permission to an online user. */
final class LuckPermsPurchase {
    private LuckPermsPurchase() {}

    // Null means that no effective grant was made. Only storage I/O continues after this call.
    static CompletableFuture<Void> grant(Player player, String permission) {
        UserManager manager = LuckPermsProvider.get().getUserManager();
        User user = manager.getUser(player.getUniqueId());
        if (user == null) return null;
        PermissionNode node = PermissionNode.builder(permission).build();
        NodeMap data = user.data();
        Tristate previous = data.contains(node, NodeEqualityPredicate.IGNORE_VALUE);
        DataMutateResult changed = data.add(node);
        user.getCachedData().invalidate();
        if (!player.hasPermission(permission)) {
            if (changed.wasSuccessful()) {
                data.remove(node);
                if (previous == Tristate.FALSE) data.add(node.toBuilder().value(false).build());
                user.getCachedData().invalidate();
            }
            return null;
        }
        return manager.saveUser(user);
    }
}
