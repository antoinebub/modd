package com.girlmod;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import org.joml.Quaternionf;

import java.util.*;

/**
 * PNJ GARÇONS STYLE ANIMÉ : chaque prétendant (villageois adulte) est rendu par un petit personnage fait de 6 pièces 3D
 * (tête, torse, 2 bras, 2 jambes) avec un skin d'animé (24 garçons : 8 personnalités × 3 variantes).
 * Les pièces sont des entités d'affichage "item_display" qui chevauchent le villageois, rendu invisible : il garde toute la logique
 * (romance, noms, déplacements). Animation côté serveur : marche, balancement des bras, respiration, regard vers la joueuse.
 * Fonctionne avec un Minecraft normal. Toute erreur désactive le rendu au lieu de planter.
 */
public final class NpcRigManager {
    private NpcRigManager() {}

    /** Réglage vertical global (/pnj calibrer <dy>). */
    public static double NPC_DY = 0.0;
    private static boolean ANIME = true;
    private static final Map<UUID, Rig> RIGS = new HashMap<>();
    private static boolean broken = false;
    private static final Random RNG = new Random();
    private static final double LYING_Y = 0.25;   // hauteur du dos quand il dort

    private static final String[] PARTS = {"head", "body", "rarm", "larm", "rleg", "lleg"};
    // joint (pixels depuis les pieds) : x, y, z
    private static final double[][] JOINT = {{0, 24, 0}, {0, 12, 0}, {-6, 22, 0}, {6, 22, 0}, {-2, 12, 0}, {2, 12, 0}};

    private static final class Rig {
        String skin; double s;
        Entity[] e = new Entity[6]; String[] last = new String[6];
        double lx, lz, phase, amp, rigYaw, headRel, headPitch;
        long seen, waveUntil, lastWave = -100000, nextBlink, blinkUntil, shiftNext, shiftStart; double shiftDir; boolean closed;
        ServerWorld world; boolean init;
    }

    private static String skinFor(VillagerEntity v, Suitor st) {
        int variant = (int) Math.floorMod(v.getUuid().getMostSignificantBits(), 3L);
        return "boy_" + Math.floorMod(st.persona, 8) + "_" + variant;
    }

    private static void spawn(MinecraftServer server, ServerWorld w, VillagerEntity v, Rig r) {
        for (int i = 0; i < 6; i++) {
            Entity e = EntityType.ITEM_DISPLAY.create(w, SpawnReason.COMMAND);
            if (e == null) continue;
            e.setPosition(v.getX(), v.getY(), v.getZ());
            e.addCommandTag(ClothManager.TAG);
            ClothManager.LIVE.add(e.getUuid());
            w.spawnEntity(e);
            e.startRiding(v, true, false);
            r.e[i] = e;
            ClothManager.run(server, "data merge entity " + e.getUuid() + " {item:{id:\"minecraft:paper\",count:1,components:{\"minecraft:item_model\":\"girlmod:npc/"
                    + r.skin + "_" + PARTS[i] + "\"}},item_display:\"none\",billboard:\"fixed\",view_range:0.7f,shadow_radius:0f,interpolation_duration:2}");
        }
    }

    /** Change le modèle de la tête : yeux ouverts ou fermés (clignement, sommeil). */
    private static void setEyes(MinecraftServer server, Rig r, boolean closed) {
        if (r.e[0] == null) return;
        r.closed = closed;
        ClothManager.run(server, "data merge entity " + r.e[0].getUuid() + " {item:{id:\"minecraft:paper\",count:1,components:{\"minecraft:item_model\":\"girlmod:npc/"
                + r.skin + (closed ? "_blink" : "") + "_head\"}}}");
    }

    private static void despawn(UUID id) {
        Rig r = RIGS.remove(id);
        if (r == null) return;
        for (Entity e : r.e) if (e != null) { ClothManager.LIVE.remove(e.getUuid()); e.discard(); }
    }

    private static double wrap(double a) { while (a > 180) a -= 360; while (a < -180) a += 360; return a; }

    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!ANIME || broken) return;
            long t = server.getTicks();
            if (t % 2 != 0) return;
            try {
                for (ServerWorld w : server.getWorlds()) {
                    for (ServerPlayerEntity p : w.getPlayers()) {
                        List<VillagerEntity> near = w.getEntitiesByType(EntityType.VILLAGER, p.getBoundingBox().expand(40), vv -> vv.isAlive());
                        for (VillagerEntity v : near) {
                            Suitor st = RomanceManager.ensure(v);
                            if (st == null || st.stage == Suitor.CHILD) continue;
                            Rig r = RIGS.get(v.getUuid());
                            if (r != null && (r.world != w || r.e[0] == null || r.e[0].isRemoved())) { despawn(v.getUuid()); r = null; }
                            if (r == null) {
                                r = new Rig(); r.skin = skinFor(v, st); r.world = w;
                                r.s = 0.94 + 0.05 * ((v.getUuid().getLeastSignificantBits() >>> 3 & 7) / 7.0);
                                r.lx = v.getX(); r.lz = v.getZ(); r.rigYaw = v.getBodyYaw();
                                r.nextBlink = t + 30 + RNG.nextInt(60); r.shiftNext = t + 100 + RNG.nextInt(200);
                                v.setInvisible(true);
                                spawn(server, w, v, r);
                                RIGS.put(v.getUuid(), r);
                            }
                            r.seen = t;
                            animate(server, w, p, v, st, r, t);
                        }
                    }
                }
                for (UUID id : new ArrayList<>(RIGS.keySet())) if (t - RIGS.get(id).seen > 40) despawn(id);   // plus aucune joueuse à proximité
            } catch (Throwable ex) {
                System.err.println("[girlmod] rendu des PNJ désactivé : " + ex);
                broken = true;
                for (UUID id : new ArrayList<>(RIGS.keySet())) despawn(id);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> { for (UUID id : new ArrayList<>(RIGS.keySet())) despawn(id); });

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            dispatcher.register(CommandManager.literal("pnj")
                .then(CommandManager.literal("calibrer").then(CommandManager.argument("dy", DoubleArgumentType.doubleArg(-2.0, 2.0)).executes(ctx -> {
                    NPC_DY = DoubleArgumentType.getDouble(ctx, "dy");
                    ctx.getSource().sendFeedback(() -> Text.literal("Décalage vertical des PNJ : " + NPC_DY + " (s'ils flottent trop haut, mets une valeur négative)."), false);
                    return 1;
                })))
                .then(CommandManager.literal("animé").executes(ctx -> { ANIME = true; broken = false; ctx.getSource().sendFeedback(() -> Text.literal("PNJ style animé activés."), false); return 1; }))
                .then(CommandManager.literal("villageois").executes(ctx -> {
                    ANIME = false;
                    for (UUID id : new ArrayList<>(RIGS.keySet())) despawn(id);
                    for (ServerWorld w : ctx.getSource().getServer().getWorlds())
                        for (VillagerEntity v : w.getEntitiesByType(EntityType.VILLAGER, e -> true)) v.setInvisible(false);
                    ctx.getSource().sendFeedback(() -> Text.literal("PNJ redevenus des villageois classiques."), false);
                    return 1;
                }))));
    }

    private static void animate(MinecraftServer server, ServerWorld w, ServerPlayerEntity p, VillagerEntity v, Suitor st, Rig r, long t) {
        double vx = (v.getX() - r.lx) / 2.0, vz = (v.getZ() - r.lz) / 2.0;
        r.lx = v.getX(); r.lz = v.getZ();
        double speed = Math.sqrt(vx * vx + vz * vz);
        boolean walking = speed > 0.01;
        boolean sleeping = v.isSleeping();
        if (walking) { r.phase += speed * 14.0 * 2.0; r.amp += (Math.min(0.9, speed * 7.0) - r.amp) * 0.5; } else r.amp *= 0.6;

        // clignement des yeux (yeux fermés en permanence quand il dort)
        if (!sleeping && !r.closed && t >= r.nextBlink && t >= r.blinkUntil) { r.blinkUntil = t + 4; r.nextBlink = t + 60 + RNG.nextInt(100); }
        boolean wantClosed = sleeping || t < r.blinkUntil;
        if (wantClosed != r.closed) setEyes(server, r, wantClosed);

        // regard vers la joueuse la plus proche
        double dx = p.getX() - v.getX(), dz = p.getZ() - v.getZ(), dist = Math.sqrt(dx * dx + dz * dz);
        double bodyYaw = v.getBodyYaw();
        double yawToP = Math.toDegrees(Math.atan2(-dx, dz));
        double targetRigYaw = bodyYaw;
        if (!walking && !sleeping && dist < 6 && st.stage >= Suitor.FRIEND) targetRigYaw = yawToP;      // il se tourne vers toi
        r.rigYaw += wrap(targetRigYaw - r.rigYaw) * 0.25;
        double targetHeadRel = 0, targetPitch = 0;
        if (dist < 9 && !sleeping) {
            targetHeadRel = Math.max(-60, Math.min(60, wrap(yawToP - r.rigYaw)));
            double dy = (p.getY() + 1.62) - (v.getY() + 1.62 * r.s);
            targetPitch = Math.max(-35, Math.min(35, Math.toDegrees(Math.atan2(-dy, Math.max(0.5, dist)))));
        }
        r.headRel += (targetHeadRel - r.headRel) * 0.3;
        r.headPitch += (targetPitch - r.headPitch) * 0.3;

        double yawRad = Math.toRadians(r.rigYaw);
        double c = Math.cos(-yawRad), sn = Math.sin(-yawRad);
        double H = v.getHeight();

        // salut de la main quand il te remarque (au plus une fois par minute)
        if (!walking && !sleeping && dist < 7 && st.stage >= Suitor.FRIEND && t - r.lastWave > 1200) { r.lastWave = t; r.waveUntil = t + 70; }
        boolean waving = t < r.waveUntil;

        // petits mouvements de vie : respiration, déhanché au repos, torsion du torse en marchant
        double breathe = Math.sin(t * 0.09) * 0.03;
        double breathScale = 1.0 + 0.012 * Math.sin(t * 0.09);
        if (!walking && !sleeping && t >= r.shiftNext) { r.shiftStart = t; r.shiftDir = RNG.nextBoolean() ? 1 : -1; r.shiftNext = t + 160 + RNG.nextInt(260); }
        double sp = (t - r.shiftStart) / 40.0;
        double sway = (!walking && !sleeping && sp >= 0 && sp <= 1) ? r.shiftDir * 0.04 * Math.sin(Math.PI * sp) : 0;
        double swing = r.amp * Math.sin(r.phase);
        double twist = 0.10 * swing;
        double bob = walking ? Math.abs(Math.sin(r.phase)) * 0.015 : 0;
        double hipB = 12.0 / 16.0 * r.s;

        for (int i = 0; i < 6; i++) {
            double jx = JOINT[i][0] / 16.0 * r.s, jy = JOINT[i][1] / 16.0 * r.s, jz = JOINT[i][2] / 16.0 * r.s;
            double lx = jx, ly = jy, lz = jz;
            if (sleeping) { lx = jx; ly = LYING_Y + jz; lz = -(jy - hipB); }      // couché sur le dos, la tête vers l'arrière
            double tx = lx * c + lz * sn, tz = -lx * sn + lz * c;
            double ty = ly - H + NPC_DY + (sleeping ? 0 : bob);
            Quaternionf q = new Quaternionf().rotationY((float) -yawRad);
            if (sleeping) q.rotateX((float) (-Math.PI / 2));
            switch (i) {
                case 0 -> { if (!sleeping) q = new Quaternionf().rotationY((float) (-Math.toRadians(r.rigYaw + r.headRel - Math.toDegrees(0.7 * twist)))).rotateX((float) Math.toRadians(r.headPitch)).rotateZ((float) (sway * 0.6)); }
                case 1 -> { if (!sleeping) q.rotateY((float) twist).rotateZ((float) sway); }
                case 2 -> { if (!sleeping) q = waving ? new Quaternionf().rotationY((float) -yawRad).rotateX((float) (-2.6 + 0.3 * Math.sin(t * 0.7))).rotateZ(-0.15f)
                                                       : new Quaternionf().rotationY((float) -yawRad).rotateX((float) (0.8 * swing + breathe)).rotateZ((float) (-0.05 + sway * 0.5)); }
                case 3 -> { if (!sleeping) q = new Quaternionf().rotationY((float) -yawRad).rotateX((float) (-0.8 * swing + breathe)).rotateZ((float) (0.05 + sway * 0.5)); }
                case 4 -> { if (!sleeping) q = new Quaternionf().rotationY((float) -yawRad).rotateX((float) (-swing)); }
                default -> { if (!sleeping) q = new Quaternionf().rotationY((float) -yawRad).rotateX((float) swing); }
            }
            double sx = r.s, sy = i == 1 ? r.s * breathScale : r.s;
            String cmd = String.format(Locale.ROOT,
                    "data merge entity %s {transformation:{translation:[%.4ff,%.4ff,%.4ff],left_rotation:[%.5ff,%.5ff,%.5ff,%.5ff],scale:[%.4ff,%.4ff,%.4ff],right_rotation:[0.0f,0.0f,0.0f,1.0f]},start_interpolation:0,interpolation_duration:2}",
                    r.e[i] == null ? new UUID(0, 0) : r.e[i].getUuid(), tx, ty, tz, q.x, q.y, q.z, q.w, sx, sy, sx);
            if (r.e[i] != null && !cmd.equals(r.last[i])) { r.last[i] = cmd; ClothManager.run(server, cmd); }
        }
    }
}
