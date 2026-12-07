package dev.parkourbot;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * A copy of vanilla's player movement (LocalPlayer.aiStep -> LivingEntity.aiStep -> travelInAir -> Entity.move),
 * so we can try out a jump before doing it.
 */
public final class Sim {
	public static final class State {
		public double x, y, z, vx, vy, vz;
		public boolean onGround, sprinting;

		public State copy() {
			State s = new State();
			s.x = x; s.y = y; s.z = z; s.vx = vx; s.vy = vy; s.vz = vz;
			s.onGround = onGround; s.sprinting = sprinting;
			return s;
		}

		public AABB box() {
			return new AABB(x - 0.3, y, z - 0.3, x + 0.3, y + 1.8, z + 0.3);
		}
	}

	/** One tick of player input. forward: 1 = W, 0 = nothing, -1 = S. */
	public record Input(float yaw, int forward, int strafe, boolean sprint, boolean jump) {
		/** strafe: 1 = A (left), -1 = D (right). */
		public Input(float yaw, int forward, boolean sprint, boolean jump) {
			this(yaw, forward, 0, sprint, jump);
		}
	}

	/** Per-player constants read once per planning round. */
	public static final class Consts {
		double walkSpeed;   // movement speed attribute without the sprint bonus
		double jumpPower;
		double gravity;
		boolean slowFalling;

		public static Consts of(LocalPlayer p) {
			Consts c = new Consts();
			double speed = p.getAttributeValue(Attributes.MOVEMENT_SPEED);
			c.walkSpeed = p.isSprinting() ? speed / 1.3 : speed;
			float boost = p.hasEffect(MobEffects.JUMP_BOOST) ? 0.1f * (p.getEffect(MobEffects.JUMP_BOOST).getAmplifier() + 1) : 0f;
			c.jumpPower = (float) p.getAttributeValue(Attributes.JUMP_STRENGTH) + boost;
			c.gravity = p.getAttributeValue(Attributes.GRAVITY);
			c.slowFalling = p.hasEffect(MobEffects.SLOW_FALLING);
			return c;
		}
	}

	public static State of(LocalPlayer p) {
		State s = new State();
		Vec3 pos = p.position(), v = p.getDeltaMovement();
		s.x = pos.x; s.y = pos.y; s.z = pos.z;
		s.vx = v.x; s.vy = v.y; s.vz = v.z;
		s.onGround = p.onGround();
		s.sprinting = p.isSprinting();
		return s;
	}

	public static void step(State s, Input in, Level level, Entity player, Consts c) {
		// LivingEntity.aiStep: tiny velocities snap to zero
		if (Math.abs(s.vx) < 0.003) s.vx = 0;
		if (Math.abs(s.vy) < 0.003) s.vy = 0;
		if (Math.abs(s.vz) < 0.003) s.vz = 0;

		// LocalPlayer sprint logic: needs forward input
		s.sprinting = in.sprint() && in.forward() > 0;
		// LocalPlayer.modifyInput: scale by 0.98, then keep diagonal input inside the unit square
		float ix = in.strafe() * 0.98f, iz = in.forward() * 0.98f;
		float len = Mth.sqrt(ix * ix + iz * iz);
		float xxa = 0, zza = 0;
		if (len > 0) {
			float ux = ix / len, uz = iz / len;
			float ax = Math.abs(ux), az = Math.abs(uz);
			float r = az > ax ? ax / az : az / ax;
			float h = Math.min(len * Mth.sqrt(1 + r * r), 1f);
			xxa = ux * h;
			zza = uz * h;
		}

		// jumpFromGround
		if (in.jump() && s.onGround) {
			s.vy = Math.max(c.jumpPower, s.vy);
			if (s.sprinting) {
				float r = in.yaw() * 0.017453292f;
				s.vx += -Mth.sin(r) * 0.2f;
				s.vz += Mth.cos(r) * 0.2f;
			}
		}

		// travelInAir
		float friction = s.onGround ? frictionBelow(level, s) : 1.0f;
		float drag = friction * 0.91f;
		float speed = s.onGround
				? (float) (c.walkSpeed * (s.sprinting ? 1.3 : 1.0)) * (0.21600002f / (friction * friction * friction))
				: (s.sprinting ? 0.025999999f : 0.02f);
		double lsq = xxa * xxa + zza * zza;
		if (lsq >= 1.0E-7) {                     // Entity.getInputVector
			double vx = xxa, vz = zza;
			if (lsq > 1) { double l = Math.sqrt(lsq); vx /= l; vz /= l; }
			vx *= speed; vz *= speed;
			float sin = Mth.sin(in.yaw() * ((float) Math.PI / 180f));
			float cos = Mth.cos(in.yaw() * ((float) Math.PI / 180f));
			s.vx += vx * cos - vz * sin;
			s.vz += vz * cos + vx * sin;
		}

		// Entity.move with real block collisions
		Vec3 want = new Vec3(s.vx, s.vy, s.vz);
		Vec3 got = Entity.collideBoundingBox(player, want, s.box(), level, List.of());
		s.x += got.x; s.y += got.y; s.z += got.z;
		boolean hitX = !Mth.equal(want.x, got.x), hitZ = !Mth.equal(want.z, got.z);
		boolean hitY = want.y != got.y;
		s.onGround = hitY && want.y < 0;
		if (hitX) s.vx = 0;
		if (hitZ) s.vz = 0;
		if (hitY) s.vy = 0;

		double g = c.gravity;
		if (c.slowFalling && s.vy <= 0) g = Math.min(g, 0.01);
		s.vy = (s.vy - g) * 0.98f;
		s.vx *= drag;
		s.vz *= drag;
	}

	private static float frictionBelow(Level level, State s) {
		BlockPos below = BlockPos.containing(s.x, s.y - 0.5000001, s.z);
		return level.getBlockState(below).getBlock().getFriction();
	}
}
