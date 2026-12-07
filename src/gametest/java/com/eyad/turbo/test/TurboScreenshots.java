package com.eyad.turbo.test;

import com.eyad.turbo.config.Preset;
import com.eyad.turbo.config.TurboConfig;
import com.eyad.turbo.gui.TurboConfigScreen;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.gamerules.GameRules;

/**
 * Builds one scene (trees, flowers, a flock of sheep, armored mobs with enchantment glint and
 * trims, a burning zombie, dropped items, XP, a campfire and particles), then for Turbo off and
 * each preset measures the game's own FPS counter and saves a screenshot, in clear weather and in
 * rain, plus the settings screen. Run with the "Screenshots" workflow; it saves images and an
 * fps.txt and does not assert anything.
 */
public final class TurboScreenshots implements FabricClientGameTest {
    private static final String[] NAMES = {"1-off", "2-minimal", "3-optimized", "4-potato"};
    private static final Preset[] PRESETS = {null, Preset.MINIMAL, Preset.OPTIMIZED, Preset.POTATO};
    private static volatile boolean creatingWorld;

    static {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            if (creatingWorld && !server.isDedicatedServer()) prepareSpawn(server);
        });
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        List<String> fps = new ArrayList<>();
        try (TestSingleplayerContext world = createWorld(context)) {
            TestServerContext server = world.getServer();
            BlockPos spawn = server.computeOnServer(s -> s.overworld().getRespawnData().pos());
            int x = spawn.getX();
            int y = spawn.getY();
            int z = spawn.getZ();
            buildScene(server, x, y, z);
            context.getInput().resizeWindow(1280, 720);
            context.waitTicks(20);
            world.getClientWorld().waitForChunksRender();
            context.runOnClient(client -> {
                client.options.hideGui = true;
                client.options.fov().set(70);
                client.options.bobView().set(false);
                // Measure what the machine can draw, not the monitor's refresh rate.
                client.options.enableVsync().set(false);
                client.options.framerateLimit().set(260); // 260 = Unlimited
                // Nobody touches the keyboard during the run, so vanilla's AFK cap would drop to 30 FPS.
                client.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
            });
            context.waitTicks(40);

            shootAllModes(context, server, "clear", x, y, z, fps);

            server.runCommand("weather rain");
            context.waitTicks(120); // rain fades in over a few seconds
            shootAllModes(context, server, "rain", x, y, z, fps);
            server.runCommand("weather clear");

            setMode(context, Preset.POTATO);
            context.setScreen(() -> TurboConfigScreen.create(null));
            context.getInput().setCursorPos(1270, 710); // keep tooltips out of the shot
            context.waitTicks(10);
            context.takeScreenshot(TestScreenshotOptions.of("turbo-settings-screen").disableCounterPrefix());
            context.setScreen(() -> null);
        }
        try {
            Path out = FabricLoader.getInstance().getGameDir().resolve("screenshots/fps.txt");
            Files.createDirectories(out.getParent());
            Files.write(out, fps);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static void shootAllModes(ClientGameTestContext context, TestServerContext server, String weather,
                                      int x, int y, int z, List<String> fps) {
        for (int i = 0; i < NAMES.length; i++) {
            // Start every mode from an empty particle list, so nothing spawned under the
            // previous mode shows up in this one.
            setMode(context, PRESETS[i]);
            context.runOnClient(client -> client.particleEngine.clearParticles());
            double measured = measureFps(context, server, x, y, z);
            fps.add(String.format(Locale.ROOT, "%s-%s %.1f", weather, NAMES[i], measured));
            spawnParticles(server, x, y, z);
            context.waitTicks(2);
            context.takeScreenshot(TestScreenshotOptions.of("turbo-" + weather + "-" + NAMES[i]).disableCounterPrefix());
        }
        setMode(context, null);
    }

    /**
     * Reads Minecraft's own FPS counter (the one F3 shows) once a second while the scene keeps
     * producing particles, skipping the first 3 seconds, and averages the readings.
     */
    private static double measureFps(ClientGameTestContext context, TestServerContext server, int x, int y, int z) {
        double sum = 0;
        int samples = 0;
        long start = System.nanoTime();
        long nextSample = start + Duration.ofSeconds(3).toNanos();
        long end = start + Duration.ofSeconds(9).toNanos();
        int tick = 0;
        while (System.nanoTime() < end) {
            if (tick++ % 10 == 0) spawnParticles(server, x, y, z);
            context.waitTick();
            if (System.nanoTime() >= nextSample) {
                sum += context.computeOnClient(client -> client.getFps());
                samples++;
                nextSample += Duration.ofSeconds(1).toNanos();
            }
        }
        return samples == 0 ? 0 : sum / samples;
    }

    private static void spawnParticles(TestServerContext server, int x, int y, int z) {
        server.runCommand(particles("flame", x - 2.5, y + 1.2, z + 2.5, 80));
        server.runCommand(particles("crit", x + 2.5, y + 1.0, z + 3.5, 80));
        server.runCommand(particles("happy_villager", x + 0.5, y + 0.5, z + 5.5, 40));
        server.runCommand(particles("end_rod", x - 6.5, y + 2.0, z + 12.5, 60));
        server.runCommand(particles("cherry_leaves", x + 6.5, y + 4.0, z + 13.5, 60));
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
        server.runCommand(String.format(Locale.ROOT, "tp @p %d.5 %d %d.5 0 6", x, y, z - 4));

        // Trees and plants: a near ring, then a wood behind it.
        int[][] trees = {
                {-7, 8}, {7, 9}, {-11, 14}, {11, 15}, {-4, 17}, {4, 19}, {-15, 22}, {15, 23}, {0, 25},
                {-9, 27}, {9, 29}, {-18, 31}, {18, 32}, {-5, 34}, {5, 36}, {-13, 39}, {13, 40}, {0, 43},
                {-22, 44}, {22, 45}, {-8, 48}, {8, 50}, {-17, 53}, {17, 54}, {0, 58}};
        String[] kinds = {"fancy_oak", "oak", "birch", "oak", "fancy_oak"};
        for (int i = 0; i < trees.length; i++) {
            server.runCommand(String.format(Locale.ROOT, "place feature minecraft:%s %d %d %d",
                    kinds[i % kinds.length], x + trees[i][0], y, z + trees[i][1]));
        }
        int[][] plants = {{-4, 4}, {5, 5}, {0, 9}, {-8, 3}, {9, 3}, {-2, 13}, {3, 12}};
        for (int[] p : plants) {
            server.runCommand(String.format(Locale.ROOT, "place feature minecraft:flower_plain %d %d %d", x + p[0], y, z + p[1]));
            server.runCommand(String.format(Locale.ROOT, "place feature minecraft:patch_grass %d %d %d", x + p[0], y, z + p[1]));
        }
        // Keep the front of the scene clear for the props.
        server.runCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:air replace #minecraft:flowers",
                x - 4, y, z - 4, x + 4, y + 1, z + 6));
        server.runCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:air replace minecraft:short_grass",
                x - 4, y, z - 4, x + 4, y + 1, z + 6));
        server.runCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:air replace minecraft:tall_grass",
                x - 4, y, z - 4, x + 4, y + 2, z + 6));

        // A flock of sheep and a few cows spread over the field, near and far.
        Random random = new Random(7);
        String[] colors = {"0", "0", "0", "0", "14", "4", "11", "15"};
        for (int i = 0; i < 28; i++) {
            double sx = x - 20 + random.nextDouble() * 40;
            double sz = z + 8 + random.nextDouble() * 40;
            float yaw = random.nextFloat() * 360f;
            String mob = i % 5 == 4 ? "cow" : "sheep";
            String extra = mob.equals("sheep") ? ",Color:" + colors[i % colors.length] + "b" : "";
            server.runCommand(String.format(Locale.ROOT,
                    "summon %s %.1f %d %.1f {NoAI:1b,Silent:1b,PersistenceRequired:1b,Rotation:[%.0ff,0f]%s}",
                    mob, sx, y, sz, yaw, extra));
        }
        // Dropped items scattered across the field.
        String[] loot = {"diamond", "emerald", "iron_ingot", "gold_ingot", "apple", "bread", "oak_log", "wheat"};
        for (int i = 0; i < 24; i++) {
            double ix = x - 12 + random.nextDouble() * 24;
            double iz = z + 6 + random.nextDouble() * 26;
            server.runCommand(String.format(Locale.ROOT,
                    "summon item %.1f %d %.1f {PickupDelay:32767s,Age:-32768s,Item:{id:\"minecraft:%s\",count:%d}}",
                    ix, y, iz, loot[i % loot.length], 1 + random.nextInt(16)));
        }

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
                "summon experience_orb %d.5 %d.3 %d.5 {Value:17}", x + 1, y, z + 9));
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
        return String.format(Locale.ROOT, "particle minecraft:%s %.2f %.2f %.2f 0.6 0.7 0.6 0.02 %d force", type, x, y, z, count);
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
