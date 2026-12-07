package com.eyad.turbo.test;

import com.eyad.turbo.config.Preset;
import com.eyad.turbo.config.TurboConfig;
import com.eyad.turbo.gui.TurboConfigScreen;
import java.time.Duration;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.gamerules.GameRules;

/**
 * Builds one scene (armored mobs with enchantment glint and trims, a burning named zombie,
 * dropped items, XP, a campfire and particles) and saves it with Turbo off and on each preset,
 * in clear weather and in rain, plus the settings screen. Run with the "Screenshots" workflow;
 * it saves images and does not assert anything.
 */
public final class TurboScreenshots implements FabricClientGameTest {
    private static volatile boolean creatingWorld;

    static {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            if (creatingWorld && !server.isDedicatedServer()) prepareSpawn(server);
        });
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = createWorld(context)) {
            TestServerContext server = world.getServer();
            BlockPos spawn = server.computeOnServer(s -> s.overworld().getRespawnData().pos());
            int x = spawn.getX();
            int y = spawn.getY();
            int z = spawn.getZ();
            buildScene(server, x, y, z);
            context.getInput().resizeWindow(1280, 720);
            world.getClientWorld().waitForChunksRender();
            context.runOnClient(client -> {
                client.options.hideGui = true;
                client.options.fov().set(70);
                client.options.bobView().set(false);
            });
            context.waitTicks(40);

            shootAllModes(context, server, "clear", x, y, z);

            server.runCommand("weather rain");
            context.waitTicks(120); // rain fades in over a few seconds
            shootAllModes(context, server, "rain", x, y, z);
            server.runCommand("weather clear");

            setMode(context, Preset.POTATO);
            context.setScreen(() -> TurboConfigScreen.create(null));
            context.getInput().setCursorPos(1270, 710); // keep tooltips out of the shot
            context.waitTicks(10);
            context.takeScreenshot(TestScreenshotOptions.of("turbo-settings-screen").disableCounterPrefix());
            context.setScreen(() -> null);
        }
    }

    private static void shootAllModes(ClientGameTestContext context, TestServerContext server, String weather,
                                      int x, int y, int z) {
        String[] names = {"1-off", "2-minimal", "3-optimized", "4-potato"};
        Preset[] presets = {null, Preset.MINIMAL, Preset.OPTIMIZED, Preset.POTATO};
        for (int i = 0; i < names.length; i++) {
            // Start every mode from an empty particle list, so nothing spawned under the
            // previous mode shows up in this one, and give the campfire the same time to smoke.
            setMode(context, presets[i]);
            context.runOnClient(client -> client.particleEngine.clearParticles());
            context.waitTicks(40);
            server.runCommand(particles("flame", x - 1.5, y + 1.2, z + 2.5, 60));
            server.runCommand(particles("crit", x + 2.5, y + 1.0, z + 3.5, 60));
            server.runCommand(particles("happy_villager", x + 0.5, y + 0.5, z + 5.5, 30));
            context.waitTicks(2);
            context.takeScreenshot(TestScreenshotOptions.of("turbo-" + weather + "-" + names[i]).disableCounterPrefix());
        }
        setMode(context, null);
    }

    /** null turns Turbo off completely (its master switch); a preset turns it on with that preset. */
    private static void setMode(ClientGameTestContext context, Preset preset) {
        context.runOnClient(client -> {
            TurboConfig config = TurboConfig.get();
            if (preset == null) {
                config.masterEnable = false;
            } else {
                preset.applyTo(config);
                config.masterEnable = true;
            }
        });
    }

    private static void buildScene(TestServerContext server, int x, int y, int z) {
        server.runCommand("gamemode creative @a");
        server.runCommand("time set 6000");
        server.runCommand("weather clear");
        server.runCommand(String.format(Locale.ROOT, "tp @p %d.5 %d %d.5 0 14", x, y, z - 2));

        server.runCommand(String.format(Locale.ROOT,
                "summon armor_stand %d.5 %d %d.5 {Rotation:[180f,0f],ShowArms:1b,Tags:[\"turbo_stand\"]}", x - 2, y, z + 2));
        armor(server, "@e[tag=turbo_stand]", "diamond", "gold", "sentry");
        server.runCommand("item replace entity @e[tag=turbo_stand] weapon.mainhand with minecraft:diamond_sword[enchantments={sharpness:5}]");
        server.runCommand("item replace entity @e[tag=turbo_stand] weapon.offhand with "
                + "minecraft:shield[base_color=white,banner_patterns=[{pattern:\"creeper\",color:\"green\"},{pattern:\"border\",color:\"black\"}]]");

        server.runCommand(String.format(Locale.ROOT,
                "summon zombie %d.5 %d %d.5 {NoAI:1b,Invulnerable:1b,PersistenceRequired:1b,Silent:1b,Rotation:[180f,0f],"
                        + "CustomName:\"Zombie\",CustomNameVisible:1b,Fire:32000s,Tags:[\"turbo_zombie\"]}", x + 2, y, z + 3));
        armor(server, "@e[tag=turbo_zombie]", "iron", "redstone", "coast");

        server.runCommand(String.format(Locale.ROOT,
                "summon item %d.2 %d %d.5 {PickupDelay:32767s,Age:-32768s,Item:{id:\"minecraft:diamond_sword\",count:1,"
                        + "components:{\"minecraft:enchantments\":{\"minecraft:sharpness\":5}}}}", x - 1, y, z + 1));
        server.runCommand(String.format(Locale.ROOT,
                "summon item %d.8 %d %d.2 {PickupDelay:32767s,Age:-32768s,Item:{id:\"minecraft:golden_apple\",count:12}}", x, y, z + 1));
        server.runCommand(String.format(Locale.ROOT,
                "summon experience_orb %d.5 %d.3 %d.5 {Value:17}", x + 1, y, z + 8));
        server.runCommand(String.format(Locale.ROOT, "setblock %d %d %d minecraft:campfire", x, y, z + 5));
    }

    private static void armor(TestServerContext server, String target, String material, String trim, String pattern) {
        String[][] pieces = {{"head", "helmet"}, {"chest", "chestplate"}, {"legs", "leggings"}, {"feet", "boots"}};
        for (String[] piece : pieces) {
            server.runCommand("item replace entity " + target + " armor." + piece[0] + " with minecraft:" + material + "_" + piece[1]
                    + "[enchantments={protection:4},trim={material:\"" + trim + "\",pattern:\"" + pattern + "\"}]");
        }
    }

    private static String particles(String type, double x, double y, double z, int count) {
        return String.format(Locale.ROOT, "particle minecraft:%s %.2f %.2f %.2f 0.5 0.6 0.5 0.02 %d force", type, x, y, z, count);
    }

    private static TestSingleplayerContext createWorld(ClientGameTestContext context) {
        creatingWorld = true;
        try {
            return context.worldBuilder()
                    .adjustSettings(settings -> settings.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, null))
                    .create();
        } finally {
            creatingWorld = false;
        }
    }

    /**
     * On slow CI runners the spawn chunks never finish inside the gametest's world-load timeout,
     * because test ticks share the server's task budget. Load them up front with the same ticket
     * and radius vanilla uses for a joining player.
     */
    private static void prepareSpawn(MinecraftServer server) {
        var level = server.overworld();
        var spawn = new ChunkPos(level.getRespawnData().pos());
        var loaded = level.getChunkSource().addTicketAndLoadWithRadius(TicketType.PLAYER_SPAWN, spawn, 3);
        long deadline = System.nanoTime() + Duration.ofSeconds(120).toNanos();
        server.managedBlock(() -> loaded.isDone() || System.nanoTime() >= deadline);
        if (!loaded.isDone()) throw new AssertionError("Timed out loading the spawn chunks around " + spawn);
        if (!(loaded.join() instanceof ChunkResult<?> result) || !result.isSuccess()) {
            throw new AssertionError("Minecraft failed to load the spawn chunks around " + spawn);
        }
    }
}
