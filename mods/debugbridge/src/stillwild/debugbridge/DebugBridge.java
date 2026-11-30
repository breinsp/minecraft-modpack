package stillwild.debugbridge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Development helper, client only: a tiny HTTP server on this computer that lets a tool outside the
 * game see and drive it (state, screenshot, commands, looking, clicking, what a screen shows).
 * It listens on 127.0.0.1 only and every request must carry the token from config/debugbridge.json.
 * Not part of the pack that players install.
 */
public final class DebugBridge implements ClientModInitializer {

    private static final Logger LOG = LoggerFactory.getLogger("debugbridge");
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private final ArrayDeque<String> messages = new ArrayDeque<>();
    private final Map<String, Integer> held = new HashMap<>();
    private String token;

    private static final class Settings {
        int port = 8765;
        String token = "";
    }

    @Override
    public void onInitializeClient() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("debugbridge.json");
        Settings settings = new Settings();
        try {
            if (Files.exists(file)) {
                Settings read = GSON.fromJson(Files.readString(file), Settings.class);
                if (read != null) {
                    settings = read;
                }
            }
            if (settings.token == null || settings.token.length() < 16) {
                byte[] raw = new byte[24];
                new SecureRandom().nextBytes(raw);
                settings.token = HexFormat.of().formatHex(raw);
                Files.createDirectories(file.getParent());
                Files.writeString(file, new GsonBuilder().setPrettyPrinting().create().toJson(settings));
            }
        } catch (IOException | RuntimeException e) {
            LOG.error("Debug bridge disabled, could not read or write {}: {}", file, e.toString());
            return;
        }
        token = settings.token;
        // Keep the game running when its window is not in front, otherwise it sits on the pause screen
        // whenever the person is typing in another window.
        ClientTickEvents.END_CLIENT_TICK.register(mc -> mc.options.pauseOnLostFocus = false);
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> remember((overlay ? "[overlay] " : "") + message.getString()));
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, timestamp) -> remember(message.getString()));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> tickHeldKeys(mc));
        final int port = settings.port;
        Thread thread = new Thread(() -> serve(port), "debugbridge-http");
        thread.setDaemon(true);
        thread.start();
    }

    private synchronized void remember(String line) {
        messages.addLast(line);
        while (messages.size() > 200) {
            messages.removeFirst();
        }
    }

    private synchronized List<String> lastMessages(int n) {
        List<String> all = new ArrayList<>(messages);
        return all.subList(Math.max(0, all.size() - n), all.size());
    }

    private synchronized int messageCount() {
        return messages.size();
    }

    // ---------------------------------------------------------------- HTTP

    private void serve(int port) {
        try (ServerSocket server = new ServerSocket(port, 16, InetAddress.getLoopbackAddress())) {
            LOG.info("Debug bridge listening on http://127.0.0.1:{} (token in config/debugbridge.json)", port);
            while (true) {
                Socket socket = server.accept();
                Thread t = new Thread(() -> handle(socket), "debugbridge-request");
                t.setDaemon(true);
                t.start();
            }
        } catch (IOException e) {
            LOG.error("Debug bridge stopped: {}", e.toString());
        }
    }

    private void handle(Socket socket) {
        try (socket) {
            socket.setSoTimeout(15000);
            InputStream in = socket.getInputStream();
            String head = readHead(in);
            String[] lines = head.split("\r\n");
            String[] request = lines[0].split(" ");
            if (request.length < 2) {
                return;
            }
            Map<String, String> headers = new HashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                if (c > 0) {
                    headers.put(lines[i].substring(0, c).trim().toLowerCase(), lines[i].substring(c + 1).trim());
                }
            }
            int length = Integer.parseInt(headers.getOrDefault("content-length", "0"));
            String body = new String(in.readNBytes(Math.min(length, 65536)), StandardCharsets.UTF_8);
            String target = request[1];
            String path = target.contains("?") ? target.substring(0, target.indexOf('?')) : target;
            Map<String, String> query = new HashMap<>();
            if (target.contains("?")) {
                for (String pair : target.substring(target.indexOf('?') + 1).split("&")) {
                    int eq = pair.indexOf('=');
                    if (eq > 0) {
                        query.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                                URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                    }
                }
            }
            OutputStream out = socket.getOutputStream();
            // A web page in a browser could reach a local port, so nothing works without the token.
            if (!token.equals(headers.get("x-bridge-token"))) {
                respond(out, 401, "application/json", "{\"error\":\"missing or wrong X-Bridge-Token header\"}".getBytes(StandardCharsets.UTF_8));
                return;
            }
            try {
                if (path.equals("/screenshot")) {
                    respond(out, 200, "image/png", screenshot(intOf(query, "scale", 1)));
                } else {
                    Object result = route(path, query, body.strip());
                    respond(out, 200, "application/json", GSON.toJson(result).getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception e) {
                JsonObject error = new JsonObject();
                error.addProperty("error", e.toString());
                respond(out, 500, "application/json", GSON.toJson(error).getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException | RuntimeException e) {
            LOG.debug("Debug bridge request failed: {}", e.toString());
        }
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int state = 0;
        while (state < 4 && buf.size() < 16384) {
            int b = in.read();
            if (b < 0) {
                break;
            }
            buf.write(b);
            state = (b == '\r' && (state == 0 || state == 2)) || (b == '\n' && (state == 1 || state == 3)) ? state + 1 : (b == '\r' ? 1 : 0);
        }
        return buf.toString(StandardCharsets.UTF_8);
    }

    private static void respond(OutputStream out, int status, String type, byte[] body) throws IOException {
        String head = "HTTP/1.1 " + status + (status == 200 ? " OK" : " Error") + "\r\nContent-Type: " + type
                + "\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    private static int intOf(Map<String, String> q, String key, int fallback) {
        try {
            return q.containsKey(key) ? Integer.parseInt(q.get(key)) : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static <T> T onClient(java.util.function.Supplier<T> action) throws Exception {
        return Minecraft.getInstance().submit(action).get(10, TimeUnit.SECONDS);
    }

    // ---------------------------------------------------------------- endpoints

    private Object route(String path, Map<String, String> q, String body) throws Exception {
        switch (path) {
            case "/state":
                return onClient(this::state);
            case "/chat":
                return lastMessages(intOf(q, "n", 30));
            case "/screen":
                return onClient(this::describeScreen);
            case "/command": {
                // Runs a command as the player and returns what the game answered in the next moments.
                String command = body.startsWith("/") ? body.substring(1) : body;
                int before = messageCount();
                onClient(() -> {
                    LocalPlayer p = Minecraft.getInstance().player;
                    if (p == null) {
                        throw new IllegalStateException("not in a world");
                    }
                    p.connection.sendCommand(command);
                    return true;
                });
                Thread.sleep(intOf(q, "wait", 1200));
                List<String> all = lastMessages(200);
                int fresh = Math.max(0, messageCount() - before);
                return all.subList(Math.max(0, all.size() - Math.min(fresh, all.size())), all.size());
            }
            case "/say":
                return onClient(() -> {
                    Minecraft.getInstance().player.connection.sendChat(body);
                    return true;
                });
            case "/look":
                return onClient(() -> {
                    LocalPlayer p = Minecraft.getInstance().player;
                    p.setYRot(Float.parseFloat(q.getOrDefault("yaw", String.valueOf(p.getYRot()))));
                    p.setXRot(Float.parseFloat(q.getOrDefault("pitch", String.valueOf(p.getXRot()))));
                    return state();
                });
            case "/face":
                return onClient(() -> face(q.get("name")));
            case "/use":
                return onClient(() -> use(q.get("name")));
            case "/hold": {
                // Hold a movement or action key for a number of ticks, e.g. key=forward&ticks=40.
                String key = q.getOrDefault("key", "forward");
                int ticks = intOf(q, "ticks", 20);
                synchronized (held) {
                    held.put(key, ticks);
                }
                return Map.of("holding", key, "ticks", ticks);
            }
            case "/click":
                return onClient(() -> click(q));
            case "/type":
                return onClient(() -> type(q, body));
            case "/close":
                return onClient(() -> {
                    Screen s = Minecraft.getInstance().gui.screen();
                    if (s != null) {
                        s.onClose();
                    }
                    return describeScreen();
                });
            default:
                return Map.of("error", "unknown path", "paths", List.of("/state", "/screenshot?scale=2", "/chat?n=30",
                        "/screen", "POST /command", "POST /say", "/look?yaw=&pitch=", "/face?name=", "/use?name=",
                        "/hold?key=forward&ticks=40", "/click?label= or ?index=", "POST /type?index=", "/close"));
        }
    }

    private JsonObject state() {
        Minecraft mc = Minecraft.getInstance();
        JsonObject o = new JsonObject();
        o.addProperty("fps", mc.getFps());
        o.addProperty("screen", mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) {
            o.addProperty("inWorld", false);
            return o;
        }
        o.addProperty("inWorld", true);
        o.addProperty("x", round(p.getX()));
        o.addProperty("y", round(p.getY()));
        o.addProperty("z", round(p.getZ()));
        o.addProperty("yaw", round(p.getYRot()));
        o.addProperty("pitch", round(p.getXRot()));
        o.addProperty("health", p.getHealth());
        o.addProperty("dimension", mc.level.dimension().identifier().toString());
        o.addProperty("biome", mc.level.getBiome(p.blockPosition()).unwrapKey().map(k -> k.identifier().toString()).orElse("?"));
        o.addProperty("clock", mc.level.getDefaultClockTime() % 24000L);
        o.addProperty("raining", mc.level.isRaining());
        HitResult hit = mc.hitResult;
        if (hit instanceof EntityHitResult e) {
            o.addProperty("lookingAt", "entity " + e.getEntity().getName().getString() + " (" + e.getEntity().getType().getDescription().getString() + ")");
        } else if (hit instanceof BlockHitResult b && hit.getType() != HitResult.Type.MISS) {
            o.addProperty("lookingAt", "block " + mc.level.getBlockState(b.getBlockPos()).getBlock().getName().getString()
                    + " at " + b.getBlockPos().toShortString());
        }
        JsonArray near = new JsonArray();
        List<Entity> entities = new ArrayList<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e != p && e.distanceToSqr(p) < 24 * 24) {
                entities.add(e);
            }
        }
        entities.sort((a, b) -> Double.compare(a.distanceToSqr(p), b.distanceToSqr(p)));
        for (Entity e : entities.subList(0, Math.min(15, entities.size()))) {
            JsonObject n = new JsonObject();
            n.addProperty("name", e.getName().getString());
            n.addProperty("type", e.getType().getDescription().getString());
            n.addProperty("distance", round(Math.sqrt(e.distanceToSqr(p))));
            n.addProperty("pos", round(e.getX()) + " " + round(e.getY()) + " " + round(e.getZ()));
            near.add(n);
        }
        o.add("nearby", near);
        return o;
    }

    private static double round(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static Entity nearestNamed(String name) {
        Minecraft mc = Minecraft.getInstance();
        Entity best = null;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e != mc.player && (name == null || e.getName().getString().toLowerCase().contains(name.toLowerCase()))
                    && (best == null || e.distanceToSqr(mc.player) < best.distanceToSqr(mc.player))) {
                best = e;
            }
        }
        return best;
    }

    /** Turn the player towards the nearest entity whose name contains the given text. */
    private JsonObject face(String name) {
        Minecraft mc = Minecraft.getInstance();
        Entity target = nearestNamed(name);
        if (target == null) {
            throw new IllegalStateException("no entity named like " + name + " nearby");
        }
        Vec3 eye = mc.player.getEyePosition();
        Vec3 to = target.getEyePosition().subtract(eye);
        double flat = Math.sqrt(to.x * to.x + to.z * to.z);
        mc.player.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
        mc.player.setXRot((float) -Math.toDegrees(Math.atan2(to.y, flat)));
        return state();
    }

    /** Right-click: the named entity if given, otherwise whatever is under the crosshair. */
    private Object use(String name) {
        Minecraft mc = Minecraft.getInstance();
        if (name != null) {
            Entity target = nearestNamed(name);
            if (target == null) {
                throw new IllegalStateException("no entity named like " + name + " nearby");
            }
            face(name);
            // Aim at the nearest point of the hitbox, as a real click would: the server refuses a hit
            // location that is out of reach, and the entity's feet often are.
            Vec3 eye = mc.player.getEyePosition();
            var box = target.getBoundingBox();
            Vec3 point = new Vec3(Math.clamp(eye.x, box.minX, box.maxX), Math.clamp(eye.y, box.minY, box.maxY),
                    Math.clamp(eye.z, box.minZ, box.maxZ));
            return Map.of("used", target.getName().getString(), "distance", round(eye.distanceTo(point)), "result",
                    mc.gameMode.interact(mc.player, target, new EntityHitResult(target, point), InteractionHand.MAIN_HAND).toString());
        }
        if (mc.hitResult instanceof EntityHitResult e) {
            return Map.of("used", e.getEntity().getName().getString(), "result",
                    mc.gameMode.interact(mc.player, e.getEntity(), e, InteractionHand.MAIN_HAND).toString());
        }
        KeyMapping.click(com.mojang.blaze3d.platform.InputConstants.getKey(mc.options.keyUse.saveString()));
        return Map.of("used", "use key");
    }

    private void tickHeldKeys(Minecraft mc) {
        synchronized (held) {
            held.replaceAll((key, ticks) -> {
                KeyMapping mapping = switch (key) {
                    case "back" -> mc.options.keyDown;
                    case "left" -> mc.options.keyLeft;
                    case "right" -> mc.options.keyRight;
                    case "jump" -> mc.options.keyJump;
                    case "sneak" -> mc.options.keyShift;
                    case "sprint" -> mc.options.keySprint;
                    case "attack" -> mc.options.keyAttack;
                    default -> mc.options.keyUp;
                };
                mapping.setDown(ticks > 0);
                return ticks - 1;
            });
            held.values().removeIf(t -> t < -1);
        }
    }

    // ---------------------------------------------------------------- screens

    private static void collect(List<? extends GuiEventListener> children, List<AbstractWidget> out) {
        for (GuiEventListener child : children) {
            if (child instanceof AbstractWidget w) {
                out.add(w);
            }
            if (child instanceof ContainerEventHandler c) {
                collect(c.children(), out);
            }
        }
    }

    private static List<AbstractWidget> widgets(Screen screen) {
        List<AbstractWidget> out = new ArrayList<>();
        collect(screen.children(), out);
        return out;
    }

    /** What the current screen shows: every widget with its text, so dialogs can be read without a screenshot. */
    private JsonObject describeScreen() {
        Minecraft mc = Minecraft.getInstance();
        JsonObject o = new JsonObject();
        Screen screen = mc.gui.screen();
        if (screen == null) {
            o.addProperty("screen", (String) null);
            return o;
        }
        o.addProperty("screen", screen.getClass().getSimpleName());
        o.addProperty("title", screen.getTitle().getString());
        JsonArray list = new JsonArray();
        List<AbstractWidget> all = widgets(screen);
        for (int i = 0; i < all.size(); i++) {
            AbstractWidget w = all.get(i);
            JsonObject j = new JsonObject();
            j.addProperty("index", i);
            j.addProperty("kind", w.getClass().getSimpleName());
            j.addProperty("text", w.getMessage().getString());
            if (w instanceof EditBox box) {
                j.addProperty("value", box.getValue());
            }
            j.addProperty("active", w.isActive());
            j.addProperty("at", w.getX() + "," + w.getY() + " " + w.getWidth() + "x" + w.getHeight());
            list.add(j);
        }
        o.add("widgets", list);
        return o;
    }

    private static AbstractWidget find(Screen screen, Map<String, String> q) {
        List<AbstractWidget> all = widgets(screen);
        if (q.containsKey("index")) {
            return all.get(Integer.parseInt(q.get("index")));
        }
        String label = q.getOrDefault("label", "").toLowerCase();
        for (AbstractWidget w : all) {
            if (!(w instanceof EditBox) && w.isActive() && w.getMessage().getString().toLowerCase().contains(label)) {
                return w;
            }
        }
        throw new IllegalStateException("no active widget with text like '" + label + "'");
    }

    private Object click(Map<String, String> q) {
        Screen screen = Minecraft.getInstance().gui.screen();
        if (screen == null) {
            throw new IllegalStateException("no screen is open");
        }
        AbstractWidget w = find(screen, q);
        double x = w.getX() + w.getWidth() / 2.0;
        double y = w.getY() + w.getHeight() / 2.0;
        boolean handled = screen.mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(0, 0)), false);
        JsonObject o = describeScreen();
        o.addProperty("clicked", w.getMessage().getString());
        o.addProperty("handled", handled);
        return o;
    }

    private Object type(Map<String, String> q, String text) {
        Screen screen = Minecraft.getInstance().gui.screen();
        if (screen == null) {
            throw new IllegalStateException("no screen is open");
        }
        List<AbstractWidget> all = widgets(screen);
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i) instanceof EditBox box && (!q.containsKey("index") || Integer.parseInt(q.get("index")) == i)) {
                box.setValue(text);
                return describeScreen();
            }
        }
        throw new IllegalStateException("no text field on this screen");
    }

    private byte[] screenshot(int scale) throws Exception {
        Path file = Files.createTempFile("debugbridge", ".png");
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            try {
                Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), Math.max(1, scale), (NativeImage image) -> {
                    try (image) {
                        image.writeToFile(file);
                        done.complete(true);
                    } catch (IOException e) {
                        done.completeExceptionally(e);
                    }
                });
            } catch (RuntimeException e) {
                done.completeExceptionally(e);
            }
        });
        done.get(15, TimeUnit.SECONDS);
        byte[] bytes = Files.readAllBytes(file);
        Files.deleteIfExists(file);
        return bytes;
    }
}
