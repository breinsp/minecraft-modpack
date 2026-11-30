package stillwild.questgivers;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Makes the characters behave like people instead of signposts: they stroll around their spot by day,
 * go home at night, stop and turn towards a player who walks up, and now and then say something.
 * The entity is a vanilla mannequin without any behaviour of its own, so all of it is driven from here.
 */
public final class Life {

    private static final double WALK_SPEED = 0.085;

    private static final class State {
        double targetX, targetZ;
        boolean walking;
        int pauseTicks;
        int stuckTicks;
        double lastX, lastZ;
        int remarkIn;
    }

    private final QuestGivers mod;
    private final Map<String, State> states = new HashMap<>();
    private final Random random = new Random();

    Life(QuestGivers mod) {
        this.mod = mod;
    }

    /** Every server tick. */
    void tick(MinecraftServer server) {
        ServerLevel level = server.overworld();
        long time = level.getDefaultClockTime() % 24000L;
        boolean night = time > 12800 && time < 23200;
        boolean rain = level.isRaining();
        for (Model.Npc npc : mod.store.data.npcs.values()) {
            Entity entity = level.getEntity(npc.uuid());
            if (!(entity instanceof LivingEntity body) || !entity.isAlive()) {
                continue; // not loaded
            }
            State s = states.computeIfAbsent(npc.id, k -> newState(npc));
            double homeDx = npc.x + 0.5 - body.getX();
            double homeDz = npc.z + 0.5 - body.getZ();
            if (homeDx * homeDx + homeDz * homeDz > 30 * 30 || body.getY() < npc.y - 12) {
                body.snapTo(npc.x + 0.5, npc.y, npc.z + 0.5); // pushed away or fell: put them back
                s.walking = false;
                continue;
            }
            ServerPlayer near = nearestPlayer(level, body, 6.0);
            if (near != null) {
                if (npc.backstory == null) {
                    mod.npcs.requestIdentity(npc); // someone is about to meet them: have their story ready
                }
                face(body, near.getX() - body.getX(), near.getZ() - body.getZ());
                halt(body);
                remarkTo(npc, s, near, night, rain);
                continue;
            }
            if (mod.config.wanderRadius <= 0) {
                continue;
            }
            if (!s.walking) {
                halt(body);
                if (--s.pauseTicks > 0) {
                    continue;
                }
                if (night) {
                    s.targetX = npc.x + 0.5;
                    s.targetZ = npc.z + 0.5;
                    if (homeDx * homeDx + homeDz * homeDz < 1.0) {
                        s.pauseTicks = 200; // home for the night
                        continue;
                    }
                } else {
                    double angle = random.nextDouble() * Math.PI * 2;
                    double distance = 2 + random.nextDouble() * (mod.config.wanderRadius - 2);
                    s.targetX = npc.x + 0.5 + Math.cos(angle) * distance;
                    s.targetZ = npc.z + 0.5 + Math.sin(angle) * distance;
                }
                s.walking = true;
                s.stuckTicks = 0;
            }
            double dx = s.targetX - body.getX();
            double dz = s.targetZ - body.getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.6 || s.stuckTicks > 60) {
                s.walking = false;
                s.pauseTicks = 100 + random.nextInt(300);
                halt(body);
                continue;
            }
            face(body, dx, dz);
            Vec3 v = body.getDeltaMovement();
            double vy = v.y;
            if (body.horizontalCollision && body.onGround()) {
                vy = 0.42; // hop up a one-block step, like a player would
            }
            body.setDeltaMovement(dx / dist * WALK_SPEED, vy, dz / dist * WALK_SPEED);
            body.hurtMarked = true; // make sure clients are told about the change
            double moved = Math.abs(body.getX() - s.lastX) + Math.abs(body.getZ() - s.lastZ);
            s.stuckTicks = moved < 0.01 ? s.stuckTicks + 1 : 0;
            s.lastX = body.getX();
            s.lastZ = body.getZ();
        }
    }

    private State newState(Model.Npc npc) {
        State s = new State();
        s.pauseTicks = 40 + random.nextInt(200);
        s.remarkIn = 200 + random.nextInt(400);
        return s;
    }

    private static void halt(LivingEntity body) {
        Vec3 v = body.getDeltaMovement();
        if (v.x != 0 || v.z != 0) {
            body.setDeltaMovement(0, v.y, 0);
        }
    }

    private static void face(LivingEntity body, double dx, double dz) {
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        body.setYRot(yaw);
        body.setYHeadRot(yaw);
        body.setYBodyRot(yaw);
    }

    private static ServerPlayer nearestPlayer(ServerLevel level, Entity body, double range) {
        ServerPlayer best = null;
        double bestDistance = range * range;
        for (ServerPlayer p : level.players()) {
            double d = p.distanceToSqr(body);
            if (d < bestDistance && !p.isSpectator()) {
                best = p;
                bestDistance = d;
            }
        }
        return best;
    }

    /** Now and then a character says something to whoever is standing near, without being asked. */
    private void remarkTo(Model.Npc npc, State s, ServerPlayer player, boolean night, boolean rain) {
        if (mod.config.remarkEverySeconds <= 0 || --s.remarkIn > 0) {
            return;
        }
        s.remarkIn = mod.config.remarkEverySeconds * 20 / 2 + random.nextInt(mod.config.remarkEverySeconds * 20);
        String line = npc.remarks != null && !npc.remarks.isEmpty() && random.nextInt(4) != 0
                ? npc.remarks.get(random.nextInt(npc.remarks.size()))
                : Templates.remark(npc, night, rain, random);
        player.sendSystemMessage(Component.literal(npc.name + ": ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(line).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC)));
    }
}
