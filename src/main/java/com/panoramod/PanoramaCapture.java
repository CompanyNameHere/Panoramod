package com.panoramod;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

public final class PanoramaCapture {
    private static final Logger LOG = LoggerFactory.getLogger("panoramod");

    // ---- Defaults & limits ---------------------------------------------------------------------
    public static final int DEFAULT_FACE_SIZE = 1024;
    public static final int MIN_FACE_SIZE = 256;
    public static final int MAX_FACE_SIZE = 4096;
    // Defaults are tuned for the worst common case: Iris shaders + Distant Horizons. Stock vanilla
    // converges in a handful of frames; DH's chunk LOD streamer and Iris's temporal-history buffers
    // need many more to stabilize. Erring on the high side trades ~1s of total capture time for
    // far more consistent face-to-face lighting / water surfaces.
    public static final int DEFAULT_PER_FACE_WARMUP = 40;
    public static final int DEFAULT_INITIAL_EXTRA_WARMUP = 120;
    public static final int MAX_WARMUP = 500;
    /** Extra frames held after applying a weather override before face 0 is rendered.
     *  Vanilla rainLevel/thunderLevel ramps up over ~100 client ticks (5s at 20tps), and on
     *  multiplayer the server has to broadcast the change first — so we wait conservatively. */
    public static final int DEFAULT_SETTLE = 120;
    public static final int MAX_SETTLE = 600;

    /** Accepted /panorama time values mapped to the integer tick used with /time set. */
    public static final Map<String, Integer> TIME_PRESETS = new LinkedHashMap<>();
    static {
        TIME_PRESETS.put("day", 1000);
        TIME_PRESETS.put("noon", 6000);
        TIME_PRESETS.put("sunset", 12000);
        TIME_PRESETS.put("night", 13000);
        TIME_PRESETS.put("midnight", 18000);
        TIME_PRESETS.put("sunrise", 23000);
    }

    /** Accepted /panorama weather values. */
    public static final String[] WEATHER_OPTIONS = {"clear", "rain", "thunder"};

    // yaw offset (added to player's original yaw) and absolute pitch, per face.
    // Matches vanilla main-menu cubemap ordering: 0..3 horizontal sweep, 4 up, 5 down.
    private static final float[][] FACE_ANGLES = {
            {0f, 0f},
            {90f, 0f},
            {180f, 0f},
            {270f, 0f},
            {0f, -90f},
            {0f, 90f}
    };

    // ---- Persistent settings (user-tunable via subcommands) ------------------------------------
    private static int faceSize = DEFAULT_FACE_SIZE;
    private static int perFaceWarmup = DEFAULT_PER_FACE_WARMUP;
    private static int initialExtraWarmup = DEFAULT_INITIAL_EXTRA_WARMUP;
    private static int settleDelay = DEFAULT_SETTLE;
    private static String timeOverride = null;      // one of TIME_PRESETS keys, or null
    private static String weatherOverride = null;   // one of WEATHER_OPTIONS, or null
    // On by default: freezing world ticks during capture is the single biggest win for face-to-face
    // consistency — sun stops drifting, water/leaves stop animating, mobs/particles stop moving, so
    // every face shares the exact same world state. Users on no-cheats servers can disable it.
    private static boolean pauseDuring = true;

    // ---- Runtime capture state -----------------------------------------------------------------
    private static boolean capturing = false;
    private static boolean needsSetup = false;
    private static int faceIndex = 0;
    private static int warmupRemaining = 0;
    private static int activeFaceSize = DEFAULT_FACE_SIZE;
    private static String pendingName = null;

    private static float origYaw, origPitch, origYHead;
    private static boolean origHideGui;
    private static int origTargetW, origTargetH;
    private static int origWindowW, origWindowH;
    private static long origDayTime;
    private static boolean origRaining;
    private static boolean origThundering;
    private static boolean appliedTimeOverride;
    private static boolean appliedWeatherOverride;
    private static boolean appliedPause;
    private static File outputDir;

    // ---- Settings accessors / mutators ---------------------------------------------------------
    public static int getFaceSize()         { return faceSize; }
    public static int getPerFaceWarmup()    { return perFaceWarmup; }
    public static int getInitialExtraWarmup() { return initialExtraWarmup; }
    public static int getSettleDelay() { return settleDelay; }
    public static String getTimeOverride()  { return timeOverride; }
    public static String getWeatherOverride() { return weatherOverride; }
    public static boolean isPauseDuring()   { return pauseDuring; }

    public static void setFaceSize(int n) {
        faceSize = Math.max(MIN_FACE_SIZE, Math.min(MAX_FACE_SIZE, n));
    }
    public static void setPerFaceWarmup(int n) {
        perFaceWarmup = Math.max(0, Math.min(MAX_WARMUP, n));
    }
    public static void setInitialExtraWarmup(int n) {
        initialExtraWarmup = Math.max(0, Math.min(MAX_WARMUP, n));
    }
    public static void setSettleDelay(int n) {
        settleDelay = Math.max(0, Math.min(MAX_SETTLE, n));
    }
    public static void setTimeOverride(String t) {
        timeOverride = (t == null || t.equalsIgnoreCase("none") || t.isBlank()) ? null : t.toLowerCase();
    }
    public static void setWeatherOverride(String w) {
        weatherOverride = (w == null || w.equalsIgnoreCase("none") || w.isBlank()) ? null : w.toLowerCase();
    }
    public static void setPauseDuring(boolean v) { pauseDuring = v; }

    public static void resetSettings() {
        faceSize = DEFAULT_FACE_SIZE;
        perFaceWarmup = DEFAULT_PER_FACE_WARMUP;
        initialExtraWarmup = DEFAULT_INITIAL_EXTRA_WARMUP;
        settleDelay = DEFAULT_SETTLE;
        timeOverride = null;
        weatherOverride = null;
        pauseDuring = true;
    }

    public static boolean isCapturing() {
        return capturing;
    }

    // ---- Capture request -----------------------------------------------------------------------
    /** Called from F9 keybind or /panorama command. Schedules the capture for the next render frame. */
    public static boolean requestCapture(String customName) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            if (mc.player != null) {
                mc.player.displayClientMessage(Component.literal("Panoramod: load into a world first.")
                        .withStyle(ChatFormatting.RED), false);
            }
            return false;
        }
        if (capturing) {
            mc.player.displayClientMessage(Component.literal("Panoramod: a capture is already in progress.")
                    .withStyle(ChatFormatting.YELLOW), false);
            return false;
        }
        pendingName = sanitizeName(customName);
        activeFaceSize = faceSize;
        capturing = true;
        needsSetup = true;
        faceIndex = 0;
        // Settle delay applies for any state change that has to round-trip through the server or
        // ramp up gradually: /time set, /weather, /tick freeze. Without the settle window, face 0
        // can be captured before the freeze has taken effect, leaving the world unfrozen between
        // face 0 and face 1 — the exact drift we're trying to eliminate.
        boolean anyOverride = weatherOverride != null || timeOverride != null || pauseDuring;
        int extra = initialExtraWarmup + (anyOverride ? settleDelay : 0);
        warmupRemaining = perFaceWarmup + extra;
        return true;
    }

    /** Strip path separators and unsafe characters. Null/empty result → caller uses timestamp. */
    private static String sanitizeName(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        String safe = trimmed.replaceAll("[^A-Za-z0-9._\\- ]", "_").trim();
        if (safe.isEmpty() || safe.equals(".") || safe.equals("..")) return null;
        if (safe.length() > 80) safe = safe.substring(0, 80);
        return safe;
    }

    // ---- Render-thread hooks -------------------------------------------------------------------
    public static void onPreRender() {
        if (!capturing) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            capturing = false;
            return;
        }

        if (needsSetup) {
            origYaw = player.getYRot();
            origPitch = player.getXRot();
            origYHead = player.getYHeadRot();
            origHideGui = mc.options.hideGui;

            RenderTarget target = mc.getMainRenderTarget();
            origTargetW = target.width;
            origTargetH = target.height;
            origWindowW = mc.getWindow().getWidth();
            origWindowH = mc.getWindow().getHeight();

            mc.options.hideGui = true;
            target.resize(activeFaceSize, activeFaceSize, Minecraft.ON_OSX);
            // Force a square aspect ratio for the projection matrix (Window dims drive aspect, not
            // the bound render target). Without this, fovX != fovY and ±90° pitch sees past the horizon.
            mc.getWindow().setWidth(activeFaceSize);
            mc.getWindow().setHeight(activeFaceSize);

            applyOverrides(mc);

            String dirName = pendingName != null
                    ? pendingName
                    : new SimpleDateFormat("yyyy-MM-dd_HH.mm.ss").format(new Date());
            outputDir = new File(mc.gameDirectory, "panorama" + File.separator + dirName);
            //noinspection ResultOfMethodCallIgnored
            outputDir.mkdirs();

            needsSetup = false;
        }

        // Re-pin time (and weather) every frame during capture. The world ticks while we warm up
        // and render 6 faces (~140 frames); without re-pinning, the sun drifts noticeably and shader
        // sky/atmosphere lighting differs face-to-face. Cheap — just re-issues the same command.
        reapplyOverrides(mc);

        float yaw = origYaw + FACE_ANGLES[faceIndex][0];
        float pitch = FACE_ANGLES[faceIndex][1];
        player.setYRot(yaw);
        player.setXRot(pitch);
        player.yRotO = yaw;
        player.xRotO = pitch;
        player.setYHeadRot(yaw);
        player.yHeadRotO = yaw;
    }

    public static void onPostRender() {
        if (!capturing || needsSetup) return;

        if (warmupRemaining > 0) {
            warmupRemaining--;
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        RenderTarget target = mc.getMainRenderTarget();

        NativeImage img = null;
        try {
            img = Screenshot.takeScreenshot(target);
            File f = new File(outputDir, "panorama_" + faceIndex + ".png");
            img.writeToFile(f);
        } catch (Exception e) {
            LOG.error("Panoramod: failed to write face {}", faceIndex, e);
        } finally {
            if (img != null) img.close();
        }

        faceIndex++;
        if (faceIndex >= FACE_ANGLES.length) {
            finish(mc);
        } else {
            warmupRemaining = perFaceWarmup;
        }
    }

    private static void finish(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player != null) {
            player.setYRot(origYaw);
            player.setXRot(origPitch);
            player.yRotO = origYaw;
            player.xRotO = origPitch;
            player.setYHeadRot(origYHead);
            player.yHeadRotO = origYHead;
        }
        mc.options.hideGui = origHideGui;
        mc.getMainRenderTarget().resize(origTargetW, origTargetH, Minecraft.ON_OSX);
        mc.getWindow().setWidth(origWindowW);
        mc.getWindow().setHeight(origWindowH);

        restoreOverrides(mc);

        capturing = false;

        File preview = null;
        try {
            preview = writeEquirectangularPreview(outputDir);
        } catch (Exception e) {
            LOG.error("Panoramod: failed to write equirectangular preview", e);
        }

        if (player != null && outputDir != null) {
            String path = outputDir.getAbsolutePath();
            MutableComponent msg = Component.literal("Panorama saved: ")
                    .append(Component.literal(path)
                            .withStyle(Style.EMPTY
                                    .withColor(ChatFormatting.AQUA)
                                    .withUnderlined(true)
                                    .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_FILE, path))));
            player.displayClientMessage(msg, false);
            if (preview != null) {
                String sp = preview.getAbsolutePath();
                MutableComponent line = Component.literal("Preview (equirectangular): ")
                        .append(Component.literal(preview.getName())
                                .withStyle(Style.EMPTY
                                        .withColor(ChatFormatting.AQUA)
                                        .withUnderlined(true)
                                        .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_FILE, sp))));
                player.displayClientMessage(line, false);
            }
        }
    }

    // ---- Time / weather / pause overrides ------------------------------------------------------
    private static void applyOverrides(Minecraft mc) {
        appliedTimeOverride = false;
        appliedWeatherOverride = false;
        appliedPause = false;

        if (mc.level == null || mc.player == null) return;

        if (timeOverride != null && TIME_PRESETS.containsKey(timeOverride)) {
            origDayTime = mc.level.getDayTime();
            appliedTimeOverride = sendCommand(mc, "time set " + TIME_PRESETS.get(timeOverride));
        }
        if (weatherOverride != null) {
            origRaining = mc.level.isRaining();
            origThundering = mc.level.isThundering();
            // 600 ticks (30s) is plenty for our ~2s capture window.
            appliedWeatherOverride = sendCommand(mc, "weather " + weatherOverride + " 600");
        }
        if (pauseDuring) {
            appliedPause = sendCommand(mc, "tick freeze");
        }
    }

    /** Re-issue time/weather/freeze overrides each frame so they don't drift during the capture.
     *  Time: server day-time slowly advances between /time set calls, and even more so on remote
     *  servers (RTT). Weather: same. Freeze: cheap insurance against another mod or admin command
     *  unfreezing the tick clock mid-capture. */
    private static void reapplyOverrides(Minecraft mc) {
        if (mc.level == null || mc.player == null) return;
        if (appliedTimeOverride && timeOverride != null && TIME_PRESETS.containsKey(timeOverride)) {
            sendCommand(mc, "time set " + TIME_PRESETS.get(timeOverride));
        }
        if (appliedWeatherOverride && weatherOverride != null) {
            sendCommand(mc, "weather " + weatherOverride + " 600");
        }
        if (appliedPause) {
            sendCommand(mc, "tick freeze");
        }
    }

    private static void restoreOverrides(Minecraft mc) {
        if (mc.player == null) return;
        if (appliedPause) {
            sendCommand(mc, "tick unfreeze");
            appliedPause = false;
        }
        if (appliedTimeOverride) {
            sendCommand(mc, "time set " + origDayTime);
            appliedTimeOverride = false;
        }
        if (appliedWeatherOverride) {
            String restore = origThundering ? "thunder" : (origRaining ? "rain" : "clear");
            sendCommand(mc, "weather " + restore);
            appliedWeatherOverride = false;
        }
    }

    /** Sends a slash command through the player's connection. Works in both singleplayer and
     *  multiplayer; the server enforces permissions. Returns true if the command was dispatched
     *  (not whether the server accepted it — we can't synchronously know that). */
    private static boolean sendCommand(Minecraft mc, String cmd) {
        ClientPacketListener conn = mc.player == null ? null : mc.player.connection;
        if (conn == null) return false;
        try {
            conn.sendCommand(cmd);
            return true;
        } catch (Exception e) {
            LOG.warn("Panoramod: failed to send command '/{}'", cmd, e);
            return false;
        }
    }

    // ---- Equirectangular preview ---------------------------------------------------------------

    /**
     * Project the 6 cube faces into a single equirectangular (2:1) panorama image and write it
     * as {@code panorama_full.png}. Suitable for pasting into any 360-photo viewer (Pannellum,
     * Marzipano, Facebook/Reddit auto-360, etc.) so you can actually look around the captured
     * scene with a mouse before deciding it's good enough.
     *
     * <p>Layout (mapping pixel → world ray → cube face):
     * <ul>
     *   <li>longitude λ ∈ [-π, π]: horizontal, 0 at center = forward (panorama_0)</li>
     *   <li>latitude  φ ∈ [-π/2, π/2]: vertical, +π/2 at top = up (panorama_4)</li>
     * </ul>
     */
    private static File writeEquirectangularPreview(File outDir) throws Exception {
        if (outDir == null) return null;
        BufferedImage[] faces = new BufferedImage[6];
        for (int i = 0; i < 6; i++) {
            File f = new File(outDir, "panorama_" + i + ".png");
            faces[i] = ImageIO.read(f);
            if (faces[i] == null) {
                LOG.warn("Panoramod: could not re-read panorama_{}.png for stitching", i);
                return null;
            }
        }
        final int fs = faces[0].getWidth();
        // Pull each face into an int[] in ARGB order once, so sampling is cheap.
        int[][] face = new int[6][];
        for (int i = 0; i < 6; i++) {
            face[i] = faces[i].getRGB(0, 0, fs, fs, null, 0, fs);
        }

        final int W = fs * 2;   // 2:1 ratio is the equirectangular standard
        final int H = fs;
        int[] out = new int[W * H];

        for (int py = 0; py < H; py++) {
            double phi = Math.PI * 0.5 - (py + 0.5) / H * Math.PI;
            double cosPhi = Math.cos(phi);
            double sinPhi = Math.sin(phi);
            for (int px = 0; px < W; px++) {
                double lambda = (px + 0.5) / W * (2.0 * Math.PI) - Math.PI;
                double dx = cosPhi * Math.sin(lambda);
                double dy = sinPhi;
                double dz = cosPhi * Math.cos(lambda);

                double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
                int f;
                double u, v;
                if (ax >= ay && ax >= az) {
                    if (dx > 0) { // +X = panorama_1 (player's right)
                        f = 1;
                        double s = 1.0 / dx;
                        u = (-dz * s + 1.0) * 0.5;
                        v = (1.0 - dy * s) * 0.5;
                    } else {       // -X = panorama_3 (player's left)
                        f = 3;
                        double s = -1.0 / dx;
                        u = (dz * s + 1.0) * 0.5;
                        v = (1.0 - dy * s) * 0.5;
                    }
                } else if (ay >= ax && ay >= az) {
                    if (dy > 0) { // +Y = panorama_4 (up)
                        f = 4;
                        double s = 1.0 / dy;
                        u = (dx * s + 1.0) * 0.5;
                        v = (1.0 + dz * s) * 0.5;
                    } else {       // -Y = panorama_5 (down)
                        f = 5;
                        double s = -1.0 / dy;
                        u = (dx * s + 1.0) * 0.5;
                        v = (1.0 - dz * s) * 0.5;
                    }
                } else {
                    if (dz > 0) { // +Z = panorama_0 (forward)
                        f = 0;
                        double s = 1.0 / dz;
                        u = (dx * s + 1.0) * 0.5;
                        v = (1.0 - dy * s) * 0.5;
                    } else {       // -Z = panorama_2 (back)
                        f = 2;
                        double s = -1.0 / dz;
                        u = (-dx * s + 1.0) * 0.5;
                        v = (1.0 - dy * s) * 0.5;
                    }
                }

                double fx = u * (fs - 1);
                double fy = v * (fs - 1);
                if (fx < 0) fx = 0; else if (fx > fs - 1) fx = fs - 1;
                if (fy < 0) fy = 0; else if (fy > fs - 1) fy = fs - 1;
                int x0 = (int) fx, y0 = (int) fy;
                int x1 = Math.min(x0 + 1, fs - 1), y1 = Math.min(y0 + 1, fs - 1);
                double sx = fx - x0, sy = fy - y0;
                int[] data = face[f];
                int c00 = data[y0 * fs + x0];
                int c10 = data[y0 * fs + x1];
                int c01 = data[y1 * fs + x0];
                int c11 = data[y1 * fs + x1];
                out[py * W + px] = bilinearARGB(c00, c10, c01, c11, sx, sy);
            }
        }

        BufferedImage outImg = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        outImg.setRGB(0, 0, W, H, out, 0, W);
        File outFile = new File(outDir, "panorama_full.png");
        ImageIO.write(outImg, "PNG", outFile);
        return outFile;
    }

    private static int bilinearARGB(int c00, int c10, int c01, int c11, double sx, double sy) {
        double ix = 1.0 - sx, iy = 1.0 - sy;
        double w00 = ix * iy, w10 = sx * iy, w01 = ix * sy, w11 = sx * sy;
        int a = (int) Math.round(((c00 >>> 24) & 0xFF) * w00 + ((c10 >>> 24) & 0xFF) * w10
                + ((c01 >>> 24) & 0xFF) * w01 + ((c11 >>> 24) & 0xFF) * w11);
        int r = (int) Math.round(((c00 >>> 16) & 0xFF) * w00 + ((c10 >>> 16) & 0xFF) * w10
                + ((c01 >>> 16) & 0xFF) * w01 + ((c11 >>> 16) & 0xFF) * w11);
        int g = (int) Math.round(((c00 >>> 8) & 0xFF) * w00 + ((c10 >>> 8) & 0xFF) * w10
                + ((c01 >>> 8) & 0xFF) * w01 + ((c11 >>> 8) & 0xFF) * w11);
        int b = (int) Math.round((c00 & 0xFF) * w00 + (c10 & 0xFF) * w10
                + (c01 & 0xFF) * w01 + (c11 & 0xFF) * w11);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private PanoramaCapture() {}
}
