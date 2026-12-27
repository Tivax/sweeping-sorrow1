package com.sweepingsorrow;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Sweeping Sorrow's behaviour:
 *  - GRIEF METER: every critical hit in a row raises it (max 5); each level is +5% damage. Any non-critical hit resets it.
 *  - SORROW RETURNED (sneak + right-click): for 10 s, damage you take is dealt straight back at whatever hurt you.
 *  - Built-in Sweeping Edge V with a custom slash effect and sound.
 * The meter and the reflect timer are sent to the client as invisible zero-value attribute markers
 * (see GriefHud), so no custom networking is needed.
 */
public final class Sorrow {
    // ---- tuning ----
    public static final int GRIEF_MAX = 5;
    private static final double GRIEF_STEP = 0.05;      // +5% damage per level
    public static final int REFLECT_TICKS = 20 * 10;    // 10 seconds
    private static final double REFLECT_FRACTION = 1.0; // 100% of the damage taken is returned
    private static final int SWEEP_LEVEL = 5;           // built-in Sweeping Edge level (4 or 5)
    private static final double SWEEP_RATIO = SWEEP_LEVEL / (SWEEP_LEVEL + 1.0);
    private static final int SLASH_TICKS = 5;

    public static final ResourceKey<DamageType> REFLECTED =
            ResourceKey.create(Registries.DAMAGE_TYPE, Identifier.fromNamespaceAndPath(SweepingSorrowMod.MOD_ID, "reflected"));

    // attribute-modifier ids
    private static final Identifier BONUS_ID = id("grief_bonus");
    public static Identifier griefMarker(int level) { return id("grief_" + level); }
    public static Identifier reflectMarker(int seconds) { return id("reflect_" + seconds); }
    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath(SweepingSorrowMod.MOD_ID, path); }

    private static final Map<UUID, Integer> GRIEF = new HashMap<>();
    private static final Map<UUID, Long> REFLECT_END = new HashMap<>();
    private static final Map<UUID, Float> LAST_RAW = new HashMap<>();
    private static final Map<UUID, Long> LAST_HIT_TICK = new HashMap<>();
    private static final Map<String, Long> REFLECT_DONE = new HashMap<>();
    private static boolean inSweep = false;
    private static long ticks = 0;

    /** One animated slash (drawn progressively over a few ticks). mode 0 = wide crescent, 1 = diagonal crit slash. */
    private static final class Slash {
        final ResourceKey<Level> dim; final double x, y, z, fx, fz; final int mode; int age = 0;
        Slash(ResourceKey<Level> dim, double x, double y, double z, double fx, double fz, int mode) {
            this.dim = dim; this.x = x; this.y = y; this.z = z; this.fx = fx; this.fz = fz; this.mode = mode;
        }
    }
    private static final List<Slash> SLASHES = new ArrayList<>();

    private Sorrow() {}

    // ------------------------------------------------------------------ helpers
    private static boolean holdsSword(LivingEntity e) { return e.getMainHandItem().is(SweepingSorrowMod.SWEEPING_SORROW); }
    private static boolean reflectActive(ServerPlayer p) { return REFLECT_END.getOrDefault(p.getUUID(), 0L) > ticks; }

    private static DamageSource reflectedSource(ServerLevel level, LivingEntity owner) {
        Holder<DamageType> type = level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(REFLECTED);
        return new DamageSource(type, owner, owner);
    }

    private static void playSlash(ServerLevel level, double x, double y, double z, float volume) {
        float pitch = 0.9f + ThreadLocalRandom.current().nextFloat() * 0.25f;
        level.playSound(null, x, y, z, SweepingSorrowMod.SLASH, SoundSource.PLAYERS, volume, pitch);
    }

    /** A jagged bolt of sparks between two points. */
    private static void arc(ServerLevel level, Vec3 from, Vec3 to) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        Vec3 d = to.subtract(from);
        int segs = Math.max(2, (int) (d.length() / 0.7));
        Vec3 prev = from;
        for (int i = 1; i <= segs; i++) {
            Vec3 base = from.add(d.scale(i / (double) segs));
            Vec3 p = (i == segs) ? to : base.add(rnd.nextDouble(-0.35, 0.35), rnd.nextDouble(-0.35, 0.35), rnd.nextDouble(-0.35, 0.35));
            int steps = Math.max(1, (int) (prev.distanceTo(p) / 0.25));
            for (int s = 0; s <= steps; s++) {
                Vec3 q = prev.add(p.subtract(prev).scale(s / (double) steps));
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK, q.x, q.y, q.z, 1, 0, 0, 0, 0);
                if (s % 2 == 0) level.sendParticles(ParticleTypes.END_ROD, q.x, q.y, q.z, 1, 0.02, 0.02, 0.02, 0);
            }
            prev = p;
        }
    }

    private static void startSlash(ServerPlayer a, int mode) {
        Vec3 look = a.getLookAngle();
        double len = Math.hypot(look.x, look.z);
        double fx = len < 1e-4 ? 0 : look.x / len, fz = len < 1e-4 ? 1 : look.z / len;
        SLASHES.add(new Slash(a.level().dimension(), a.getX(), a.getY(0.65), a.getZ(), fx, fz, mode));
    }

    private static Vec3 slashPoint(Slash s, double u) {
        double rx = -s.fz, rz = s.fx;
        if (s.mode == 0) {                                   // wide horizontal crescent, left -> right
            double a = -1.3 + 2.6 * u, r = 2.6;
            return new Vec3(s.x + r * (Math.cos(a) * s.fx + Math.sin(a) * rx),
                            s.y + 0.25 * Math.sin(a * 1.5),
                            s.z + r * (Math.cos(a) * s.fz + Math.sin(a) * rz));
        }
        double w = -1.0 + 2.0 * u;                           // diagonal slash, high-left -> low-right
        return new Vec3(s.x + 2.2 * s.fx + 1.5 * w * rx, s.y + 0.95 - 1.8 * u, s.z + 2.2 * s.fz + 1.5 * w * rz);
    }

    // ------------------------------------------------------------------ ability
    public static void activateReflect(ServerLevel level, ServerPlayer p) {
        REFLECT_END.put(p.getUUID(), ticks + REFLECT_TICKS);
        level.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.WITHER_SPAWN, SoundSource.PLAYERS, 0.5f, 1.5f);
        level.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 1.2f, 0.7f);
        for (int i = 0; i < 40; i++) {
            double a = Math.PI * 2 * i / 40;
            level.sendParticles(ParticleTypes.END_ROD, p.getX() + Math.cos(a) * 1.4, p.getY(0.1), p.getZ() + Math.sin(a) * 1.4, 1, 0, 0.25, 0, 0.02);
        }
    }

    /** Send the damage straight back at whatever hurt the wearer. */
    private static void reflect(ServerLevel level, ServerPlayer victim, LivingEntity attacker, float amount) {
        String key = victim.getUUID() + ">" + attacker.getUUID();
        if (REFLECT_DONE.getOrDefault(key, -1L) == ticks) return;
        REFLECT_DONE.put(key, ticks);
        if (!attacker.isAlive() || amount <= 0) return;

        Vec3 from = victim.getBoundingBox().getCenter(), to = attacker.getBoundingBox().getCenter();
        arc(level, from, to);
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK, to.x, to.y, to.z, 24, 0.35, 0.6, 0.35, 0.35);
        level.sendParticles(ParticleTypes.END_ROD, to.x, to.y, to.z, 12, 0.3, 0.5, 0.3, 0.15);
        playSlash(level, attacker.getX(), attacker.getY(), attacker.getZ(), 0.8f);

        attacker.invulnerableTime = 0;
        attacker.hurtServer(level, reflectedSource(level, victim), (float) (amount * REFLECT_FRACTION));
    }

    // ------------------------------------------------------------------ the sword's hits
    private static void onSwordHit(ServerLevel level, ServerPlayer a, LivingEntity target) {
        if (LAST_HIT_TICK.getOrDefault(a.getUUID(), -1L) == ticks) return;
        LAST_HIT_TICK.put(a.getUUID(), ticks);

        // the same conditions vanilla uses for a critical hit
        boolean strong = a.getAttackStrengthScale(0.5f) > 0.9f;
        boolean crit = strong && a.fallDistance > 0.0 && !a.onGround() && !a.onClimbable() && !a.isInWater()
                && !a.hasEffect(MobEffects.BLINDNESS) && !a.isPassenger() && !a.isSprinting();

        int g = GRIEF.getOrDefault(a.getUUID(), 0);
        Vec3 tc = target.getBoundingBox().getCenter();

        if (crit) {
            g = Math.min(GRIEF_MAX, g + 1);
            GRIEF.put(a.getUUID(), g);
            startSlash(a, 1);
            playSlash(level, a.getX(), a.getY(), a.getZ(), 1.0f);
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, tc.x, tc.y, tc.z, 8 + g * 5, 0.3, 0.5, 0.3, 0.3);
            if (g == GRIEF_MAX) {
                level.sendParticles(ParticleTypes.END_ROD, a.getX(), a.getY(1.0), a.getZ(), 30, 0.5, 0.8, 0.5, 0.2);
                level.playSound(null, a.getX(), a.getY(), a.getZ(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 1.2f, 1.7f);
            }
        } else {
            if (g > 0) {                                      // a normal hit resets the meter
                GRIEF.put(a.getUUID(), 0);
                level.sendParticles(ParticleTypes.END_ROD, a.getX(), a.getY(1.0), a.getZ(), 14, 0.4, 0.6, 0.4, 0.05);
                level.playSound(null, a.getX(), a.getY(), a.getZ(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 0.7f, 0.6f);
            }
            if (strong && a.onGround() && !a.isSprinting()) {
                sweep(level, a, target);
            } else {
                playSlash(level, a.getX(), a.getY(), a.getZ(), 0.6f);
            }
        }
    }

    /** Built-in Sweeping Edge: hits everything next to the target for 1 + ratio * attack damage. */
    private static void sweep(ServerLevel level, ServerPlayer a, LivingEntity target) {
        startSlash(a, 0);
        playSlash(level, a.getX(), a.getY(), a.getZ(), 1.0f);

        float base = (float) a.getAttributeValue(Attributes.ATTACK_DAMAGE);
        float sweepDamage = 1.0f + (float) SWEEP_RATIO * base;
        double rad = Math.toRadians(a.getYRot());
        inSweep = true;
        try {
            AABB box = target.getBoundingBox().inflate(1.0, 0.25, 1.0);
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, box)) {
                if (e == a || e == target || !e.isAlive() || e.isAlliedTo(a)) continue;
                if (e instanceof OwnableEntity pet && pet.isOwnedBy(a)) continue;
                if (a.distanceToSqr(e) >= 9.0) continue;
                e.knockback(0.4, Math.sin(rad), -Math.cos(rad));
                e.hurtServer(level, level.damageSources().playerAttack(a), sweepDamage);
            }
        } finally {
            inSweep = false;
        }
    }

    // ------------------------------------------------------------------ attribute syncing
    private static void setMarker(AttributeInstance inst, Identifier id, boolean want) {
        boolean has = inst.getModifier(id) != null;
        if (want && !has) inst.addTransientModifier(new AttributeModifier(id, 0.0, AttributeModifier.Operation.ADD_VALUE));
        else if (!want && has) inst.removeModifier(id);
    }

    private static void syncBonus(AttributeInstance dmg, int g) {
        AttributeModifier cur = dmg.getModifier(BONUS_ID);
        double want = g * GRIEF_STEP;
        if (cur != null && (g == 0 || Math.abs(cur.amount() - want) > 1e-6)) { dmg.removeModifier(BONUS_ID); cur = null; }
        if (cur == null && g > 0) {
            dmg.addTransientModifier(new AttributeModifier(BONUS_ID, want, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }

    private static void syncPlayer(ServerPlayer p) {
        AttributeInstance hp = p.getAttribute(Attributes.MAX_HEALTH);
        AttributeInstance dmg = p.getAttribute(Attributes.ATTACK_DAMAGE);
        if (hp == null || dmg == null) return;

        int g = holdsSword(p) ? GRIEF.getOrDefault(p.getUUID(), 0) : 0;
        syncBonus(dmg, g);
        for (int n = 1; n <= GRIEF_MAX; n++) setMarker(hp, griefMarker(n), n == g);

        long left = REFLECT_END.getOrDefault(p.getUUID(), 0L) - ticks;
        int secs = left > 0 ? (int) Math.ceil(left / 20.0) : 0;
        for (int n = 1; n <= 10; n++) setMarker(hp, reflectMarker(n), n == secs);
    }

    // ------------------------------------------------------------------ registration
    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            ticks++;

            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (!p.isAlive()) { GRIEF.remove(p.getUUID()); REFLECT_END.remove(p.getUUID()); }
                syncPlayer(p);
                // swirling white aura while Sorrow Returned is active
                if (p.isAlive() && reflectActive(p) && ticks % 3 == 0 && p.level() instanceof ServerLevel lv) {
                    for (int i = 0; i < 3; i++) {
                        double a = ticks * 0.35 + i * (Math.PI * 2 / 3);
                        lv.sendParticles(ParticleTypes.END_ROD, p.getX() + Math.cos(a) * 1.0, p.getY(0.2 + 0.25 * i), p.getZ() + Math.sin(a) * 1.0, 1, 0, 0, 0, 0);
                    }
                    lv.sendParticles(ParticleTypes.ELECTRIC_SPARK, p.getX(), p.getY(0.5), p.getZ(), 1, 0.5, 0.7, 0.5, 0.1);
                }
            }

            // animate slashes
            Iterator<Slash> it = SLASHES.iterator();
            while (it.hasNext()) {
                Slash s = it.next();
                ServerLevel lv = server.getLevel(s.dim);
                if (lv == null || s.age >= SLASH_TICKS) { it.remove(); continue; }
                double u0 = s.age / (double) SLASH_TICKS, u1 = (s.age + 1) / (double) SLASH_TICKS;
                int steps = 7;
                for (int i = 0; i <= steps; i++) {
                    Vec3 p = slashPoint(s, u0 + (u1 - u0) * i / steps);
                    lv.sendParticles(ParticleTypes.ELECTRIC_SPARK, p.x, p.y, p.z, 1, 0, 0, 0, 0);
                    if (i % 2 == 0) lv.sendParticles(ParticleTypes.END_ROD, p.x, p.y, p.z, 1, 0.01, 0.01, 0.01, 0);
                }
                s.age++;
            }
        });

        // remember the raw amount of damage taken while Sorrow Returned is active (fires even for killing blows)
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayer p && reflectActive(p)) LAST_RAW.put(p.getUUID(), amount);
            return true;
        });

        ServerLivingEntityEvents.AFTER_DAMAGE.register((target, source, baseDamage, damageTaken, blocked) -> {
            if (!(target.level() instanceof ServerLevel level)) return;
            if (source.is(REFLECTED)) return;

            if (!blocked && damageTaken > 0 && target instanceof ServerPlayer v && reflectActive(v)
                    && source.getEntity() instanceof LivingEntity att && att != v) {
                reflect(level, v, att, damageTaken);
            }
            if (damageTaken > 0 && !inSweep && source.getEntity() instanceof ServerPlayer a
                    && source.getDirectEntity() == a && target != a && holdsSword(a)) {
                onSwordHit(level, a, target);
            }
        });

        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(entity.level() instanceof ServerLevel level)) return;
            if (source.is(REFLECTED)) return;

            if (entity instanceof ServerPlayer v && reflectActive(v)
                    && source.getEntity() instanceof LivingEntity att && att != v) {
                Float raw = LAST_RAW.get(v.getUUID());
                if (raw != null) reflect(level, v, att, raw);
            }
            if (!inSweep && source.getEntity() instanceof ServerPlayer a
                    && source.getDirectEntity() == a && entity != a && holdsSword(a)) {
                onSwordHit(level, a, entity);
            }
        });
    }
}
