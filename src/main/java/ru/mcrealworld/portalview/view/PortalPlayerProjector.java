package ru.mcrealworld.portalview.view;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.text.Component;
import org.bukkit.Axis;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.PlayerInventory;
import ru.mcrealworld.portalview.PortalViewPlugin;
import ru.mcrealworld.portalview.model.PortalFrame;
import ru.mcrealworld.portalview.model.PortalPair;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class PortalPlayerProjector {

    private final PortalViewPlugin plugin;
    // Ключ: UUID смотрящего -> (UUID целевого игрока по ту сторону -> сущность Mannequin)
    private final Map<UUID, Map<UUID, Mannequin>> activeProjections = new ConcurrentHashMap<>();

    public PortalPlayerProjector(PortalViewPlugin plugin) {
        this.plugin = plugin;
    }

    public void updateProjections(Player viewer, PortalPair pair, boolean viewerInNether, int renderSign) {
        if (!plugin.getPluginConfig().isShowPlayersThroughPortal()) {
            clearForViewer(viewer);
            return;
        }

        PortalFrame srcFrame = viewerInNether ? pair.getNetherFrame() : pair.getOverworldFrame();
        PortalFrame dstFrame = viewerInNether ? pair.getOverworldFrame() : pair.getNetherFrame();

        World srcWorld = srcFrame.getWorld();
        World dstWorld = dstFrame.getWorld();
        if (srcWorld == null || dstWorld == null) {
            clearForViewer(viewer);
            return;
        }

        Location dstCenter = dstFrame.getCenter();
        if (dstCenter == null) {
            clearForViewer(viewer);
            return;
        }

        int depth = plugin.getPluginConfig().getDepth();
        int pad = plugin.getPluginConfig().getPadding();
        double maxSearchDistSq = (depth + pad + 2) * (depth + pad + 2);

        Map<UUID, Mannequin> viewerMap = activeProjections.computeIfAbsent(viewer.getUniqueId(), k -> new HashMap<>());
        Set<UUID> seenTargets = new HashSet<>();

        for (Player target : dstWorld.getPlayers()) {
            if (target.getUniqueId().equals(viewer.getUniqueId())) continue;
            Location tLoc = target.getLocation();
            if (tLoc.distanceSquared(dstCenter) > maxSearchDistSq) continue;

            Location projectedLoc = mapLocationAcrossPortals(tLoc, dstFrame, srcFrame, srcWorld, renderSign);
            if (projectedLoc == null) continue;

            // Проверяем, попадает ли позиция ног или головы проецируемого игрока в конус обзора сквозь рамку
            double planeCoord = (srcFrame.axis() == Axis.X) ? (srcFrame.minZ() + 0.5) : (srcFrame.minX() + 0.5);
            Location viewerEye = viewer.getEyeLocation();
            boolean feetVisible = plugin.getRenderer().isVisibleThroughOpening(
                    viewerEye, srcFrame, planeCoord, projectedLoc.getX(), projectedLoc.getY() + 0.2, projectedLoc.getZ()
            );
            boolean headVisible = plugin.getRenderer().isVisibleThroughOpening(
                    viewerEye, srcFrame, planeCoord, projectedLoc.getX(), projectedLoc.getY() + 1.6, projectedLoc.getZ()
            );

            if (!feetVisible && !headVisible) continue;

            UUID targetId = target.getUniqueId();
            seenTargets.add(targetId);

            Mannequin mannequin = viewerMap.get(targetId);
            if (mannequin == null || !mannequin.isValid() || mannequin.getWorld() != srcWorld) {
                if (mannequin != null && mannequin.isValid()) {
                    mannequin.remove();
                }
                mannequin = spawnProjection(viewer, target, projectedLoc);
                if (mannequin != null) {
                    viewerMap.put(targetId, mannequin);
                }
            } else {
                mannequin.teleport(projectedLoc);
                mannequin.setRotation(projectedLoc.getYaw(), projectedLoc.getPitch());
                mannequin.setBodyYaw(projectedLoc.getYaw());
                syncAppearance(mannequin, target);
            }
        }

        // Удаляем проекции игроков, которые ушли от портала или вышли из мира
        Iterator<Map.Entry<UUID, Mannequin>> it = viewerMap.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Mannequin> entry = it.next();
            if (!seenTargets.contains(entry.getKey())) {
                if (entry.getValue().isValid()) {
                    entry.getValue().remove();
                }
                it.remove();
            }
        }
    }
    private Location mapLocationAcrossPortals(
            Location tLoc,
            PortalFrame dstFrame,
            PortalFrame srcFrame,
            World srcWorld,
            int renderSign
    ) {
        // Определяем локальные координаты (w = вдоль ширины, h = по высоте, d = глубина от плоскости рамки)
        double dstPlane = (dstFrame.axis() == Axis.X) ? (dstFrame.minZ() + 0.5) : (dstFrame.minX() + 0.5);
        double wOffset, dSigned;

        if (dstFrame.axis() == Axis.X) {
            wOffset = tLoc.getX() - dstFrame.minX();
            dSigned = tLoc.getZ() - dstPlane;
        } else {
            wOffset = tLoc.getZ() - dstFrame.minZ();
            dSigned = tLoc.getX() - dstPlane;
        }

        double depthAbs = Math.abs(dSigned);
        int maxDepth = plugin.getPluginConfig().getDepth();
        if (depthAbs < 0.1 || depthAbs > maxDepth) {
            return null;
        }

        double hOffset = tLoc.getY() - dstFrame.minY();

        // Переводим в мировые координаты по ту сторону srcFrame (в направлении renderSign)
        double srcPlane = (srcFrame.axis() == Axis.X) ? (srcFrame.minZ() + 0.5) : (srcFrame.minX() + 0.5);
        double outX, outY, outZ;
        outY = srcFrame.minY() + hOffset;

        if (srcFrame.axis() == Axis.X) {
            outX = srcFrame.minX() + wOffset;
            outZ = srcPlane + (depthAbs * renderSign);
        } else {
            outX = srcPlane + (depthAbs * renderSign);
            outZ = srcFrame.minZ() + wOffset;
        }

        // Переводим вектор взгляда target в локальные координаты (forward = от рамки к игроку, right = вдоль ширины)
        double rad = Math.toRadians(tLoc.getYaw());
        double vx = -Math.sin(rad);
        double vz = Math.cos(rad);

        int dstSideSign = dSigned >= 0 ? 1 : -1;
        double forward, right;
        if (dstFrame.axis() == Axis.X) {
            right = vx;
            forward = vz * dstSideSign;
        } else {
            right = vz;
            forward = vx * dstSideSign;
        }

        // Инвертируем forward, чтобы взгляд на свою рамку превращался во взгляд из глубины на зрителя
        double outForward = forward;
        double outRight = -right;

        double outVx, outVz;
        if (srcFrame.axis() == Axis.X) {
            outVx = outRight;
            outVz = outForward * renderSign;
        } else {
            outVx = outForward * renderSign;
            outVz = outRight;
        }

        float yaw = (float) Math.toDegrees(Math.atan2(-outVx, outVz));
        return new Location(srcWorld, outX, outY, outZ, yaw, tLoc.getPitch());
    }

    private Mannequin spawnProjection(Player viewer, Player target, Location loc) {
        World world = loc.getWorld();
        if (world == null) return null;

        return world.spawn(loc, Mannequin.class, m -> {
            m.setVisibleByDefault(false);
            m.setGravity(false);
            m.setInvulnerable(true);
            m.setCollidable(false);
            m.setSilent(true);
            m.setImmovable(false); // Важно! При true клиент замораживает поворот головы и тела манекена
            m.setDescription(null);
            m.setCustomNameVisible(true);
            m.customName(Component.text(target.getName()));
            var profile = target.getPlayerProfile();
            var builder = ResolvableProfile.resolvableProfile()
                    .name(target.getName())
                    .uuid(target.getUniqueId());
            for (var prop : profile.getProperties()) {
                if ("textures".equals(prop.getName())) {
                    builder.addProperty(prop);
                }
            }
            m.setProfile(builder.build());
            m.setRotation(loc.getYaw(), loc.getPitch());
            m.setBodyYaw(loc.getYaw());
            syncAppearance(m, target);
            viewer.showEntity(plugin, m);
        });
    }

    private void syncAppearance(Mannequin mannequin, Player target) {
        EntityEquipment mEq = mannequin.getEquipment();
        PlayerInventory tInv = target.getInventory();
        mEq.setHelmet(tInv.getHelmet());
        mEq.setChestplate(tInv.getChestplate());
        mEq.setLeggings(tInv.getLeggings());
        mEq.setBoots(tInv.getBoots());
        mEq.setItemInMainHand(tInv.getItemInMainHand());
        mEq.setItemInOffHand(tInv.getItemInOffHand());

        Pose targetPose = target.getPose();
        if (targetPose == Pose.SNEAKING || targetPose == Pose.STANDING || targetPose == Pose.SWIMMING) {
            mannequin.setPose(targetPose);
        } else {
            mannequin.setPose(Pose.STANDING);
        }
    }

    public void clearForViewer(Player viewer) {
        Map<UUID, Mannequin> map = activeProjections.remove(viewer.getUniqueId());
        if (map == null) return;
        for (Mannequin m : map.values()) {
            if (m.isValid()) {
                m.remove();
            }
        }
    }

    public void clearAll() {
        for (Map<UUID, Mannequin> map : activeProjections.values()) {
            for (Mannequin m : map.values()) {
                if (m.isValid()) {
                    m.remove();
                }
            }
        }
        activeProjections.clear();
    }
}
