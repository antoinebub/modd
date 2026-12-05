package com.girlmod;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.server.command.CommandManager;

/** /garderobe (/wardrobe) et /perso (/customize) */
public final class WardrobeCommand {
    public static void init() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            var wardrobe = dispatcher.register(CommandManager.literal("garderobe").executes(ctx -> {
                Wardrobe.open(ctx.getSource().getPlayerOrThrow());
                return 1;
            }));
            dispatcher.register(CommandManager.literal("wardrobe").redirect(wardrobe));
            var perso = dispatcher.register(CommandManager.literal("perso").executes(ctx -> {
                CustomizeMenu.open(ctx.getSource().getPlayerOrThrow());
                return 1;
            }));
            dispatcher.register(CommandManager.literal("customize").redirect(perso));
            dispatcher.register(CommandManager.literal("couple").executes(ctx -> {
                net.minecraft.server.network.ServerPlayerEntity p = ctx.getSource().getPlayerOrThrow();
                String partner = p.getAttachedOrElse(ModAttachments.PARTNER, "");
                if (partner.isEmpty()) { ctx.getSource().sendFeedback(() -> net.minecraft.text.Text.literal("Tu n'es pas en couple pour l'instant."), false); return 1; }
                for (net.minecraft.server.world.ServerWorld w : ctx.getSource().getServer().getWorlds()) {
                    var e = w.getEntity(java.util.UUID.fromString(partner));
                    if (e instanceof net.minecraft.entity.passive.VillagerEntity pv && pv.getAttached(ModAttachments.SUITOR) != null) {
                        Suitor s = pv.getAttached(ModAttachments.SUITOR);
                        long d = RomanceManager.day(w);
                        int hearts = Math.max(0, Math.min(5, s.affection / 20));
                        String[] lines = {
                            "=== Votre couple ===",
                            s.name + " (" + Personas.LABELS[s.persona] + ") - " + (s.stage == Suitor.MARRIED ? "marié" : "en couple") + " depuis " + (d - s.stageDay) + " jour(s) dans cette étape",
                            "Amour : " + "♥".repeat(hearts) + "♡".repeat(5 - hearts) + " (" + s.affection + "/100)",
                            "Humeur : " + (s.mood > 0 ? "fâché (excuse-toi, câlin ou cadeau)" : "tout va bien"),
                            "Activités faites aujourd'hui : " + (s.actDay == d ? Integer.bitCount(s.acts & ~(RomanceManager.DISPUTE | RomanceManager.PROTECT | RomanceManager.ANNIV | RomanceManager.DECAY)) : 0) + "  |  Enfants : " + p.getAttachedOrElse(ModAttachments.KIDS, 0)
                        };
                        for (String l : lines) ctx.getSource().sendFeedback(() -> net.minecraft.text.Text.literal(l), false);
                        return 1;
                    }
                }
                ctx.getSource().sendFeedback(() -> net.minecraft.text.Text.literal("Ton conjoint est loin d'ici."), false);
                return 1;
            }));
            dispatcher.register(CommandManager.literal("girlmod").executes(ctx -> {
                String[] lines = {
                    "=== Girl Mod : aide ===",
                    "/perso : menu de personnalisation (taille, aura, coiffures)  |  /garderobe : 9 slots de vêtements en plus",
                    "Maj + clic droit sur un villageois : lui parler, offrir un cadeau, flirter... (la romance)",
                    "/amour : ton conjoint et tes enfants  |  /couple : le journal de ton couple  |  /amour libre : te libérer si tu es bloquée",
                    "/cycle : règles et grossesse  |  /malus off : désactiver tous les maluses",
                    "/vent : direction et force du vent  |  /tissus off : couper le tissu animé  |  /tissus calibrer <dy> : régler la hauteur",
                    "/pnj calibrer <dy> : régler la hauteur des PNJ  |  /pnj villageois : villageois classiques  |  /pnj animé : garçons d'animé"
                };
                for (String l : lines) ctx.getSource().sendFeedback(() -> net.minecraft.text.Text.literal(l), false);
                return 1;
            }));
        });
    }
}
