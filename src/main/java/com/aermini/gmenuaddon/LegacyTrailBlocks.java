package com.aermini.gmenuaddon;

import com.aermini.gmenuaddon.nms.NmsVersion;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/** Legacy Bukkit has no collision-shape, watched-chunk, or targeted tile-update API. */
final class LegacyTrailBlocks {
    static final LegacyTrailBlocks INSTANCE = new LegacyTrailBlocks();

    private final boolean legacy;
    private final Constructor<?> position, box;
    private final Field minX, minY, minZ, maxX, maxY, maxZ, connection;
    private final Method worldHandle, playerHandle, stateAt, stateBlock, collision, chunkMap, watching;
    private final Method tileAt, tilePacket, send;

    private LegacyTrailBlocks() {
        NmsVersion version = NmsVersion.detect(Bukkit.getServer());
        legacy = version == NmsVersion.V1_8_R3;
        String tag = legacy ? "v1_8_R3" : "v1_12_R1";
        String nms = "net.minecraft.server." + tag + ".";
        String craft = "org.bukkit.craftbukkit." + tag + ".";
        try {
            Class<?> craftWorld = Class.forName(craft + "CraftWorld");
            Class<?> world = Class.forName(nms + "World");
            Class<?> pos = Class.forName(nms + "BlockPosition");
            Class<?> bounds = Class.forName(nms + "AxisAlignedBB");
            Class<?> block = Class.forName(nms + "Block");
            Class<?> state = Class.forName(nms + "IBlockData");
            Class<?> entity = Class.forName(nms + "Entity");
            Class<?> player = Class.forName(nms + "EntityPlayer");
            position = pos.getConstructor(int.class, int.class, int.class);
            box = bounds.getConstructor(double.class, double.class, double.class, double.class, double.class, double.class);
            minX = bounds.getField("a");
            minY = bounds.getField("b");
            minZ = bounds.getField("c");
            maxX = bounds.getField("d");
            maxY = bounds.getField("e");
            maxZ = bounds.getField("f");
            worldHandle = craftWorld.getMethod("getHandle");
            playerHandle = Class.forName(craft + "entity.CraftPlayer").getMethod("getHandle");
            chunkMap = Class.forName(nms + "WorldServer").getMethod("getPlayerChunkMap");
            watching = Class.forName(nms + "PlayerChunkMap").getMethod("a", player, int.class, int.class);
            stateAt = world.getMethod("getType", pos);
            stateBlock = state.getMethod("getBlock");
            collision = legacy ? block.getMethod("a", world, pos, state, bounds, List.class, entity)
                    : block.getMethod("a", state, world, pos, bounds, List.class, entity, boolean.class);
            tileAt = craftWorld.getMethod("getTileEntityAt", int.class, int.class, int.class);
            tilePacket = Class.forName(nms + "TileEntity").getMethod("getUpdatePacket");
            connection = player.getField("playerConnection");
            send = Class.forName(nms + "PlayerConnection").getMethod("sendPacket", Class.forName(nms + "Packet"));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot access block-trail compatibility methods for " + version, e);
        }
    }

    boolean fullCube(Block block) {
        Material material = block.getType();
        // In 1.8 freshly tilled soil collides as a cube. A moving or opened shulker box is
        // likewise not necessarily the shape of a single cube even when its base still is.
        if (!material.isSolid() || material == Material.SOIL || material == Material.SNOW) return false;
        int x = block.getX(), y = block.getY(), z = block.getZ();
        try {
            Object pos = position.newInstance(x, y, z);
            Object world = worldHandle.invoke(block.getWorld());
            Object state = stateAt.invoke(world, pos);
            Object nmsBlock = stateBlock.invoke(state);
            Object mask = box.newInstance((double) x, (double) y, (double) z, x + 1.0, y + 1.0, z + 1.0);
            List<Object> shapes = new ArrayList<>(1);
            if (legacy) collision.invoke(nmsBlock, world, pos, state, mask, shapes, null);
            else collision.invoke(nmsBlock, state, world, pos, mask, shapes, null, false);
            if (shapes.size() != 1) return false;
            Object shape = shapes.get(0);
            return minX.getDouble(shape) == x && minY.getDouble(shape) == y && minZ.getDouble(shape) == z
                    && maxX.getDouble(shape) == x + 1 && maxY.getDouble(shape) == y + 1 && maxZ.getDouble(shape) == z + 1;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot read block collision shape", e);
        }
    }

    boolean watching(Player viewer, World world, int chunkX, int chunkZ) {
        try {
            Object map = chunkMap.invoke(worldHandle.invoke(world));
            return (Boolean) watching.invoke(map, playerHandle.invoke(viewer), chunkX, chunkZ);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot check watched trail chunk", e);
        }
    }

    void restoreTile(Player viewer, Block block) {
        try {
            Object tile = tileAt.invoke(block.getWorld(), block.getX(), block.getY(), block.getZ());
            if (tile == null) return;
            Object packet = tilePacket.invoke(tile);
            if (packet != null) send.invoke(connection.get(playerHandle.invoke(viewer)), packet);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot restore block entity at " + block.getLocation(), e);
        }
    }
}
